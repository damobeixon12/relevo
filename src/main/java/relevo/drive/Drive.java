package relevo.drive;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import relevo.drive.Guardado.Cuenta;

/** Lo justo de la API v3 de Google Drive, con el permiso drive.file: solo ve los archivos creados por el mod. */
public final class Drive {
	// Solo las pruebas cambian estas direcciones.
	private static final String API = System.getProperty("relevo.api", "https://www.googleapis.com");
	private static final String TOKEN = System.getProperty("relevo.token", "https://oauth2.googleapis.com/token");
	private static final int INTENTOS = 5;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
	private final Cuenta cuenta;
	private String acceso;
	private long caduca;

	/** Cómo se ve este PC desde internet. Solo se pregunta si hay un puerto abierto en el router. */
	static String ipPublica() throws IOException {
		try (InputStream datos = URI.create(System.getProperty("relevo.ip", "https://checkip.amazonaws.com")).toURL().openStream()) {
			String ip = new String(datos.readNBytes(64), StandardCharsets.UTF_8).strip();

			if (!ip.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
				throw new IOException("No se sabe la dirección de internet de este PC");
			}

			return ip;
		}
	}

	Drive(Cuenta cuenta) {
		this.cuenta = cuenta;
	}

	/** Google ha dicho que no: reintentar no sirve. Un IOException normal es un fallo de red. */
	public static class ErrorDrive extends IOException {
		public ErrorDrive(String mensaje) {
			super(mensaje);
		}
	}

	static final class Lleno extends ErrorDrive {
		Lleno() {
			super("El Google Drive está lleno.");
		}
	}

	/** Ya hay un archivo con ese identificador. */
	private static final class YaExiste extends ErrorDrive {
		YaExiste() {
			super("Ese archivo ya existe en Drive.");
		}
	}

	/** {@code edad}: segundos desde que se escribió, según el reloj de Google y no el de cada PC. */
	record Texto(String contenido, long edad) {
	}

	String crearCarpeta(String nombre) throws IOException {
		JsonObject datos = new JsonObject();
		datos.addProperty("name", nombre);
		datos.addProperty("mimeType", "application/vnd.google-apps.folder");
		return crear(datos);
	}

	String crearTexto(String carpeta, String nombre, String contenido) throws IOException {
		JsonObject datos = new JsonObject();
		datos.addProperty("name", nombre);
		datos.addProperty("mimeType", "application/json");
		datos.add("parents", lista(carpeta));
		String id = crear(datos);
		escribirTexto(id, contenido);
		return id;
	}

	private String crear(JsonObject datos) throws IOException {
		return json(enviar(() -> peticion("/drive/v3/files?fields=id")
				.header("Content-Type", "application/json; charset=UTF-8")
				.POST(BodyPublishers.ofString(datos.toString())), INTENTOS)).get("id").getAsString();
	}

	/** Identificadores que nadie más va a tener, para crear archivos con {@link #crearTurno}. */
	List<String> identificadores(int cuantos) throws IOException {
		List<String> ids = new ArrayList<>();
		json(enviar(() -> peticion("/drive/v3/files/generateIds?space=drive&count=" + cuantos), INTENTOS))
				.getAsJsonArray("ids").forEach(id -> ids.add(id.getAsString()));
		return ids;
	}

	/**
	 * Crea un archivo con un identificador fijo. Google solo lo permite una vez, así que de dos PCs que lo intenten a la vez lo consigue uno.
	 * Devuelve cuántos segundos lleva cogido por otro, o -1 si es nuestro.
	 */
	long crearTurno(String carpeta, String id, String nombre) throws IOException {
		JsonObject datos = new JsonObject();
		datos.addProperty("id", id);
		datos.addProperty("name", nombre);
		datos.addProperty("mimeType", "application/json");
		datos.add("parents", lista(carpeta));

		try {
			crear(datos);
			return -1;
		} catch (YaExiste e) {
			// Si se cortó la conexión después de crearlo, el que ya existe es el nuestro.
			HttpResponse<InputStream> meta = enviar(() -> peticion("/drive/v3/files/" + codificar(id) + "?fields=name,modifiedTime"), INTENTOS);
			Instant ahora = hora(meta);
			JsonObject cogido = json(meta);
			return cogido.get("name").getAsString().equals(nombre) ? -1
					: Math.max(0, Duration.between(Instant.parse(cogido.get("modifiedTime").getAsString()), ahora).toSeconds());
		}
	}

	private static Instant hora(HttpResponse<?> respuesta) {
		return respuesta.headers().firstValue("Date")
				.map(fecha -> ZonedDateTime.parse(fecha, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant())
				.orElseGet(Instant::now);
	}

	void escribirTexto(String id, String contenido) throws IOException {
		json(enviar(() -> peticion("/upload/drive/v3/files/" + codificar(id) + "?uploadType=media&fields=id")
				.header("Content-Type", "application/json; charset=UTF-8")
				.method("PATCH", BodyPublishers.ofString(contenido)), INTENTOS));
	}

	Texto leerTexto(String id) throws IOException {
		String ruta = "/drive/v3/files/" + codificar(id);
		HttpResponse<InputStream> meta = enviar(() -> peticion(ruta + "?fields=modifiedTime"), INTENTOS);
		Instant ahora = hora(meta);
		Instant escrito = Instant.parse(json(meta).get("modifiedTime").getAsString());
		String contenido = texto(enviar(() -> peticion(ruta + "?alt=media"), INTENTOS));
		return new Texto(contenido, Math.max(0, Duration.between(escrito, ahora).toSeconds()));
	}

	/** nombre → id de todo lo que hay en la carpeta. */
	Map<String, String> listar(String carpeta) throws IOException {
		Map<String, String> archivos = new HashMap<>();
		String filtro = codificar("'" + carpeta + "' in parents and trashed=false");
		String pagina = "";

		while (pagina != null) {
			String url = "/drive/v3/files?pageSize=1000&fields=" + codificar("nextPageToken,files(id,name)") + "&q=" + filtro
					+ (pagina.isEmpty() ? "" : "&pageToken=" + codificar(pagina));
			JsonObject respuesta = json(enviar(() -> peticion(url), INTENTOS));

			for (JsonElement archivo : respuesta.getAsJsonArray("files")) {
				JsonObject datos = archivo.getAsJsonObject();
				archivos.put(datos.get("name").getAsString(), datos.get("id").getAsString());
			}

			pagina = respuesta.has("nextPageToken") ? respuesta.get("nextPageToken").getAsString() : null;
		}

		return archivos;
	}

	/** Sube el archivo con su sha256 como nombre y comprueba que ha llegado entero. */
	String subir(String carpeta, String sha, Path archivo) throws IOException {
		JsonObject datos = new JsonObject();
		datos.addProperty("name", sha);
		datos.add("parents", lista(carpeta));

		for (int intento = 1;; intento++) {
			try {
				String destino = enviar(() -> peticion("/upload/drive/v3/files?uploadType=resumable&fields=id,sha256Checksum")
						.header("Content-Type", "application/json; charset=UTF-8")
						.POST(BodyPublishers.ofString(datos.toString())), INTENTOS).headers().firstValue("Location")
						.orElseThrow(() -> new IOException("Google no ha dado dirección de subida"));
				JsonObject subido = json(enviar(() -> {
					try {
						return HttpRequest.newBuilder(URI.create(destino)).timeout(Duration.ofMinutes(15)).PUT(BodyPublishers.ofFile(archivo));
					} catch (IOException e) {
						throw new UncheckedIOException(e);
					}
				}, 1));
				String id = subido.get("id").getAsString();

				if (sha.equals(subido.get("sha256Checksum").getAsString())) {
					return id;
				}

				borrar(id);
				throw new IOException("El archivo ha llegado dañado a Drive");
			} catch (ErrorDrive e) {
				throw e;
			} catch (IOException e) {
				if (intento == INTENTOS) {
					throw e;
				}

				esperar(intento);
			}
		}
	}

	void bajar(String id, Path destino) throws IOException {
		try (InputStream datos = enviar(() -> peticion("/drive/v3/files/" + codificar(id) + "?alt=media"), INTENTOS).body()) {
			Files.copy(datos, destino, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/** Borra de verdad: no pasa por la papelera, que también ocupa espacio. */
	void borrar(String id) throws IOException {
		enviar(() -> peticion("/drive/v3/files/" + codificar(id)).DELETE(), INTENTOS).body().close();
	}

	/** Cambia el código que da el navegador por el token permanente, y lo deja en la cuenta. */
	void canjear(String codigo, String verificador, String redireccion) throws IOException {
		JsonObject respuesta = pedirToken(Map.of(
				"grant_type", "authorization_code",
				"code", codigo,
				"code_verifier", verificador,
				"redirect_uri", redireccion));

		if (!respuesta.has("refresh_token")) {
			throw new ErrorDrive("Google no ha dado un acceso permanente. Vuelve a conectar.");
		}

		cuenta.refresco = respuesta.get("refresh_token").getAsString();
	}

	private synchronized String acceso(boolean renovar) throws IOException {
		if (renovar || acceso == null || System.currentTimeMillis() > caduca) {
			JsonObject respuesta = pedirToken(Map.of("grant_type", "refresh_token", "refresh_token", cuenta.refresco));
			acceso = respuesta.get("access_token").getAsString();
			caduca = System.currentTimeMillis() + (respuesta.get("expires_in").getAsLong() - 60) * 1000;
		}

		return acceso;
	}

	private JsonObject pedirToken(Map<String, String> campos) throws IOException {
		Map<String, String> todos = new HashMap<>(campos);
		todos.put("client_id", cuenta.clienteId);
		todos.put("client_secret", cuenta.clienteSecreto);
		StringBuilder cuerpo = new StringBuilder();
		todos.forEach((clave, valor) -> cuerpo.append(cuerpo.isEmpty() ? "" : "&").append(clave).append('=').append(codificar(valor)));
		HttpResponse<InputStream> respuesta = mandar(HttpRequest.newBuilder(URI.create(TOKEN)).timeout(Duration.ofSeconds(60))
				.header("Content-Type", "application/x-www-form-urlencoded").POST(BodyPublishers.ofString(cuerpo.toString())).build());

		if (respuesta.statusCode() == 200) {
			return json(respuesta);
		}

		String error = texto(respuesta);

		if (respuesta.statusCode() >= 500 || respuesta.statusCode() == 429) {
			throw new IOException("Google no responde (" + respuesta.statusCode() + ")");
		}

		if (error.contains("invalid_grant")) {
			throw new ErrorDrive("El acceso a Google ha caducado o se ha anulado. Vuelve a conectar.");
		}

		throw new ErrorDrive("Google rechaza la conexión (" + respuesta.statusCode() + "). Revisa el archivo de Google.");
	}

	private static HttpRequest.Builder peticion(String ruta) {
		return HttpRequest.newBuilder(URI.create(API + ruta)).timeout(Duration.ofSeconds(60));
	}

	private HttpResponse<InputStream> enviar(Supplier<HttpRequest.Builder> peticion, int intentos) throws IOException {
		boolean renovado = false;

		for (int intento = 1;; intento++) {
			IOException fallo;

			try {
				HttpResponse<InputStream> respuesta = mandar(peticion.get().header("Authorization", "Bearer " + acceso(false)).build());
				int codigo = respuesta.statusCode();

				if (codigo / 100 == 2) {
					return respuesta;
				}

				String error = texto(respuesta);

				if (codigo == 401 && !renovado) {
					renovado = true;
					acceso(true);
					intento--;
					continue;
				} else if (error.contains("storageQuotaExceeded")) {
					throw new Lleno();
				} else if (codigo == 409) {
					throw new YaExiste();
				} else if (codigo == 404) {
					throw new ErrorDrive("No se encuentra el mundo en Drive. ¿Se ha borrado la carpeta?");
				} else if (codigo != 429 && codigo < 500 && !error.contains("ateLimitExceeded")) {
					throw new ErrorDrive("Google ha dado un error (" + codigo + ").");
				}

				fallo = new IOException("Google está saturado (" + codigo + ")");
			} catch (ErrorDrive e) {
				throw e;
			} catch (IOException e) {
				fallo = e;
			}

			if (intento >= intentos) {
				throw fallo;
			}

			esperar(intento);
		}
	}

	private HttpResponse<InputStream> mandar(HttpRequest peticion) throws IOException {
		try {
			return http.send(peticion, BodyHandlers.ofInputStream());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException();
		}
	}

	private static void esperar(int intento) throws IOException {
		try {
			Thread.sleep(500L << intento);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException();
		}
	}

	private static String texto(HttpResponse<InputStream> respuesta) throws IOException {
		try (InputStream cuerpo = respuesta.body()) {
			return new String(cuerpo.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static JsonObject json(HttpResponse<InputStream> respuesta) throws IOException {
		try {
			return JsonParser.parseString(texto(respuesta)).getAsJsonObject();
		} catch (JsonParseException | IllegalStateException e) {
			throw new IOException("Respuesta de Google ilegible", e);
		}
	}

	private static JsonArray lista(String valor) {
		JsonArray lista = new JsonArray();
		lista.add(valor);
		return lista;
	}

	static String codificar(String valor) {
		return URLEncoder.encode(valor, StandardCharsets.UTF_8);
	}
}
