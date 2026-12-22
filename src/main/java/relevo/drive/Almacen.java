package relevo.drive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.Guardado.Marca;

/**
 * Copia del mundo en este PC, aparte de la carpeta de Minecraft: cada archivo se guarda con su sha256 como nombre y un manifiesto dice
 * cuáles forman el mundo. Como un archivo guardado nunca cambia, se puede enviar o subir mientras la partida sigue.
 */
public final class Almacen {
	/** Última versión igual en este PC y en Drive. */
	public static final String PUBLICADO = "publicado.json";
	/** La de antes, por si la última sale mal. */
	public static final String ANTERIOR = "anterior.json";
	/** Foto más reciente de la partida en marcha. */
	public static final String REPLICA = "replica.json";

	private static final Path OBJETOS = Guardado.DIR.resolve("objetos");

	private Almacen() {
	}

	/**
	 * {@code id} es el del archivo en Drive; nulo si no está allí o si está vacío, que no hace falta subirlo.
	 * Un archivo del mapa puede ir en dos piezas, base y parche: entonces {@code sha} es "base+parche", que una versión del mod
	 * que no las conozca rechaza, en vez de abrir el mundo a medias.
	 */
	public record Archivo(String sha, long tam, String id, List<Archivo> partes) {
		public Archivo(String sha, long tam, String id) {
			this(sha, tam, id, null);
		}

		/** Lo que de verdad se guarda, se sube y se baja. */
		public List<Archivo> piezas() {
			return partes == null ? List.of(this) : partes;
		}
	}

	public static final class Manifiesto {
		/** En Drive, la versión publicada. En una réplica, la versión de la que partió la partida. */
		public long version;
		public String nombre, autor, equipo, sesion;
		public long fecha;
		public Map<String, Archivo> archivos = new TreeMap<>();
	}

	public interface Progreso {
		void avance(long hecho, long total);
	}

	public static Manifiesto leer(String cual) throws IOException {
		return Guardado.leer(cual, Manifiesto.class);
	}

	public static void guardar(String cual, Manifiesto manifiesto) throws IOException {
		Guardado.escribir(cual, manifiesto);
	}

	/** Los sha llegan de otro PC: se comprueba la forma para que ninguno pueda ser una ruta. */
	public static Path objeto(String sha) throws IOException {
		if (sha == null || !sha.matches("[0-9a-f]{64}")) {
			throw new ErrorDrive("La copia contiene un archivo no válido.");
		}

		return OBJETOS.resolve(sha.substring(0, 2)).resolve(sha);
	}

	public static Path temporal() throws IOException {
		Path carpeta = OBJETOS.resolve("tmp");
		Files.createDirectories(carpeta);
		return carpeta.resolve(UUID.randomUUID().toString());
	}

	/** Mete en el almacén un archivo temporal cuyo contenido ya se ha comprobado. */
	public static void meter(Path temporal, String sha) throws IOException {
		Path destino = objeto(sha);
		Files.createDirectories(destino.getParent());
		Files.move(temporal, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}

	/** Archivos del manifiesto que no están en este PC. */
	public static Map<String, Archivo> faltan(Manifiesto manifiesto) throws IOException {
		Map<String, Archivo> faltan = new TreeMap<>();

		for (Archivo archivo : manifiesto.archivos.values()) {
			for (Archivo pieza : archivo.piezas()) {
				if (pieza.tam() > 0 && !Files.exists(objeto(pieza.sha()))) {
					faltan.put(pieza.sha(), pieza);
				}
			}
		}

		return faltan;
	}

	/** Foto del mundo. Solo copia lo que ha cambiado. Mientras tanto, nadie debe estar escribiendo en él. */
	public static Manifiesto capturar(Path mundo, Local local) throws IOException {
		Manifiesto foto = new Manifiesto();
		Map<String, Marca> indice = new TreeMap<>();

		for (Map.Entry<String, BasicFileAttributes> archivo : recorrer(mundo).entrySet()) {
			String ruta = archivo.getKey();
			long tam = archivo.getValue().size();
			long fecha = archivo.getValue().lastModifiedTime().toMillis();
			Marca marca = local.indice.get(ruta);

			Archivo copia = marca == null ? null : guardado(marca);

			if (copia == null || marca.tam() != tam || marca.fecha() != fecha) {
				Path temporal = temporal();

				try {
					Files.copy(mundo.resolve(ruta), temporal);
				} catch (NoSuchFileException e) {
					continue; // Minecraft lo ha borrado entre medias.
				}

				tam = Files.size(temporal);
				copia = copia != null && ruta.endsWith(".mca") ? conParche(copia, temporal) : null;

				if (copia == null) {
					copia = new Archivo(sha(temporal), tam, null);

					if (tam > 0) {
						meter(temporal, copia.sha());
					}
				}

				Files.deleteIfExists(temporal);
				marca = new Marca(tam, fecha, copia.sha());
			}

			indice.put(ruta, marca);
			foto.archivos.put(ruta, copia);
		}

		if (!foto.archivos.containsKey("level.dat")) {
			throw new ErrorDrive("La carpeta del mundo está incompleta (falta level.dat). No se sube nada.");
		}

		local.indice = indice;
		foto.version = local.version;
		foto.fecha = System.currentTimeMillis();
		return foto;
	}

	/** La última copia de un archivo, o nulo si ya no está entera en el almacén. */
	private static Archivo guardado(Marca marca) throws IOException {
		if (marca.tam() == 0) {
			return new Archivo(marca.sha(), 0, null);
		}

		List<Archivo> piezas = new ArrayList<>();

		for (String sha : marca.sha().split("\\+")) {
			if (!Files.exists(objeto(sha))) {
				return null;
			}

			piezas.add(new Archivo(sha, Files.size(objeto(sha)), null));
		}

		return piezas.size() == 1 ? piezas.get(0) : juntar(piezas);
	}

	private static Archivo juntar(List<Archivo> piezas) {
		return new Archivo(piezas.get(0).sha() + "+" + piezas.get(1).sha(), piezas.get(0).tam() + piezas.get(1).tam(), null, piezas);
	}

	/** La copia anterior con solo los chunks que han cambiado, o nulo si sale más a cuenta guardar el archivo entero. */
	private static Archivo conParche(Archivo antes, Path ahora) throws IOException {
		Archivo base = antes.piezas().get(0);
		byte[] parche;

		try {
			parche = Region.parche(Files.readAllBytes(objeto(base.sha())), antes.partes() == null ? new byte[0] : Files.readAllBytes(objeto(antes.partes().get(1).sha())),
					Files.readAllBytes(ahora));
		} catch (IOException e) {
			return null; // No es una región normal.
		}

		if (parche.length == 0) {
			return base;
		}

		// El parche se sube entero cada vez que cambia: cuando ya pesa, se empieza de nuevo.
		if (parche.length > base.tam() / 4) {
			return null;
		}

		Path temporal = temporal();
		Files.write(temporal, parche);
		String sha = sha(temporal);
		meter(temporal, sha);
		return juntar(List.of(base, new Archivo(sha, parche.length, null)));
	}

	/** ¿Ha cambiado alguien el mundo sin pasar por el mod? Por ejemplo, al abrirlo sin el mod instalado. */
	public static boolean tocado(Path mundo, Local local) throws IOException {
		for (Map.Entry<String, BasicFileAttributes> archivo : recorrer(mundo).entrySet()) {
			Marca marca = local.indice.get(archivo.getKey());

			if (marca == null || marca.tam() != archivo.getValue().size()
					|| marca.fecha() != archivo.getValue().lastModifiedTime().toMillis()) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Deja la carpeta del mundo como dice el manifiesto, que tiene que estar entero en el almacén. Si se corta a medias,
	 * {@code local.version} no coincide con ninguna y se repite la próxima vez.
	 */
	public static void materializar(Manifiesto manifiesto, Path mundo, Local local, Progreso progreso) throws IOException {
		Files.createDirectories(mundo);
		long version = manifiesto.version;
		local.version = -1;
		local.guardar();
		long total = manifiesto.archivos.values().stream().mapToLong(Archivo::tam).sum();
		long hecho = 0;
		Map<String, Marca> indice = new TreeMap<>();

		for (Map.Entry<String, Archivo> entrada : manifiesto.archivos.entrySet()) {
			String ruta = entrada.getKey();
			Archivo archivo = entrada.getValue();
			Path destino = dentro(mundo, ruta);
			Marca marca = local.indice.get(ruta);

			if (marca == null || !marca.sha().equals(archivo.sha()) || !Files.isRegularFile(destino)
					|| Files.size(destino) != marca.tam() || Files.getLastModifiedTime(destino).toMillis() != marca.fecha()) {
				Files.createDirectories(destino.getParent());
				Path temporal = destino.resolveSibling(destino.getFileName() + ".relevo");

				if (archivo.tam() == 0) {
					Files.write(temporal, new byte[0]);
				} else if (archivo.partes() == null) {
					Files.copy(objeto(archivo.sha()), temporal, StandardCopyOption.REPLACE_EXISTING);
				} else {
					Files.write(temporal, Region.unir(Files.readAllBytes(objeto(archivo.partes().get(0).sha())),
							Files.readAllBytes(objeto(archivo.partes().get(1).sha()))));
				}

				mover(temporal, destino);
				marca = new Marca(Files.size(destino), Files.getLastModifiedTime(destino).toMillis(), archivo.sha());
			}

			indice.put(ruta, marca);
			hecho += archivo.tam();
			progreso.avance(hecho, total);
		}

		for (String ruta : recorrer(mundo).keySet()) {
			if (!indice.containsKey(ruta)) {
				Files.delete(dentro(mundo, ruta));
			}
		}

		local.indice = indice;
		local.version = version;
	}

	/** Guarda aparte un mundo con cambios que ya no se pueden subir, para no perderlos. Aparece en Un jugador con otro nombre. */
	public static String apartar(Cuenta cuenta, Local local) throws IOException {
		Path mundo = cuenta.rutaMundo();
		String nombre = mundo.getFileName() + " (copia " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss").format(LocalDateTime.now()) + ")";
		mover(mundo, mundo.resolveSibling(nombre));
		local.version = -1;
		local.indice = new TreeMap<>();
		local.pendiente = false;
		local.guardar();
		return nombre;
	}

	/** Borra del almacén lo que ya no usa ninguna de las tres copias. */
	public static void limpiar() throws IOException {
		if (!Files.exists(OBJETOS)) {
			return;
		}

		Set<String> usados = new HashSet<>();

		for (String cual : new String[] {PUBLICADO, ANTERIOR, REPLICA}) {
			Manifiesto manifiesto = leer(cual);

			if (manifiesto != null) {
				manifiesto.archivos.values().forEach(archivo -> archivo.piezas().forEach(pieza -> usados.add(pieza.sha())));
			}
		}

		try (Stream<Path> todos = Files.walk(OBJETOS)) {
			for (Path archivo : (Iterable<Path>) todos.filter(Files::isRegularFile)::iterator) {
				if (!usados.contains(archivo.getFileName().toString()) && !archivo.getParent().endsWith("tmp")) {
					Files.deleteIfExists(archivo);
				}
			}
		}
	}

	/** Restos de una copia cortada. Solo al arrancar, cuando nadie está copiando. */
	public static void limpiarTemporales() throws IOException {
		Path carpeta = OBJETOS.resolve("tmp");

		if (Files.exists(carpeta)) {
			try (Stream<Path> restos = Files.list(carpeta)) {
				for (Path resto : (Iterable<Path>) restos::iterator) {
					Files.deleteIfExists(resto);
				}
			}
		}
	}

	private static Map<String, BasicFileAttributes> recorrer(Path mundo) throws IOException {
		Map<String, BasicFileAttributes> archivos = new TreeMap<>();
		Files.walkFileTree(mundo, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path archivo, BasicFileAttributes datos) {
				String ruta = mundo.relativize(archivo).toString().replace('\\', '/');

				if (datos.isRegularFile() && !ruta.equals("session.lock") && !ruta.endsWith(".relevo")) {
					archivos.put(ruta, datos);
				}

				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path archivo, IOException error) throws IOException {
				if (error instanceof NoSuchFileException && !archivo.equals(mundo)) {
					return FileVisitResult.CONTINUE;
				}

				throw error;
			}
		});
		return archivos;
	}

	/** Las rutas llegan de otro PC: ninguna puede escribir fuera de la carpeta del mundo. */
	static Path dentro(Path carpeta, String ruta) throws IOException {
		try {
			Path base = carpeta.toAbsolutePath().normalize();
			Path destino = base.resolve(ruta).normalize();

			if (destino.startsWith(base) && !destino.equals(base)) {
				return destino;
			}
		} catch (InvalidPathException e) {
			// Se rechaza abajo.
		}

		throw new ErrorDrive("La copia contiene una ruta no válida: " + ruta);
	}

	public static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	static String sha(Path archivo) throws IOException {
		try (DigestInputStream datos = new DigestInputStream(Files.newInputStream(archivo), sha256())) {
			((InputStream) datos).transferTo(OutputStream.nullOutputStream());
			return HexFormat.of().formatHex(datos.getMessageDigest().digest());
		}
	}

	/** En Windows un antivirus puede tener el archivo abierto un momento. */
	private static void mover(Path origen, Path destino) throws IOException {
		for (int intento = 1;; intento++) {
			try {
				Files.move(origen, destino, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				return;
			} catch (IOException e) {
				if (intento == 10) {
					throw e;
				}

				try {
					Thread.sleep(300);
				} catch (InterruptedException interrumpido) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}
}
