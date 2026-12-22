package relevo.test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.stream.Stream;

import relevo.cliente.InvitacionTest;
import relevo.drive.RegionTest;
import relevo.drive.Almacen;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.InicioSesion;
import relevo.drive.Nube;

/** Dos PCs (procesos con carpetas distintas) compartiendo un mundo a través de {@link DriveFalso}, con el Ayudante de verdad. */
public final class DriveTest {
	private static DriveFalso drive;
	private static Path raiz;

	public static void main(String[] args) throws Exception {
		if (args.length > 0) {
			enPc(args);
			return;
		}

		// Si no, el Drive de mentira dejaría el proceso abierto tras un fallo.
		Thread.setDefaultUncaughtExceptionHandler((hilo, error) -> {
			error.printStackTrace();
			System.exit(1);
		});
		InvitacionTest.probar();
		RegionTest.probar();
		raiz = Files.createTempDirectory("relevo-test");
		drive = new DriveFalso(0);
		System.setProperty("relevo.api", "http://127.0.0.1:" + drive.puerto);
		System.setProperty("relevo.token", "http://127.0.0.1:" + drive.puerto + "/token");
		turnos();
		Path a = raiz.resolve("a/saves/mundo"), b = raiz.resolve("b/saves/mundo");

		// El dueño prepara el mundo y lo sube entero por primera vez, con errores de Google por medio.
		Random azar = new Random(1);
		escribir(a, "level.dat", azar, 500);
		escribir(a, "region/r.0.0.mca", azar, 300_000);
		escribir(a, "region/r.0.1.mca", azar, 0);
		escribir(a, "region/copia.mca", Files.readAllBytes(a.resolve("region/r.0.0.mca")));
		escribir(a, "playerdata/ñandú.dat", azar, 900);
		escribir(a, "session.lock", azar, 3);
		pc("a", "crear");
		drive.fallaCada = 4;
		ayudante("a", "s1", "fin", 0);
		drive.fallaCada = 0;
		igual(drive.deMundo(), 3L, "archivos en Drive (sin repetidos, vacíos ni session.lock)");
		igual(fase(), "LIBRE", "estado tras el backup");

		// El amigo lo baja y queda idéntico. Entra un token caducado por medio.
		Files.createDirectories(raiz.resolve("b"));
		Files.copy(raiz.resolve("a/cuenta.json"), raiz.resolve("b/cuenta.json"));
		pc("b", "cuenta");
		drive.caducarToken();
		pc("b", "abrir");
		mismoMundo(a, b);
		String primera = huellas(a);

		// Juega, borra un archivo y añade otro: solo sube lo cambiado, en una sola copia.
		drive.subidos.set(0);
		escribir(b, "region/r.0.0.mca", azar, 310_000);
		escribir(b, "region/r.5.5.mca", azar, 1000);
		Files.delete(b.resolve("playerdata/ñandú.dat"));
		ayudante("b", "s2", null, 0); // Sin orden: como un crasheo o Alt+F4.
		igual(drive.subidos.get(), 2, "archivos subidos en la segunda copia");
		igual(drive.deMundo(), 5L, "archivos en Drive, con los de la copia anterior");

		// El dueño abre su mundo y lo tiene al día.
		pc("a", "abrir");
		mismoMundo(a, b);

		// Se le apaga el PC sin subir; el amigo continúa; el dueño vuelve: nada se pisa y su copia queda aparte.
		escribir(a, "region/solo-de-a.mca", azar, 2000);
		pc("b", "abrir");
		escribir(b, "region/solo-de-b.mca", azar, 2000);
		ayudante("b", "s3", "fin", 0);
		ayudante("a", "s4", "fin", 1);
		pc("a", "abrir");
		mismoMundo(a, b);

		try (Stream<Path> mundos = Files.list(a.getParent())) {
			Path copia = mundos.filter(m -> m.getFileName().toString().startsWith("mundo (copia")).findFirst().orElseThrow();
			igual(Files.exists(copia.resolve("region/solo-de-a.mca")), true, "la copia apartada conserva lo del dueño");
		}

		// Relevo: b recibe la réplica de a y sigue él; a no sube nada y al volver tiene lo de b.
		escribir(a, "region/antes-del-relevo.mca", azar, 2000);
		pc("a", "foto");
		try (Stream<Path> todo = Files.walk(raiz.resolve("a/objetos"))) {
			for (Path objeto : (Iterable<Path>) todo.filter(Files::isRegularFile)::iterator) {
				Path destino = raiz.resolve("b").resolve(raiz.resolve("a").relativize(objeto));
				Files.createDirectories(destino.getParent());
				Files.copy(objeto, destino, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		Files.copy(raiz.resolve("a/replica.json"), raiz.resolve("b/replica.json"));
		pc("b", "asumir");
		escribir(a, "level.dat", azar, 510); // Minecraft guarda otra vez al cerrarse.
		ayudante("a", "s5", "relevado", 0);
		ayudante("b", "s6", "fin", 0); // Se le cierra el juego antes de llegar a abrirlo: se publica la réplica.
		pc("a", "abrir");
		igual(Files.exists(a.resolve("region/antes-del-relevo.mca")), true, "lo jugado antes del relevo");
		pc("b", "abrir");
		mismoMundo(a, b);

		// Un archivo del mapa: si solo corren los relojes no se sube nada; si cambia un chunk, solo ese.
		escribir(b, "region/r.1.1.mca", RegionTest.ejemplo(10, false));
		ayudante("b", "m1", "fin", 0);
		pc("a", "abrir");
		long enDrive = drive.deMundo();
		drive.subidos.set(0);
		escribir(a, "region/r.1.1.mca", RegionTest.ejemplo(20, false));
		ayudante("a", "m2", "fin", 0);
		igual(drive.subidos.get(), 0, "archivos subidos si solo corren los relojes");
		pc("b", "abrir");
		igual(java.util.Arrays.equals(Files.readAllBytes(b.resolve("region/r.1.1.mca")), RegionTest.ejemplo(10, false)), true, "mapa sin cambios");
		escribir(b, "region/r.1.1.mca", RegionTest.ejemplo(10, true));
		ayudante("b", "m3", "fin", 0);
		igual(drive.subidos.get(), 1, "archivos subidos al cambiar un chunk");
		igual(drive.deMundo(), enDrive + 1, "base y parche en Drive");
		pc("a", "abrir");
		mismoMundo(a, b);
		pc("a", "abrir"); // Y no parece cambiado por fuera.
		pc("b", "abrir");

		// Se vuelve a la copia más vieja y luego a la que había justo antes.
		String ultima = huellas(b);
		igual(copias(), 6L, "copias anteriores en Drive");
		pc("a", "volver", "5");
		ayudante("a", "v1", "fin", 0);
		pc("b", "abrir");
		igual(huellas(b), primera, "mundo al volver a la primera copia");
		pc("a", "volver", "0");
		ayudante("a", "v2", "fin", 0);
		pc("b", "abrir");
		igual(huellas(b), ultima, "mundo al arrepentirse");
		igual(copias(), 7L, "copias tras pasar del máximo");
		pc("b", "completas", "7");

		// Una copia que se quedó a medias no estorba.
		drive.porNombre("copia-8").datos = new byte[0];
		pc("b", "completas", "6");

		// Si no cabe, se sacrifican las copias viejas y no el mundo de ahora.
		drive.caben = drive.deMundo();
		escribir(b, "region/r.8.8.mca", azar, 5000);
		String nueva = huellas(b);
		ayudante("b", "c1", "fin", 0);
		drive.caben = Long.MAX_VALUE;
		igual(copias() < 7, true, "se han borrado copias viejas para hacer sitio");
		pc("a", "abrir");
		igual(huellas(a), nueva, "mundo subido con Drive casi lleno");

		// Drive lleno: avisa, no estropea la versión buena y luego se recupera.
		String antes = new String(drive.porNombre("mundo.json").datos, StandardCharsets.UTF_8);
		pc("b", "abrir");
		escribir(b, "region/r.9.9.mca", azar, 5000);
		drive.lleno = true;
		ayudante("b", "s7", "fin", 1);
		igual(new String(drive.porNombre("mundo.json").datos, StandardCharsets.UTF_8), antes, "manifiesto con Drive lleno");
		drive.lleno = false;
		ayudante("b", "s8", "fin", 0);

		// Una copia maliciosa no puede escribir fuera del mundo.
		pc("a", "trampa");
		igual(Files.exists(raiz.resolve("a/saves/fuera.txt")), false, "archivo escrito fuera del mundo");

		System.out.println("DriveTest: todo bien");
		System.exit(0);
	}

	/** Varios PCs pulsan Jugar a la vez: solo puede entrar uno. */
	private static void turnos() throws Exception {
		List<Nube> pcs = new ArrayList<>();
		Cuenta cuenta = null;

		for (int i = 0; i < 4; i++) {
			Cuenta otra = cuenta == null ? new Cuenta() : Guardado.GSON.fromJson(Guardado.GSON.toJson(cuenta), Cuenta.class);
			otra.clienteId = "cliente";
			otra.clienteSecreto = "secreto";
			otra.refresco = "refresco";
			otra.equipo = "pc" + i;
			pcs.add(new Nube(otra));

			if (cuenta == null) {
				cuenta = otra;
				pcs.get(0).crear("turnos");
			}
		}

		igual(pcs.get(0).tomar("primera"), true, "la primera vez, sin turnos");
		pcs.get(0).avisar(Nube.Fase.LIBRE, "primera", null, null);
		ExecutorService hilos = Executors.newFixedThreadPool(pcs.size());

		for (int ronda = 0; ronda < 25; ronda++) {
			String sesion = "r" + ronda + "-";
			List<Future<Boolean>> intentos = new ArrayList<>();
			drive.pierdeRespuesta = ronda % 5 == 0;

			for (int i = 0; i < pcs.size(); i++) {
				int pc = i;
				intentos.add(hilos.submit(() -> pcs.get(pc).tomar(sesion + pc)));
			}

			int ganador = -1, ganadores = 0;

			for (int i = 0; i < pcs.size(); i++) {
				if (intentos.get(i).get()) {
					ganador = i;
					ganadores++;
				}
			}

			if (ganadores != 1) {
				throw new AssertionError("ronda " + ronda + ": han entrado " + ganadores);
			}

			igual(pcs.get(0).estado().sesion, sesion + ganador, "quién tiene el mundo");
			pcs.get(ganador).avisar(Nube.Fase.LIBRE, sesion + ganador, null, null);
		}

		// Un PC coge el turno y se apaga antes de decirlo: al rato se puede seguir.
		DriveFalso.Archivo roto = new DriveFalso.Archivo();
		roto.nombre = "turno-roto";
		drive.archivos.put(pcs.get(0).estado().turnos.get(0), roto);
		igual(pcs.get(1).tomar("pronto"), false, "turno recién cogido por otro");
		roto.fecha = Instant.now().minusSeconds(500);
		igual(pcs.get(1).tomar("tarde"), true, "turno abandonado");
		hilos.shutdown();
		drive.archivos.clear();
	}

	private static long copias() {
		return drive.archivos.values().stream().filter(archivo -> archivo.nombre.startsWith("copia-")).count();
	}

	/** Lo que pasa dentro de cada PC. */
	private static void enPc(String[] args) throws Exception {
		Path saves = Path.of(args[1]);
		Cuenta cuenta = Guardado.cuenta();
		Local local = Guardado.local();
		Nube nube = new Nube(cuenta);

		switch (args[0]) {
		case "crear" -> {
			cuenta.clienteId = "cliente";
			cuenta.clienteSecreto = "secreto";
			InicioSesion.conectar(cuenta, direccion -> new Thread(() -> navegador(direccion)).start());
			cuenta.jugador = "Jugador";
			cuenta.mundo = saves.resolve("mundo").toString();
			nube.crear("mundo");
			cuenta.guardar();
			local.pendiente = true;
			local.guardar();
		}
		case "cuenta" -> {
			cuenta.mundo = saves.resolve("mundo").toString();
			cuenta.equipo = "otro-pc";
			cuenta.guardar();
		}
		case "abrir" -> {
			Manifiesto enDrive = nube.manifiesto();

			if (local.pendiente && !nube.esBase(enDrive, local)) {
				Almacen.apartar(cuenta, local);
			} else if (Files.exists(cuenta.rutaMundo()) && local.version >= 0 && Almacen.tocado(cuenta.rutaMundo(), local)) {
				throw new AssertionError("el mundo parece tocado y no lo está");
			}

			nube.bajar(enDrive, 4, (x, y) -> { });
			Almacen.materializar(enDrive, cuenta.rutaMundo(), local, (x, y) -> { });
			local.pendiente = true;
			local.guardar();
		}
		case "foto" -> {
			Almacen.guardar(Almacen.REPLICA, Almacen.capturar(cuenta.rutaMundo(), local));
			local.guardar();
		}
		case "asumir" -> {
			local.version = Almacen.leer(Almacen.REPLICA).version;
			local.asumir = true;
			local.pendiente = false;
			local.guardar();
		}
		case "completas" -> igual(nube.copias().size(), Integer.parseInt(args[2]), "copias a las que se puede volver");
		case "volver" -> {
			Manifiesto previa = nube.copias().get(Integer.parseInt(args[2]));
			nube.bajar(previa, 4, (x, y) -> { });
			previa.version = nube.manifiesto().version;
			Almacen.guardar(Almacen.REPLICA, previa);
			local.version = previa.version;
			local.asumir = true;
			local.pendiente = false;
			local.guardar();
		}
		case "trampa" -> {
			Manifiesto trampa = Almacen.leer(Almacen.PUBLICADO);
			trampa.archivos.put("../fuera.txt", trampa.archivos.get("level.dat"));

			try {
				Almacen.materializar(trampa, saves.resolve("otro"), local, (x, y) -> { });
				throw new AssertionError("se ha aceptado una ruta fuera del mundo");
			} catch (IOException e) {
				// Es lo que tiene que pasar.
			}
		}
		default -> throw new IllegalArgumentException(args[0]);
		}
	}

	/** Hace de navegador: primero alguien intenta colar una respuesta ajena y luego llega la buena. */
	private static void navegador(String direccion) {
		Map<String, String> datos = new HashMap<>();

		for (String par : direccion.substring(direccion.indexOf('?') + 1).split("&")) {
			datos.put(par.split("=")[0], URLDecoder.decode(par.split("=")[1], StandardCharsets.UTF_8));
		}

		try {
			for (String estado : new String[] {"otro", datos.get("state")}) {
				HttpURLConnection conexion = (HttpURLConnection) URI.create(datos.get("redirect_uri") + "/?state=" + estado + "&code=" + datos.get("code_challenge")).toURL().openConnection();
				igual(conexion.getResponseCode(), estado.equals("otro") ? 400 : 200, "respuesta de Google con state " + (estado.equals("otro") ? "ajeno" : "propio"));
			}
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	private static Process java(String pc, String clase, String... args) throws IOException {
		List<String> orden = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"),
				"-Drelevo.dir=" + raiz.resolve(pc), "-Drelevo.api=http://127.0.0.1:" + drive.puerto, "-Drelevo.token=http://127.0.0.1:" + drive.puerto + "/token", clase));
		orden.addAll(List.of(args));
		return new ProcessBuilder(orden).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
	}

	private static void pc(String pc, String accion, String... mas) throws Exception {
		List<String> args = new ArrayList<>(List.of(accion, raiz.resolve(pc).resolve("saves").toString()));
		args.addAll(List.of(mas));
		terminar(java(pc, DriveTest.class.getName(), args.toArray(String[]::new)), 0, pc + " " + String.join(" ", args.get(0), String.join(" ", mas)));
	}

	/** Con {@code orden} nula se corta la entrada, como cuando Minecraft desaparece. */
	private static void ayudante(String pc, String sesion, String orden, int esperado) throws Exception {
		if (!"relevado".equals(orden)) {
			String equipo = pc.equals("b") ? "otro-pc" : "a";
			DriveFalso.Archivo estado = drive.porNombre("estado.json");
			estado.datos = ("{\"fase\":\"JUGANDO\",\"sesion\":\"" + sesion + "\",\"equipo\":\"" + equipo + "\"}").getBytes(StandardCharsets.UTF_8);
		}

		Process proceso = java(pc, "relevo.drive.Ayudante", sesion);

		if (orden != null) {
			proceso.getOutputStream().write((orden + "\n").getBytes(StandardCharsets.UTF_8));
			proceso.getOutputStream().flush();
		} else {
			proceso.getOutputStream().close();
		}

		terminar(proceso, esperado, pc + " ayudante " + orden);
	}

	private static void terminar(Process proceso, int esperado, String que) throws Exception {
		if (!proceso.waitFor(90, TimeUnit.SECONDS)) {
			proceso.destroyForcibly();
			throw new AssertionError(que + ": no termina");
		}

		igual(proceso.exitValue(), esperado, que);
	}

	private static String fase() {
		return new String(drive.porNombre("estado.json").datos, StandardCharsets.UTF_8).replaceAll("(?s).*\"fase\": \"(\\w+)\".*", "$1");
	}

	private static void escribir(Path mundo, String ruta, Random azar, int tam) throws IOException {
		byte[] datos = new byte[tam];
		azar.nextBytes(datos);
		escribir(mundo, ruta, datos);
	}

	private static void escribir(Path mundo, String ruta, byte[] datos) throws IOException {
		Files.createDirectories(mundo.resolve(ruta).getParent());
		Files.write(mundo.resolve(ruta), datos);
	}

	private static void mismoMundo(Path a, Path b) throws IOException {
		igual(huellas(a), huellas(b), "los dos mundos");
	}

	private static String huellas(Path mundo) throws IOException {
		TreeMap<String, String> huellas = new TreeMap<>();

		try (Stream<Path> todo = Files.walk(mundo)) {
			for (Path archivo : (Iterable<Path>) todo.filter(Files::isRegularFile)::iterator) {
				String ruta = mundo.relativize(archivo).toString();

				if (!ruta.equals("session.lock")) {
					huellas.put(ruta, DriveFalso.sha(Files.readAllBytes(archivo)));
				}
			}
		}

		return huellas.toString();
	}

	private static void igual(Object real, Object esperado, String que) {
		if (!esperado.equals(real)) {
			throw new AssertionError(que + ": esperaba " + esperado + " y hay " + real);
		}

		System.out.println("bien: " + que);
	}
}
