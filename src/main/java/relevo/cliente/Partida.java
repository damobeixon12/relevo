package relevo.cliente;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.HttpUtil;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import relevo.drive.Almacen;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Almacen.Progreso;
import relevo.drive.Ayudante;
import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.Nube;
import relevo.drive.Nube.Estado;
import relevo.drive.Nube.Fase;
import relevo.host.Emisor;
import relevo.host.Mensaje;
import relevo.host.Mensaje.Tipo;

/** Une el motor con Minecraft: abrir el mundo compartido, hostearlo, unirse y cerrar. */
public final class Partida implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("relevo");

	/** Nuestra reserva del mundo en Drive mientras lo tenemos abierto. */
	private static volatile String sesion;
	/** Todo lo que toca Drive o la carpeta del mundo fuera de la partida, de uno en uno. */
	static final ExecutorService HILO = Executors.newSingleThreadExecutor(tarea -> {
		Thread hilo = new Thread(tarea, "relevo");
		hilo.setDaemon(true);
		return hilo;
	});
	private static volatile boolean permitido;
	private static volatile boolean cedida;
	private static volatile boolean ensenarBackup;
	/** Le estamos pasando la partida a un amigo para seguir jugando en su PC. */
	private static volatile boolean pasando;

	@Override
	public void onInitializeClient() {
		Mensaje.registrar();
		ServerPlayNetworking.registerGlobalReceiver(Mensaje.TYPE, (mensaje, contexto) -> {
			if (Emisor.actual != null) {
				Emisor.actual.recibir(contexto.player(), mensaje);
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(Mensaje.TYPE, (mensaje, contexto) -> recibir(mensaje));

		ServerLifecycleEvents.SERVER_STARTED.register(Partida::alEmpezar);
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (Emisor.actual != null) {
				Emisor.actual.tick();
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			if (Emisor.actual != null) {
				Emisor.actual = null;
				sesion = null;
				Proceso.orden(cedida ? "relevado" : "fin");
				ensenarBackup = true;
			}
		});

		ServerPlayConnectionEvents.JOIN.register((conexion, envio, server) -> {
			if (Emisor.actual != null) {
				Emisor.actual.entra(conexion.player);
			}
		});

		ClientPlayConnectionEvents.JOIN.register((conexion, envio, minecraft) -> {
			if (Emisor.actual != null && minecraft.getSingleplayerServer() != null) {
				abrirAInvitados(minecraft.getSingleplayerServer());
				return;
			}

			Receptor.actual = null;

			if (minecraft.getSingleplayerServer() == null && ClientPlayNetworking.canSend(Mensaje.TYPE)) {
				cuentaLista(cuenta -> envio.sendPacket(Mensaje.de(Tipo.HOLA, Nube.prueba(cuenta))));
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((conexion, minecraft) -> {
			Receptor receptor = Receptor.actual;

			if (receptor != null) {
				receptor.cerrar();
			}
		});

		ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> HILO.execute(Partida::retomarSubida));
		ScreenEvents.AFTER_INIT.register((minecraft, pantalla, ancho, alto) -> botones(minecraft, pantalla, ancho));
	}

	private interface ConCuenta {
		void hacer(Cuenta cuenta) throws IOException;
	}

	private static void cuentaLista(ConCuenta accion) {
		try {
			Cuenta cuenta = Guardado.cuenta();

			if (cuenta.lista()) {
				accion.hacer(cuenta);
			}
		} catch (IOException e) {
			LOG.error("No se puede usar la configuración de Relevo", e);
		}
	}

	private static void botones(Minecraft minecraft, Screen pantalla, int ancho) {
		if (pantalla instanceof TitleScreen || pantalla instanceof JoinMultiplayerScreen) {
			abandonar();
		}

		if (pantalla instanceof TitleScreen) {
			if (ensenarBackup) {
				ensenarBackup = false;
				boolean volver = pasando && cedida;
				pasando = false;
				minecraft.tell(() -> minecraft.setScreen(new PantallaMundo(pantalla, volver)));
			}

			Screens.getButtons(pantalla).add(Button.builder(Component.literal("Mundo compartido"),
					boton -> minecraft.setScreen(new PantallaMundo(pantalla, false))).bounds(ancho / 2 + 104, pantalla.height / 4 + 48, 110, 20).build());
		} else if (pantalla instanceof PauseScreen && Emisor.actual != null && minecraft.getSingleplayerServer() != null) {
			Screens.getButtons(pantalla).add(Button.builder(Component.literal("Pasar la partida…"),
					boton -> minecraft.setScreen(new PantallaAmigos(pantalla))).bounds(ancho / 2 + 2, 8, 150, 20).build());
			cuentaLista(cuenta -> Screens.getButtons(pantalla).add(Button.builder(Component.literal("Invitar a un amigo"), boton -> {
				try {
					minecraft.keyboardHandler.setClipboard(Invitacion.codigo(cuenta));
					boton.setMessage(Component.literal("Copiado. ¡Es secreto!"));
				} catch (IOException e) {
					LOG.error("No se puede crear el código", e);
				}
			}).bounds(ancho / 2 - 152, 8, 150, 20).build()));
		} else if (pantalla instanceof GenericMessageScreen || pantalla instanceof ProgressScreen) {
			// Mientras se cierra el mundo, explica por qué tarda.
			ScreenEvents.afterRender(pantalla).register((actual, dibujo, x, y, parcial) -> {
				String mensaje = Emisor.mensaje();

				if (mensaje != null) {
					dibujo.drawCenteredString(minecraft.font, mensaje, actual.width / 2, actual.height / 2 + 24, 0xFFFFFFFF);
				}
			});
		}
	}

	// ---- Hostear ----

	private static void alEmpezar(MinecraftServer server) {
		cedida = false;

		if (sesion != null && server instanceof IntegratedServer) {
			cuentaLista(cuenta -> Emisor.actual = new Emisor(server, cuenta, Guardado.local(), sesion, Proceso::callar));
		}
	}

	private static void abrirAInvitados(IntegratedServer server) {
		if (server.isPublished()) {
			return;
		}

		boolean prueba = Boolean.getBoolean("relevo.prueba");

		boolean trucos = server.getWorldData().isAllowCommands();
		int[] fijo = {0};
		cuentaLista(cuenta -> fijo[0] = cuenta.puerto);

		// Si otro programa ya usa el puerto del router, se sigue como siempre y se entra por e4mc.
		if (fijo[0] > 0 && server.publishServer(null, trucos, fijo[0])) {
			server.setUsesAuthentication(!prueba);
			Proceso.orden("puerto " + fijo[0]);
			return;
		}

		int puerto = HttpUtil.getAvailablePort();

		if (server.publishServer(null, trucos, puerto)) {
			// Solo en las pruebas. En una partida normal la dirección la da e4mc.
			if (prueba) {
				server.setUsesAuthentication(false);
				direccion("127.0.0.1:" + puerto);
			}
		} else {
			LOG.error("No se ha podido abrir el mundo a los invitados");
		}
	}

	/** Lo llama el mixin de e4mc cuando hay dirección: se apunta en Drive para que los demás entren con un botón. */
	public static void direccion(String direccion) {
		if (Emisor.actual != null) {
			Proceso.orden("direccion " + direccion);
		}
	}

	/** Lo llama el mixin del server, justo antes de cerrarse. */
	public static void antesDeCerrar(MinecraftServer server) {
		if (Emisor.actual != null && server instanceof IntegratedServer) {
			cedida = Emisor.actual.ceder();
		}
	}

	/** Cierra el mundo aquí para que lo abra ese amigo, y luego se vuelve a entrar con él. */
	static void pasar(String amigo) {
		Minecraft minecraft = Minecraft.getInstance();

		if (Emisor.actual == null || minecraft.level == null) {
			return;
		}

		Emisor.actual.elegido = amigo;
		pasando = true;
		//#if <1.21.6
		minecraft.level.disconnect();
		minecraft.disconnect(new GenericMessageScreen(Component.literal("Pasando la partida…")));
		//#else
		//$ minecraft.level.disconnect(Component.literal("Pasando la partida…"));
		//$ minecraft.disconnect(new GenericMessageScreen(Component.literal("Pasando la partida…")), false);
		//#end
		minecraft.setScreen(new TitleScreen());
	}

	// ---- Unirse ----

	/** Por dónde entrar: directo a su PC si se puede y, si no, por e4mc. Nulo si aún no hay por dónde. Tarda: no llamar desde el hilo del juego. */
	static String entrada(Estado estado) {
		if (estado.directa != null) {
			ServerAddress directa = ServerAddress.parseString(estado.directa);

			try (Socket prueba = new Socket()) {
				prueba.connect(new InetSocketAddress(directa.getHost(), directa.getPort()), 3000);
				return estado.directa;
			} catch (IOException e) {
				LOG.info("No se llega directo al PC de {}: se usa e4mc", estado.jugador);
			}
		}

		return estado.direccion;
	}

	private static void recibir(Mensaje mensaje) {
		if (mensaje.tipo() == Tipo.APTO) {
			cuentaLista(cuenta -> Receptor.actual = new Receptor(cuenta, mensaje.texto()));
		} else if (Receptor.actual != null) {
			Receptor.actual.recibir(mensaje);
		}
	}

	/** Nos hemos ido de la partida por nuestra cuenta. Si justo nos la habían pasado, se sube. */
	private static void abandonar() {
		Receptor receptor = Receptor.actual;
		Receptor.actual = null;

		if (receptor != null) {
			HILO.execute(() -> {
				if (receptor.esperar()) {
					Proceso.orden("fin");
				}
			});
		}
	}

	static void unirse(String direccion) {
		Minecraft minecraft = Minecraft.getInstance();
		Receptor.actual = null;
		ConnectScreen.startConnecting(new PantallaMundo(new TitleScreen(), false), minecraft, ServerAddress.parseString(direccion),
				new ServerData("Mundo compartido", direccion, ServerData.Type.OTHER), false, null);
	}

	/** Al cortarse la conexión con el host: qué pantalla sale en vez de "Conexión perdida". Nulo si no era nuestro mundo. */
	public static Screen alDesconectar() {
		Receptor receptor = Receptor.actual;
		Receptor.actual = null;
		return receptor == null ? null : new PantallaMundo(new TitleScreen(), receptor);
	}

	// ---- Abrir el mundo en este PC ----

	private static boolean esElCompartido(Path carpeta) throws IOException {
		Cuenta cuenta = Guardado.cuenta();
		return cuenta.lista() && carpeta.toAbsolutePath().normalize().equals(cuenta.rutaMundo().toAbsolutePath().normalize());
	}

	/** Lo llama el mixin al abrir cualquier mundo. Verdadero si en vez de abrirlo hay que pasar antes por Drive. */
	public static boolean interceptar(String nombre) {
		if (permitido) {
			permitido = false;
			return false;
		}

		try {
			if (!esElCompartido(Minecraft.getInstance().getLevelSource().getLevelPath(nombre))) {
				return false;
			}
		} catch (IOException e) {
			LOG.error("No se puede leer la configuración de Relevo", e);
		}

		Minecraft.getInstance().setScreen(new PantallaMundo(new TitleScreen(), true));
		return true;
	}

	/** ¿Este server tiene abierto el mundo compartido? También si se juega sin conexión. */
	public static boolean compartido(MinecraftServer server) {
		try {
			return esElCompartido(server.getWorldPath(LevelResource.ROOT));
		} catch (IOException e) {
			LOG.error("No se puede leer la configuración de Relevo", e);
			return false;
		}
	}

	/**
	 * Si el mundo de este PC tiene cambios que no van a poder subirse, los guarda aparte con otro nombre.
	 * Devuelve ese nombre, o nulo si no había nada que guardar.
	 */
	static String apartarCambios(Cuenta cuenta, Local local) throws IOException {
		if (local.asumir) {
			// Lo que nos pasaron está aún en el almacén: se deja como mundo antes de apartarlo.
			Almacen.materializar(Almacen.leer(Almacen.REPLICA), cuenta.rutaMundo(), local, (hecho, total) -> { });
			local.asumir = false;
			local.pendiente = true;
			local.guardar();
		}

		if (Files.isDirectory(cuenta.rutaMundo()) && (local.pendiente || local.version >= 0 && Almacen.tocado(cuenta.rutaMundo(), local))) {
			return Almacen.apartar(cuenta, local);
		}

		return null;
	}

	/**
	 * Deja listo el mundo para abrirlo en este PC, con la reserva ya hecha. {@code copia} es la réplica de una partida cortada,
	 * o nulo para usar lo último de Drive o lo que este PC tenga sin subir. Devuelve lo mismo que {@link #apartarCambios}.
	 */
	static String preparar(Cuenta cuenta, Nube nube, Manifiesto copia, Progreso progreso) throws IOException {
		Local local = Guardado.local();
		Manifiesto origen = copia;

		if (local.asumir) {
			origen = Almacen.leer(Almacen.REPLICA);
		} else if (origen == null) {
			Manifiesto enDrive = nube.manifiesto();
			boolean existe = Files.isDirectory(cuenta.rutaMundo());

			if (!existe) {
				local.version = -1;
				local.pendiente = false;
			}

			// Lo nuestro sale de lo último que hay en Drive: no hay nada que bajar, aunque tengamos cambios sin subir.
			if (existe && nube.esBase(enDrive, local)) {
				local.version = enDrive.version;
				local.pendiente = true;
				local.guardar();
				return null;
			}

			if (enDrive.version == 0) {
				throw new ErrorDrive("El mundo aún no se ha subido a Drive. Tiene que hacerlo el dueño.");
			}

			nube.bajar(enDrive, 6, progreso);
			Almacen.guardar(Almacen.PUBLICADO, enDrive);
			origen = enDrive;
		}

		String apartado = local.asumir ? null : apartarCambios(cuenta, local);

		Almacen.materializar(origen, cuenta.rutaMundo(), local, progreso);
		local.asumir = false;
		local.pendiente = true;
		local.guardar();
		return apartado;
	}

	/** Reserva el mundo y arranca el ayudante, que la mantiene. Nulo si se ha adelantado otro. */
	static String reservar(Nube nube) throws IOException {
		String nueva = UUID.randomUUID().toString();

		if (!nube.tomar(nueva)) {
			return null;
		}

		Proceso.iniciar(nueva);
		return nueva;
	}

	/** Con {@code nueva} nula se juega sin Drive ni invitados, y se sube en otro momento. */
	static void abrir(Cuenta cuenta, String nueva) {
		Minecraft minecraft = Minecraft.getInstance();
		sesion = nueva;
		permitido = true;
		minecraft.createWorldOpenFlows().openWorld(cuenta.rutaMundo().getFileName().toString(), () -> {
			if (sesion != null && Emisor.actual == null) {
				sesion = null;
				Proceso.orden("fin"); // No se ha llegado a abrir: se suelta la reserva.
			}

			minecraft.setScreen(new TitleScreen());
		});
	}

	/** Al arrancar Minecraft: si la última vez se apagó el PC o no había internet, se sube ahora. */
	private static void retomarSubida() {
		cuentaLista(cuenta -> {
			if (Ayudante.ocupado()) {
				return;
			}

			Local local = Guardado.local();

			if (local.pendiente || local.asumir) {
				subirPendiente(cuenta, new Nube(cuenta), local);
			}
		});
	}

	/** Sube lo que se quedó a medias, si nadie ha seguido jugando mientras tanto. */
	static void subirPendiente(Cuenta cuenta, Nube nube, Local local) throws IOException {
		Estado estado = nube.estado();
		Manifiesto enDrive = nube.manifiesto();

		if (local.asumir) {
			local.version = Almacen.leer(Almacen.REPLICA).version;
		}

		if ((estado.fase == Fase.LIBRE || cuenta.equipo.equals(estado.equipo)) && nube.esBase(enDrive, local) && reservar(nube) != null) {
			Proceso.orden("fin");
		}
	}

	static Path carpetaNueva(Minecraft minecraft, String nombre) {
		Path carpeta = minecraft.getLevelSource().getLevelPath(nombre);

		for (int numero = 2; Files.exists(carpeta); numero++) {
			carpeta = minecraft.getLevelSource().getLevelPath(nombre + " (" + numero + ")");
		}

		return carpeta.toAbsolutePath();
	}
}
