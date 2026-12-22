package relevo.drive;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

/** Lo que el mod guarda en este PC. Va en la carpeta del usuario y no en la de Minecraft, para que el token no acabe en un modpack ni en el backup. */
public final class Guardado {
	public static final Path DIR = Path.of(System.getProperty("relevo.dir", System.getProperty("user.home") + "/.relevo"));
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private Guardado() {
	}

	/** Acceso a Drive. Solo lo escribe el juego. */
	public static final class Cuenta {
		public String clienteId, clienteSecreto, refresco;
		public String carpeta, manifiesto, estado;
		/** Ruta absoluta del mundo en este PC. */
		public String mundo;
		public String jugador = "?";
		/** Puerto que este PC tiene abierto en el router, para entrar directo cuando sea el host. 0 = ninguno: solo e4mc. */
		public int puerto;
		public String equipo = UUID.randomUUID().toString();

		public boolean conectada() {
			return clienteId != null && clienteSecreto != null && refresco != null;
		}

		public boolean lista() {
			return conectada() && carpeta != null && manifiesto != null && estado != null && mundo != null;
		}

		public Path rutaMundo() {
			return Path.of(mundo);
		}

		public void guardar() throws IOException {
			escribir("cuenta.json", this);
		}
	}

	/** Qué versión del mundo hay en este PC. */
	public static final class Local {
		/** Versión de Drive de la que sale el mundo de este PC. */
		public long version;
		/** El mundo de este PC tiene cambios que aún no están en Drive. */
		public boolean pendiente;
		/** Nos han pasado la partida: lo bueno es la réplica del almacén y no la carpeta del mundo. */
		public boolean asumir;
		/** Evita volver a leer los archivos que no han cambiado desde la última vez. */
		public Map<String, Marca> indice = new TreeMap<>();

		public void guardar() throws IOException {
			escribir("local.json", this);
		}
	}

	public record Marca(long tam, long fecha, String sha) {
	}

	public static Cuenta cuenta() throws IOException {
		Cuenta cuenta = leer("cuenta.json", Cuenta.class);
		return cuenta == null ? new Cuenta() : cuenta;
	}

	public static Local local() throws IOException {
		Local local = leer("local.json", Local.class);
		return local == null ? new Local() : local;
	}

	/** Este PC deja de usar el mundo compartido. El mundo y lo de Drive no se tocan. */
	public static void olvidar() throws IOException {
		for (String nombre : new String[] {"cuenta.json", "local.json", Almacen.PUBLICADO, Almacen.REPLICA}) {
			Files.deleteIfExists(DIR.resolve(nombre));
		}
	}

	/** Nulo si no existe. Un archivo dañado es un error: tratarlo como vacío haría perder los cambios pendientes. */
	static <T> T leer(String nombre, Class<T> tipo) throws IOException {
		Path archivo = DIR.resolve(nombre);

		if (!Files.exists(archivo)) {
			return null;
		}

		try {
			T valor = GSON.fromJson(Files.readString(archivo), tipo);

			if (valor != null) {
				return valor;
			}
		} catch (JsonParseException e) {
			throw new IOException("El archivo " + archivo + " está dañado", e);
		}

		throw new IOException("El archivo " + archivo + " está vacío");
	}

	static void escribir(String nombre, Object valor) throws IOException {
		Files.createDirectories(DIR);
		Path temporal = DIR.resolve(nombre + ".tmp");
		Files.writeString(temporal, GSON.toJson(valor));
		Files.move(temporal, DIR.resolve(nombre), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}
}
