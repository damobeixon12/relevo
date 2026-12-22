package relevo.drive;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.JsonParseException;

import relevo.drive.Almacen.Archivo;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Almacen.Progreso;
import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Drive.Texto;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;

/**
 * El mundo en Drive: los archivos, un manifiesto que dice cuáles forman la última versión y un estado que dice quién lo tiene abierto.
 * El manifiesto se cambia al final, así que una subida a medias nunca estropea la versión anterior.
 */
public final class Nube {
	/** Sin señales durante estos segundos se da por apagado el PC del host, que avisa cada {@link #LATIDO}. */
	public static final long CADUCA = Long.getLong("relevo.caduca", 130);
	static final long LATIDO = Long.getLong("relevo.latido", 40);

	public enum Fase {
		LIBRE, JUGANDO, SUBIENDO
	}

	public static final class Estado {
		public Fase fase = Fase.LIBRE;
		public String equipo, jugador, sesion, direccion;
		public transient long edad;

		public boolean apagado() {
			return fase != Fase.LIBRE && edad > CADUCA;
		}
	}

	/** Alguien ha seguido jugando desde otra copia: subir la nuestra borraría lo suyo. */
	public static final class Conflicto extends IOException {
		public Conflicto() {
			super("Otro PC ha seguido jugando desde una copia anterior.");
		}
	}

	private final Drive drive;
	private final Cuenta cuenta;

	public Nube(Cuenta cuenta) {
		this.cuenta = cuenta;
		this.drive = new Drive(cuenta);
	}

	/** Crea en Drive la carpeta del mundo, aún vacía, y apunta en la cuenta dónde está. */
	public void crear(String nombre) throws IOException {
		Manifiesto manifiesto = new Manifiesto();
		manifiesto.nombre = nombre;
		String carpeta = drive.crearCarpeta("Relevo - " + nombre);
		cuenta.manifiesto = drive.crearTexto(carpeta, "mundo.json", Guardado.GSON.toJson(manifiesto));
		cuenta.estado = drive.crearTexto(carpeta, "estado.json", Guardado.GSON.toJson(new Estado()));
		cuenta.carpeta = carpeta;
	}

	/** Demuestra a otro PC que tenemos el mismo acceso a Drive, sin enviárselo. */
	public static String prueba(Cuenta cuenta) {
		return HexFormat.of().formatHex(Almacen.sha256().digest(("relevo3:" + cuenta.carpeta + ":" + cuenta.clienteSecreto).getBytes(StandardCharsets.UTF_8)));
	}

	public Manifiesto manifiesto() throws IOException {
		return leer(drive.leerTexto(cuenta.manifiesto), Manifiesto.class);
	}

	public Estado estado() throws IOException {
		Texto texto = drive.leerTexto(cuenta.estado);
		Estado estado = leer(texto, Estado.class);
		estado.edad = texto.edad();
		return estado;
	}

	private static <T> T leer(Texto texto, Class<T> tipo) throws IOException {
		try {
			T valor = Guardado.GSON.fromJson(texto.contenido(), tipo);

			if (valor != null) {
				return valor;
			}
		} catch (JsonParseException e) {
			// Se trata igual que si estuviera vacío.
		}

		throw new ErrorDrive("El archivo de Drive está dañado.");
	}

	public void avisar(Fase fase, String sesion, String direccion) throws IOException {
		Estado estado = new Estado();
		estado.fase = fase;

		if (fase != Fase.LIBRE) {
			estado.equipo = cuenta.equipo;
			estado.jugador = cuenta.jugador;
			estado.sesion = sesion;
			estado.direccion = direccion;
		}

		drive.escribirTexto(cuenta.estado, Guardado.GSON.toJson(estado));
	}

	public boolean esNuestro(String sesion) throws IOException {
		return sesion.equals(estado().sesion);
	}

	/**
	 * Reserva el mundo para este PC. Drive no tiene bloqueos: si dos lo intentan a la vez gana el último en escribir,
	 * y el otro lo ve al volver a leer.
	 */
	public boolean tomar(String sesion) throws IOException {
		Estado ahora = estado();

		if (ahora.fase != Fase.LIBRE && !ahora.apagado() && !cuenta.equipo.equals(ahora.equipo)) {
			return false; // Ha empezado otro desde que se miró.
		}

		avisar(Fase.JUGANDO, sesion, null);

		try {
			Thread.sleep(3000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		}

		return esNuestro(sesion);
	}

	/**
	 * ¿Sale el mundo de este PC de la versión que hay en Drive? También si la última la publicamos nosotros
	 * y se cortó la conexión antes de saberlo.
	 */
	public boolean esBase(Manifiesto enDrive, Local local) {
		return enDrive.version == local.version || enDrive.version == local.version + 1 && cuenta.equipo.equals(enDrive.equipo);
	}

	/** Trae al almacén lo que falte. Primero de los archivos propios, así que repetirlo tras un corte sigue donde estaba. */
	public void bajar(Manifiesto manifiesto, int hilos, Progreso progreso) throws IOException {
		Map<String, Archivo> faltan = Almacen.faltan(manifiesto);
		long total = faltan.values().stream().mapToLong(Archivo::tam).sum();
		Files.createDirectories(Guardado.DIR);

		// El doble: el almacén y la carpeta del mundo.
		if (Files.getFileStore(Guardado.DIR).getUsableSpace() < total * 2 + (200L << 20)) {
			throw new ErrorDrive("No hay espacio en el disco: hacen falta " + ((total * 2 >> 20) + 200) + " MB libres.");
		}

		AtomicLong hecho = new AtomicLong();
		progreso.avance(0, total);
		enParalelo(faltan.values(), hilos, archivo -> {
			bajar(archivo);
			progreso.avance(hecho.addAndGet(archivo.tam()), total);
		});
	}

	private void bajar(Archivo archivo) throws IOException {
		if (archivo.id() == null) {
			throw new ErrorDrive("Falta un archivo del mundo en Drive.");
		}

		for (int intento = 1;; intento++) {
			Path temporal = Almacen.temporal();

			try {
				drive.bajar(archivo.id(), temporal);

				if (Almacen.sha(temporal).equals(archivo.sha())) {
					Almacen.meter(temporal, archivo.sha());
					return;
				}

				throw new IOException("Un archivo ha llegado dañado desde Drive");
			} catch (ErrorDrive e) {
				throw e;
			} catch (IOException e) {
				if (intento == 4) {
					throw e;
				}
			} finally {
				Files.deleteIfExists(temporal);
			}
		}
	}

	/** Sube lo que falte de una foto del almacén, publica la versión nueva y solo entonces borra de Drive lo que ya no se usa. */
	public void publicar(Manifiesto foto, Local local, String sesion, Progreso progreso) throws IOException {
		Manifiesto anterior = comprobar(local, sesion);
		Map<String, String> enDrive = new ConcurrentHashMap<>(drive.listar(cuenta.carpeta));
		Map<String, Archivo> faltan = new ConcurrentHashMap<>();
		Set<String> usados = new HashSet<>();

		for (Archivo archivo : foto.archivos.values()) {
			for (Archivo pieza : archivo.piezas()) {
				usados.add(pieza.sha());

				if (pieza.tam() > 0 && !enDrive.containsKey(pieza.sha())) {
					faltan.put(pieza.sha(), pieza);
				}
			}
		}

		long total = faltan.values().stream().mapToLong(Archivo::tam).sum();
		AtomicLong hecho = new AtomicLong();
		progreso.avance(0, total);
		enParalelo(faltan.values(), 4, archivo -> {
			enDrive.put(archivo.sha(), drive.subir(cuenta.carpeta, archivo.sha(), Almacen.objeto(archivo.sha())));
			progreso.avance(hecho.addAndGet(archivo.tam()), total);
		});

		// La subida puede haber tardado mucho: se vuelve a mirar que nadie haya continuado mientras tanto.
		anterior = comprobar(local, sesion);
		Manifiesto nuevo = new Manifiesto();
		nuevo.version = anterior.version + 1;
		nuevo.nombre = anterior.nombre;
		nuevo.autor = cuenta.jugador;
		nuevo.equipo = cuenta.equipo;
		nuevo.fecha = System.currentTimeMillis();
		foto.archivos.forEach((ruta, archivo) -> nuevo.archivos.put(ruta, archivo.partes() == null ? conId(archivo, enDrive)
				: new Archivo(archivo.sha(), archivo.tam(), null, archivo.partes().stream().map(pieza -> conId(pieza, enDrive)).toList())));
		drive.escribirTexto(cuenta.manifiesto, Guardado.GSON.toJson(nuevo));

		Manifiesto antes = Almacen.leer(Almacen.PUBLICADO);

		if (antes != null) {
			Almacen.guardar(Almacen.ANTERIOR, antes);
		}

		Almacen.guardar(Almacen.PUBLICADO, nuevo);
		// Si lo publicado es una réplica, la carpeta del mundo aún no está al día: -1 hace que se rehaga al abrirlo.
		local.version = local.asumir ? -1 : nuevo.version;
		local.asumir = false;
		local.pendiente = false;
		local.guardar();

		for (Map.Entry<String, String> archivo : enDrive.entrySet()) {
			if (archivo.getKey().length() == 64 && !usados.contains(archivo.getKey())) {
				drive.borrar(archivo.getValue());
			}
		}

		Almacen.limpiar();
	}

	private static Archivo conId(Archivo pieza, Map<String, String> enDrive) {
		return new Archivo(pieza.sha(), pieza.tam(), pieza.tam() == 0 ? null : enDrive.get(pieza.sha()));
	}

	private Manifiesto comprobar(Local local, String sesion) throws IOException {
		Manifiesto enDrive = manifiesto();

		if (!esBase(enDrive, local) || !esNuestro(sesion)) {
			throw new Conflicto();
		}

		return enDrive;
	}

	private interface Tarea<T> {
		void hacer(T elemento) throws IOException;
	}

	private static <T> void enParalelo(Iterable<T> elementos, int cuantos, Tarea<T> tarea) throws IOException {
		ExecutorService hilos = Executors.newFixedThreadPool(cuantos, trabajo -> {
			Thread hilo = new Thread(trabajo, "relevo-drive");
			hilo.setDaemon(true);
			return hilo;
		});

		try {
			List<Future<?>> pendientes = new ArrayList<>();

			for (T elemento : elementos) {
				pendientes.add(hilos.submit(() -> {
					tarea.hacer(elemento);
					return null;
				}));
			}

			for (Future<?> pendiente : pendientes) {
				pendiente.get();
			}
		} catch (ExecutionException e) {
			if (e.getCause() instanceof IOException error) {
				throw error;
			} else if (e.getCause() instanceof UncheckedIOException error) {
				throw error.getCause();
			}

			throw new IOException(e.getCause());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		} finally {
			hilos.shutdownNow();
		}
	}
}
