package relevo.drive;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import com.sun.net.httpserver.HttpServer;

import relevo.drive.Guardado.Cuenta;

/** "Conectar con Google": se abre el navegador y Google devuelve la respuesta a este PC. El mod nunca ve la contraseña. */
public final class InicioSesion {
	private static final String AUTORIZAR = "https://accounts.google.com/o/oauth2/v2/auth";

	private InicioSesion() {
	}

	/** Espera hasta 5 minutos a que se acepte en el navegador. */
	public static void conectar(Cuenta cuenta, Consumer<String> abrirNavegador) throws IOException {
		String verificador = aleatorio();
		String estado = aleatorio();
		CompletableFuture<String> codigo = new CompletableFuture<>();
		HttpServer servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
		servidor.createContext("/", peticion -> {
			Map<String, String> datos = consulta(peticion.getRequestURI().getRawQuery());
			boolean nuestra = estado.equals(datos.get("state"));
			boolean bien = nuestra && datos.containsKey("code");
			byte[] pagina = ("<!doctype html><html lang=es><meta charset=utf-8><title>Relevo</title>"
					+ "<body style='font-family:sans-serif;text-align:center;margin-top:20vh'><h1>"
					+ (bien ? "¡Conectado!" : "No se ha conectado") + "</h1><p>Ya puedes cerrar esta página y volver a Minecraft.").getBytes(StandardCharsets.UTF_8);
			peticion.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
			peticion.sendResponseHeaders(nuestra ? 200 : 400, pagina.length);
			peticion.getResponseBody().write(pagina);
			peticion.close();

			if (bien) {
				codigo.complete(datos.get("code"));
			} else if (nuestra) {
				codigo.completeExceptionally(new Drive.ErrorDrive("Has cancelado la conexión con Google."));
			}
		});
		servidor.start();

		try {
			String redireccion = "http://127.0.0.1:" + servidor.getAddress().getPort();
			abrirNavegador.accept(AUTORIZAR + "?response_type=code&access_type=offline&prompt=consent&code_challenge_method=S256"
					+ "&scope=" + Drive.codificar("https://www.googleapis.com/auth/drive.file")
					+ "&client_id=" + Drive.codificar(cuenta.clienteId)
					+ "&redirect_uri=" + Drive.codificar(redireccion)
					+ "&state=" + estado
					+ "&code_challenge=" + reto(verificador));
			new Drive(cuenta).canjear(codigo.get(5, TimeUnit.MINUTES), verificador, redireccion);
		} catch (TimeoutException e) {
			throw new Drive.ErrorDrive("No has aceptado a tiempo en el navegador. Prueba otra vez.");
		} catch (ExecutionException e) {
			throw new Drive.ErrorDrive(e.getCause().getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		} finally {
			servidor.stop(1);
		}
	}

	private static Map<String, String> consulta(String texto) {
		Map<String, String> datos = new HashMap<>();

		for (String par : texto == null ? new String[0] : texto.split("&")) {
			int igual = par.indexOf('=');

			if (igual > 0) {
				datos.put(par.substring(0, igual), URLDecoder.decode(par.substring(igual + 1), StandardCharsets.UTF_8));
			}
		}

		return datos;
	}

	private static String aleatorio() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static String reto(String verificador) {
		try {
			return Base64.getUrlEncoder().withoutPadding()
					.encodeToString(MessageDigest.getInstance("SHA-256").digest(verificador.getBytes(StandardCharsets.US_ASCII)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
