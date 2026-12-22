package relevo.cliente;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;

import relevo.drive.Ayudante;
import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado;

/** El {@link Ayudante} visto desde el juego: lo arranca, le da órdenes y escucha cómo va. */
public final class Proceso {
	private static volatile Process proceso;
	private static volatile Writer ordenes;
	private static volatile CountDownLatch callado;
	private static volatile long hecho, total;
	private static volatile String mensaje = "";
	/** Por qué no se pudo terminar la última subida. Nulo si fue bien. */
	public static volatile String error;

	private Proceso() {
	}

	public static boolean activo() {
		Process actual = proceso;
		return actual != null && actual.isAlive();
	}

	public static synchronized void iniciar(String sesion) throws IOException {
		if (activo()) {
			throw new ErrorDrive("El backup anterior aún no ha terminado.");
		}

		Path java = Path.of(System.getProperty("java.home"), "bin", "javaw.exe");

		if (!Files.exists(java)) {
			java = Path.of(System.getProperty("java.home"), "bin", "java");
		}

		List<String> orden = new ArrayList<>(List.of(java.toString(), "-Xmx512m", "-XX:+UseSerialGC", "-Dstdout.encoding=UTF-8", "-cp", clases()));

		for (String propiedad : new String[] {"relevo.dir", "relevo.api", "relevo.token", "relevo.ip", "relevo.latido", "relevo.caduca"}) {
			if (System.getProperty(propiedad) != null) {
				orden.add("-D" + propiedad + "=" + System.getProperty(propiedad));
			}
		}

		orden.add(Ayudante.class.getName());
		orden.add(sesion);
		Files.createDirectories(Guardado.DIR);
		hecho = total = 0;
		mensaje = "";
		error = null;
		Process nuevo = new ProcessBuilder(orden).directory(Guardado.DIR.toFile())
				.redirectError(Guardado.DIR.resolve("ayudante.log").toFile()).start();
		ordenes = nuevo.outputWriter(StandardCharsets.UTF_8);
		proceso = nuevo;
		Thread lector = new Thread(() -> escuchar(nuevo), "relevo-ayudante");
		lector.setDaemon(true);
		lector.start();
	}

	/** El ayudante corre fuera de Minecraft: solo necesita el mod y Gson, que ya viene con el juego. */
	private static String clases() throws IOException {
		List<String> rutas = new ArrayList<>();

		for (Path ruta : FabricLoader.getInstance().getModContainer("relevo").orElseThrow().getOrigin().getPaths()) {
			rutas.add(ruta.toAbsolutePath().toString());
		}

		try {
			rutas.add(Path.of(Gson.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
		} catch (URISyntaxException | RuntimeException e) {
			throw new IOException("No se encuentra Gson", e);
		}

		return String.join(File.pathSeparator, rutas);
	}

	private static void escuchar(Process de) {
		boolean terminado = false;

		try (BufferedReader salida = new BufferedReader(new InputStreamReader(de.getInputStream(), StandardCharsets.UTF_8))) {
			for (String linea; (linea = salida.readLine()) != null;) {
				String[] partes = linea.split(" ", 4);

				switch (partes[0]) {
				case "progreso" -> {
					hecho = Long.parseLong(partes[1]);
					total = Long.parseLong(partes[2]);
					mensaje = partes[3];
				}
				case "callado" -> {
					CountDownLatch espera = callado;

					if (espera != null) {
						espera.countDown();
					}
				}
				case "fin" -> terminado = true;
				case "error" -> {
					terminado = true;
					error = linea.substring("error ".length());
				}
				default -> { }
				}
			}

			if (!terminado && de.waitFor() != 0) {
				error = "El programa de backup se ha cerrado. Tus cambios siguen en este PC.";
			}
		} catch (IOException e) {
			error = e.getMessage();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	public static synchronized void orden(String orden) {
		try {
			if (activo()) {
				ordenes.write(orden + "\n");
				ordenes.flush();
			}
		} catch (IOException e) {
			error = "El programa de backup no responde. Tus cambios siguen en este PC.";
		}
	}

	/** Deja de avisar en Drive de que somos el host. */
	public static boolean callar() {
		CountDownLatch espera = new CountDownLatch(1);
		callado = espera;
		orden("callar");

		try {
			return espera.await(70, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	public static String progreso() {
		return mensaje + (total > 0 ? String.format(Locale.ROOT, " %.1f de %.1f MB", hecho / 1048576.0, total / 1048576.0) : "");
	}
}
