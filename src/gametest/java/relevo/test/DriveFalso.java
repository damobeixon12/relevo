package relevo.test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** La parte de Google Drive que usa el mod, en memoria. Se queja igual que el de verdad de lo que no está bien pedido. */
public final class DriveFalso {
	static final class Archivo {
		String nombre, padre = "";
		byte[] datos = {};
		volatile Instant fecha = Instant.now();
	}

	final Map<String, Archivo> archivos = new ConcurrentHashMap<>();
	private final Map<String, Archivo> subidas = new ConcurrentHashMap<>();
	private final AtomicInteger contador = new AtomicInteger(), peticiones = new AtomicInteger();
	/** Archivos del mundo subidos desde la última vez que se miró. */
	final AtomicInteger subidos = new AtomicInteger();
	/** Una de cada tantas peticiones falla. 0 = ninguna. */
	volatile int fallaCada;
	volatile boolean lleno, caido;
	/** El siguiente archivo se crea, pero la respuesta se pierde por el camino. */
	volatile boolean pierdeRespuesta;
	/** Cuántos archivos del mundo caben. */
	volatile long caben = Long.MAX_VALUE;
	private volatile String token = "token-0";
	final int puerto;

	DriveFalso(int puerto) throws IOException {
		HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", puerto), 0);
		servidor.setExecutor(Executors.newCachedThreadPool(tarea -> {
			Thread hilo = new Thread(tarea);
			hilo.setDaemon(true);
			return hilo;
		}));
		servidor.createContext("/", peticion -> {
			try (peticion) {
				atender(peticion);
			} catch (RuntimeException e) {
				e.printStackTrace();
				responder(peticion, 400, "{}");
			}
		});
		servidor.start();
		this.puerto = servidor.getAddress().getPort();
	}

	/** Para usarlo suelto: DriveFalso [puerto]. */
	public static void main(String[] args) throws Exception {
		System.out.println("Drive falso en " + new DriveFalso(Integer.parseInt(args[0])).puerto);
		Thread.currentThread().join();
	}

	void caducarToken() {
		token = "token-" + contador.incrementAndGet();
	}

	Archivo porNombre(String nombre) {
		return archivos.values().stream().filter(a -> nombre.equals(a.nombre)).findFirst().orElseThrow();
	}

	long deMundo() {
		return archivos.values().stream().filter(a -> a.nombre.length() == 64).count();
	}

	private void atender(HttpExchange peticion) throws IOException {
		byte[] cuerpo = peticion.getRequestBody().readAllBytes();
		String ruta = peticion.getRequestURI().getPath();
		String metodo = peticion.getRequestMethod();
		Map<String, String> consulta = consulta(peticion.getRequestURI().getRawQuery());

		if (caido) {
			return; // Corta la conexión sin responder.
		}

		if (ruta.equals("/ip")) {
			responder(peticion, 200, "127.0.0.1\n");
			return;
		}

		if (ruta.equals("/token")) {
			Map<String, String> datos = consulta(new String(cuerpo, StandardCharsets.UTF_8));

			if ("authorization_code".equals(datos.get("grant_type"))) {
				// El navegador de mentira manda como código el reto, así aquí se comprueba que el verificador es el suyo.
				String reto = Base64.getUrlEncoder().withoutPadding().encodeToString(HexFormat.of().parseHex(sha(datos.get("code_verifier").getBytes(StandardCharsets.US_ASCII))));
				boolean suyo = reto.equals(datos.get("code")) && datos.get("redirect_uri").startsWith("http://127.0.0.1:");
				responder(peticion, suyo ? 200 : 400, suyo ? "{\"access_token\":\"x\",\"refresh_token\":\"refresco\",\"expires_in\":3600}" : "{\"error\":\"invalid_grant\"}");
				return;
			}

			boolean bien = "refresco".equals(datos.get("refresh_token")) && "cliente".equals(datos.get("client_id")) && "secreto".equals(datos.get("client_secret"));
			responder(peticion, bien ? 200 : 400, bien ? "{\"access_token\":\"" + token + "\",\"expires_in\":3600}" : "{\"error\":\"invalid_grant\"}");
			return;
		}

		if (fallaCada > 0 && peticiones.incrementAndGet() % fallaCada == 0) {
			responder(peticion, 503, "{}");
			return;
		}

		if (!("Bearer " + token).equals(peticion.getRequestHeaders().getFirst("Authorization"))) {
			responder(peticion, 401, "{}");
			return;
		}

		String id = ruta.substring(ruta.lastIndexOf('/') + 1);

		if (ruta.startsWith("/sesion/") && metodo.equals("PUT")) {
			Archivo archivo = subidas.remove(id);
			archivo.datos = cuerpo;
			archivo.fecha = Instant.now();
			archivos.put(id, archivo);
			subidos.incrementAndGet();
			responder(peticion, 200, "{\"id\":\"" + id + "\",\"sha256Checksum\":\"" + sha(cuerpo) + "\"}");
		} else if (ruta.equals("/upload/drive/v3/files") && metodo.equals("POST")) {
			if (lleno || deMundo() >= caben) {
				responder(peticion, 403, "{\"error\":{\"errors\":[{\"reason\":\"storageQuotaExceeded\"}]}}");
				return;
			}

			String nuevo = "id" + contador.incrementAndGet();
			subidas.put(nuevo, nuevo(cuerpo));
			peticion.getResponseHeaders().add("Location", "http://127.0.0.1:" + puerto + "/sesion/" + nuevo);
			responder(peticion, 200, "");
		} else if (ruta.equals("/drive/v3/files") && metodo.equals("POST")) {
			JsonObject datos = JsonParser.parseString(new String(cuerpo, StandardCharsets.UTF_8)).getAsJsonObject();
			String nuevo = datos.has("id") ? datos.get("id").getAsString() : "id" + contador.incrementAndGet();

			if (archivos.putIfAbsent(nuevo, nuevo(cuerpo)) != null) {
				responder(peticion, 409, "{\"error\":{\"errors\":[{\"reason\":\"fileIdInUse\"}]}}");
				return;
			} else if (pierdeRespuesta) {
				pierdeRespuesta = false;
				return;
			}

			responder(peticion, 200, "{\"id\":\"" + nuevo + "\"}");
		} else if (id.equals("generateIds")) {
			JsonArray ids = new JsonArray();

			for (int i = Integer.parseInt(consulta.get("count")); i > 0; i--) {
				ids.add("id" + contador.incrementAndGet());
			}

			JsonObject respuesta = new JsonObject();
			respuesta.add("ids", ids);
			responder(peticion, 200, respuesta.toString());
		} else if (ruta.equals("/drive/v3/files")) {
			listar(peticion, consulta);
		} else if (!archivos.containsKey(id)) {
			responder(peticion, 404, "{}");
		} else if (ruta.startsWith("/upload/") && metodo.equals("PATCH")) {
			archivos.get(id).datos = cuerpo;
			archivos.get(id).fecha = Instant.now();
			responder(peticion, 200, "{\"id\":\"" + id + "\"}");
		} else if (metodo.equals("DELETE")) {
			archivos.remove(id);
			peticion.sendResponseHeaders(204, -1);
		} else if ("media".equals(consulta.get("alt"))) {
			byte[] datos = archivos.get(id).datos;
			peticion.sendResponseHeaders(200, datos.length == 0 ? -1 : datos.length);
			peticion.getResponseBody().write(datos);
		} else {
			responder(peticion, 200, "{\"name\":\"" + archivos.get(id).nombre + "\",\"modifiedTime\":\"" + archivos.get(id).fecha + "\"}");
		}
	}

	/** Páginas de 3, para probar también que se piden todas. */
	private void listar(HttpExchange peticion, Map<String, String> consulta) throws IOException {
		String padre = consulta.get("q").split("'")[1];
		int desde = Integer.parseInt(consulta.getOrDefault("pageToken", "0"));
		JsonArray pagina = new JsonArray();
		int indice = 0;

		for (Map.Entry<String, Archivo> archivo : new TreeMap<>(archivos).entrySet()) {
			if (archivo.getValue().padre.equals(padre) && indice++ >= desde && pagina.size() < 3) {
				JsonObject datos = new JsonObject();
				datos.addProperty("id", archivo.getKey());
				datos.addProperty("name", archivo.getValue().nombre);
				pagina.add(datos);
			}
		}

		JsonObject respuesta = new JsonObject();
		respuesta.add("files", pagina);

		if (indice > desde + 3) {
			respuesta.addProperty("nextPageToken", String.valueOf(desde + 3));
		}

		responder(peticion, 200, respuesta.toString());
	}

	private static Archivo nuevo(byte[] cuerpo) {
		JsonObject datos = JsonParser.parseString(new String(cuerpo, StandardCharsets.UTF_8)).getAsJsonObject();
		Archivo archivo = new Archivo();
		archivo.nombre = datos.get("name").getAsString();

		if (datos.has("parents")) {
			archivo.padre = datos.getAsJsonArray("parents").get(0).getAsString();
		}

		return archivo;
	}

	private static void responder(HttpExchange peticion, int codigo, String texto) throws IOException {
		byte[] datos = texto.getBytes(StandardCharsets.UTF_8);
		peticion.sendResponseHeaders(codigo, datos.length == 0 ? -1 : datos.length);
		peticion.getResponseBody().write(datos);
	}

	private static Map<String, String> consulta(String texto) {
		Map<String, String> datos = new HashMap<>();

		for (String par : texto == null ? new String[0] : texto.split("&")) {
			int igual = par.indexOf('=');
			datos.put(par.substring(0, igual), URLDecoder.decode(par.substring(igual + 1), StandardCharsets.UTF_8));
		}

		return datos;
	}

	static String sha(byte[] datos) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(datos));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
