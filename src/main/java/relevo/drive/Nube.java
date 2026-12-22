package relevo.drive;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
import relevo.drive.Drive.Lleno;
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
	/** Copias anteriores que se guardan en Drive. Entre ellas solo ocupa lo que cambia. */
	static final int COPIAS = 7;
	private static final String COPIA = "copia-", TURNO = "turno-";

	public enum Fase {
		LIBRE, JUGANDO, SUBIENDO
	}

	public static final class Estado {
		public Fase fase = Fase.LIBRE;
		public String equipo, jugador, sesion, direccion;
		/** Dirección del propio PC del host, si tiene un puerto abierto en el router. */
		public String directa;
		/** Para reservar el mundo la próxima vez: quien consiga crear en Drive el primero de estos archivos se lo queda. */
		public List<String> turnos;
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

	/** Cuenta cómo va nuestra partida, si el mundo sigue siendo nuestro. */
	public void avisar(Fase fase, String sesion, String direccion, String directa) throws IOException {
		Estado antes = estado();

		if (sesion.equals(antes.sesion)) {
			escribir(fase, sesion, direccion, directa, antes.turnos);
		}
	}

	/** El host nos acaba de pasar la partida y espera: no hay que competir con nadie. */
	public void heredar(String sesion) throws IOException {
		escribir(Fase.JUGANDO, sesion, null, null, estado().turnos);
	}

	private void escribir(Fase fase, String sesion, String direccion, String directa, List<String> turnos) throws IOException {
		Estado estado = new Estado();
		estado.fase = fase;
		estado.turnos = turnos;

		if (fase != Fase.LIBRE) {
			estado.equipo = cuenta.equipo;
			estado.jugador = cuenta.jugador;
			estado.sesion = sesion;
			estado.direccion = direccion;
			estado.directa = directa;
		}

		drive.escribirTexto(cuenta.estado, Guardado.GSON.toJson(estado));
	}

	private boolean esNuestro(String sesion) throws IOException {
		return sesion.equals(estado().sesion);
	}

	/** Reserva el mundo para este PC. Si varios lo intentan a la vez, solo lo consigue uno. */
	public boolean tomar(String sesion) throws IOException {
		Estado ahora = estado();

		if (ahora.fase != Fase.LIBRE && !ahora.apagado() && !cuenta.equipo.equals(ahora.equipo)) {
			return false; // Ha empezado otro desde que se miró.
		}

		List<String> turnos = drive.identificadores(5);

		for (String turno : ahora.turnos == null ? List.<String>of() : ahora.turnos) {
			long cogido = drive.crearTurno(cuenta.carpeta, turno, TURNO + sesion);

			if (cogido < 0) {
				// Si esto se quedó parado un buen rato, puede que otro ya haya jugado y borrado su turno.
				if (!ahora.turnos.equals(estado().turnos)) {
					return false;
				}

				escribir(Fase.JUGANDO, sesion, null, null, turnos);
				return true;
			} else if (cogido < CADUCA) {
				return false;
			}
			// Lo cogió un PC que se apagó antes de decirlo: se prueba con el siguiente.
		}

		// Un mundo de la 0.3.0 aún no tiene turnos: gana el último en escribir, y el otro lo ve al volver a leer.
		escribir(Fase.JUGANDO, sesion, null, null, turnos);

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

	/** Versiones anteriores del mundo que siguen enteras en Drive, de la más nueva a la más vieja. */
	public List<Manifiesto> copias() throws IOException {
		Map<String, String> enDrive = drive.listar(cuenta.carpeta);
		Set<String> ids = new HashSet<>(enDrive.values());
		List<Manifiesto> enteras = new ArrayList<>();

		for (String id : copias(enDrive).values()) {
			Manifiesto copia = leerCopia(id);

			// Un PC con la 0.3.0 borra lo que solo usan las copias, porque no las conoce.
			if (copia != null && copia.archivos.values().stream().flatMap(archivo -> archivo.piezas().stream()).allMatch(pieza -> pieza.tam() == 0 || ids.contains(pieza.id()))) {
				enteras.add(copia);
			}
		}

		return enteras;
	}

	/** Nulo si se quedó a medias al crearla. */
	private Manifiesto leerCopia(String id) throws IOException {
		Texto texto = drive.leerTexto(id);

		try {
			return leer(texto, Manifiesto.class);
		} catch (ErrorDrive e) {
			return null;
		}
	}

	/** versión → id, de la más nueva a la más vieja. */
	private static TreeMap<Long, String> copias(Map<String, String> enDrive) {
		TreeMap<Long, String> copias = new TreeMap<>(Comparator.reverseOrder());
		enDrive.forEach((nombre, id) -> {
			if (nombre.matches(COPIA + "\\d{1,18}")) {
				copias.put(Long.parseLong(nombre.substring(COPIA.length())), id);
			}
		});
		return copias;
	}

	/** Deja en Drive las copias más nuevas y borra las demás, con lo que ya no use ni una de ellas ni {@code vigentes}. */
	private void podar(Map<String, String> enDrive, int cuantas, Manifiesto... vigentes) throws IOException {
		Set<String> usados = new HashSet<>();
		List<Manifiesto> quedan = new ArrayList<>(List.of(vigentes));
		List<String> sobran = new ArrayList<>();

		for (Map.Entry<Long, String> copia : copias(enDrive).entrySet()) {
			Manifiesto entera = cuantas-- > 0 ? leerCopia(copia.getValue()) : null;

			if (entera != null) {
				quedan.add(entera);
			} else {
				sobran.add(COPIA + copia.getKey());
			}
		}

		quedan.forEach(copia -> copia.archivos.values().forEach(archivo -> archivo.piezas().forEach(pieza -> usados.add(pieza.sha()))));
		// Primero las listas y luego los archivos: si se corta, nunca queda una copia a la que le falte algo.
		enDrive.keySet().stream().filter(nombre -> nombre.length() == 64 && !usados.contains(nombre)).forEach(sobran::add);

		for (String nombre : sobran) {
			drive.borrar(enDrive.remove(nombre));
		}
	}

	/** Sube lo que falte de una foto del almacén, publica la versión nueva y solo entonces borra de Drive lo que ya no se usa. */
	public void publicar(Manifiesto foto, Local local, String sesion, Progreso progreso) throws IOException {
		Manifiesto anterior = comprobar(local, sesion);
		Map<String, String> enDrive = new ConcurrentHashMap<>(drive.listar(cuenta.carpeta));

		while (true) {
			try {
				subir(foto, enDrive, progreso);
				break;
			} catch (Lleno e) {
				int copias = copias(enDrive).size();

				if (copias == 0) {
					throw e;
				}

				podar(enDrive, copias - 1, anterior, foto); // El mundo de ahora vale más que la copia más vieja.
			}
		}

		// La subida puede haber tardado mucho: se vuelve a mirar que nadie haya continuado mientras tanto.
		anterior = comprobar(local, sesion);
		String copia = COPIA + anterior.version;

		if (enDrive.containsKey(copia)) {
			drive.escribirTexto(enDrive.get(copia), Guardado.GSON.toJson(anterior)); // De una subida que se cortó aquí mismo.
		} else if (anterior.version > 0) {
			enDrive.put(copia, drive.crearTexto(cuenta.carpeta, copia, Guardado.GSON.toJson(anterior)));
		}

		Manifiesto nuevo = new Manifiesto();
		nuevo.version = anterior.version + 1;
		nuevo.nombre = anterior.nombre;
		nuevo.autor = cuenta.jugador;
		nuevo.equipo = cuenta.equipo;
		nuevo.fecha = System.currentTimeMillis();
		foto.archivos.forEach((ruta, archivo) -> nuevo.archivos.put(ruta, archivo.partes() == null ? conId(archivo, enDrive)
				: new Archivo(archivo.sha(), archivo.tam(), null, archivo.partes().stream().map(pieza -> conId(pieza, enDrive)).toList())));
		drive.escribirTexto(cuenta.manifiesto, Guardado.GSON.toJson(nuevo));

		Almacen.guardar(Almacen.PUBLICADO, nuevo);
		// Si lo publicado es una réplica, la carpeta del mundo aún no está al día: -1 hace que se rehaga al abrirlo.
		local.version = local.asumir ? -1 : nuevo.version;
		local.asumir = false;
		local.pendiente = false;
		local.guardar();

		podar(enDrive, COPIAS, nuevo);
		List<String> turnos = estado().turnos;

		for (Map.Entry<String, String> archivo : enDrive.entrySet()) {
			if (archivo.getKey().startsWith(TURNO) && turnos != null && !turnos.contains(archivo.getValue())) {
				drive.borrar(archivo.getValue());
			}
		}

		Almacen.limpiar();
	}

	private void subir(Manifiesto foto, Map<String, String> enDrive, Progreso progreso) throws IOException {
		Map<String, Archivo> faltan = new HashMap<>();

		for (Archivo archivo : foto.archivos.values()) {
			for (Archivo pieza : archivo.piezas()) {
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
