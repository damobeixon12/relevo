package relevo.cliente;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageException;
import net.minecraft.world.level.storage.LevelStorageSource;
//#if <26.3
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
//#end
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import relevo.drive.Almacen;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Ayudante;
import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.InicioSesion;
import relevo.drive.Nube;
import relevo.drive.Nube.Estado;
import relevo.drive.Nube.Fase;

/** "Mundo compartido": prepararlo la primera vez y, después, mirar en Drive cómo está y hacer lo que toque. */
final class PantallaMundo extends Screen {
	private static final Logger LOG = LoggerFactory.getLogger("relevo");
	private static final int MUNDOS = 5;
	/** El de siempre de Minecraft. Quien use otro lo puede cambiar en cuenta.json. */
	private static final int PUERTO = 25565;

	private final Screen anterior;
	/** Se ha pedido jugar: en cuanto se pueda se entra, sin más preguntas. */
	private boolean entrar;
	/** Venimos de una partida que se ha cortado. */
	private Receptor receptor;

	private String texto = "Mirando cómo está el mundo…";
	private List<Boton> botones = List.of();
	/** Hay trabajo en marcha: no se puede salir a medias. */
	private volatile boolean ocupada;
	/** Cuándo volver a mirar. 0 = cuando lo pida el jugador. */
	private volatile long proxima;

	private record Boton(String nombre, Runnable accion) {
	}

	private interface Tarea {
		void hacer() throws IOException;
	}

	PantallaMundo(Screen anterior, boolean entrar) {
		super(Component.literal("Mundo compartido"));
		this.anterior = anterior;
		this.entrar = entrar;
		proxima = 1;
	}

	PantallaMundo(Screen anterior, Receptor receptor) {
		this(anterior, true);
		this.receptor = receptor;
	}

	// ---- Dibujo ----

	@Override
	protected void init() {
		MultiLineTextWidget parrafo = new MultiLineTextWidget(Component.literal(texto), font).setMaxWidth(Math.min(width - 40, 340)).setCentered(true);
		int y = Math.max(34, height / 2 - (parrafo.getHeight() + 16 + botones.size() * 24) / 2 - 10);
		parrafo.setPosition((width - parrafo.getWidth()) / 2, y);
		addRenderableWidget(parrafo);
		y += parrafo.getHeight() + 16;

		for (Boton boton : botones) {
			addRenderableWidget(Button.builder(Component.literal(boton.nombre), pulsado -> boton.accion.run()).bounds(width / 2 - 130, y, 260, 20).build());
			y += 24;
		}

		if (!ocupada) {
			addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, boton -> onClose()).bounds(width / 2 - 60, height - 28, 120, 20).build());
		}
	}

	@Override
	public void render(net.minecraft.client.gui.GuiGraphics dibujo, int x, int y, float parcial) {
		super.render(dibujo, x, y, parcial);
		dibujo.drawCenteredString(font, title, width / 2, 14, 0xFFFFFFFF);
	}

	@Override
	public void tick() {
		long ahora = Util.getMillis();

		if (proxima != 0 && ahora >= proxima && !ocupada) {
			hacer(this::revisar);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return !ocupada;
	}

	@Override
	public void onClose() {
		minecraft.setScreen(anterior);
	}

	private void mostrar(String nuevo, Boton... nuevos) {
		List<Boton> lista = List.of(nuevos);
		Minecraft.getInstance().execute(() -> {
			boolean igual = nuevo.equals(texto) && lista.stream().map(Boton::nombre).toList().equals(botones.stream().map(Boton::nombre).toList());
			texto = nuevo;
			botones = lista;

			// Sin cambios no se redibuja: quitaría el foco del teclado a cada rato.
			if (!igual && minecraft != null && minecraft.screen == this) {
				rebuildWidgets();
			}
		});
	}

	/** Todo lo que toca Drive o el disco va en un solo hilo aparte, en orden. */
	private void hacer(Tarea tarea) {
		if (ocupada) {
			return; // Doble clic: abriría el mundo dos veces.
		}

		ocupada = true;
		proxima = 0;
		Partida.HILO.execute(() -> {
			try {
				tarea.hacer();
			} catch (ErrorDrive e) {
				LOG.warn("Mundo compartido: {}", e.getMessage());
				entrar = false;
				mostrar(e.getMessage(), reintentar());
			} catch (IOException | RuntimeException e) {
				LOG.error("Mundo compartido", e);
				entrar = false;
				mostrar("No se ha podido terminar. ¿Hay internet?\n(" + e + ")", reintentar());
			} finally {
				Minecraft.getInstance().execute(() -> {
					ocupada = false;

					if (minecraft != null && minecraft.screen == this) {
						rebuildWidgets();
					}
				});
			}
		});
	}

	private Boton reintentar() {
		return new Boton("Volver a intentarlo", () -> hacer(this::revisar));
	}

	private void progreso(String que, long hecho, long total) {
		mostrar(total == 0 ? que : String.format(Locale.ROOT, "%s\n%.0f de %.0f MB", que, hecho / 1048576.0, total / 1048576.0));
	}

	private void volverEn(long milisegundos) {
		proxima = Util.getMillis() + milisegundos;
	}

	// ---- Qué toca ahora ----

	private void revisar() throws IOException {
		Cuenta cuenta = Guardado.cuenta();

		if (!cuenta.lista()) {
			configurar(cuenta);
			return;
		}

		if (receptor != null && receptor.esperar()) {
			String nuestra = receptor.sesionNueva;
			receptor = null;
			preparar(cuenta, new Nube(cuenta), nuestra, null);
			return;
		}

		if (Proceso.activo()) {
			mostrar(Proceso.progreso().isEmpty() ? "Guardando el mundo…" : Proceso.progreso() + "\n\nNo apagues el PC.",
					new Boton("Dejarlo para la próxima vez", () -> Proceso.orden("dejar")));
			volverEn(500);
			return;
		}

		if (Ayudante.ocupado()) {
			mostrar("El backup de antes aún está terminando. Espera un momento…");
			volverEn(2000);
			return;
		}

		Local local = Guardado.local();
		Nube nube = new Nube(cuenta);
		Estado estado;
		Manifiesto enDrive;

		try {
			estado = nube.estado();
			enDrive = nube.manifiesto();
		} catch (IOException e) {
			LOG.warn("No se puede leer Drive", e);
			sinDrive(cuenta, local, e instanceof ErrorDrive ? e.getMessage() : "No hay conexión con Google Drive.");
			return;
		}

		boolean nuestro = cuenta.equipo.equals(estado.equipo);

		if (estado.fase == Fase.LIBRE || nuestro) {
			libre(cuenta, nube, local, enDrive);
		} else if (estado.apagado()) {
			apagado(cuenta, nube, estado, enDrive);
		} else if (estado.fase == Fase.SUBIENDO) {
			mostrar(estado.jugador + " está guardando el mundo en Drive.\nEn cuanto termine podrás jugar.");
			volverEn(4000);
		} else if (estado.direccion == null && estado.directa == null) {
			mostrar(estado.jugador + " está abriendo el mundo…");
			volverEn(3000);
		} else if (receptor != null && estado.sesion.equals(receptor.sesion)) {
			mostrar("Se ha cortado la conexión con " + estado.jugador + ".\nSi se le ha apagado el PC, en un par de minutos podrás seguir tú.",
					new Boton("Volver a entrar", () -> hacer(() -> unirse(cuenta, local, estado))));
			volverEn(4000);
		} else if (entrar) {
			unirse(cuenta, local, estado);
		} else {
			mostrar(estado.jugador + " está jugando ahora.", new Boton("Unirse a " + estado.jugador, () -> hacer(() -> unirse(cuenta, local, estado))));
			volverEn(8000);
		}
	}

	private void libre(Cuenta cuenta, Nube nube, Local local, Manifiesto enDrive) throws IOException {
		if (entrar) {
			if (receptor != null) {
				// Si éramos varios esperando, que no lo intentemos todos a la vez.
				dormir(ThreadLocalRandom.current().nextLong(3000));
				receptor = null;
			}

			jugar(cuenta, nube, null);
			return;
		}

		boolean pendiente = local.pendiente || local.asumir;
		List<Boton> opciones = new ArrayList<>();
		opciones.add(new Boton("Jugar", () -> hacer(() -> jugar(cuenta, nube, null))));

		if (pendiente) {
			opciones.add(new Boton("Subir mis cambios a Drive", () -> hacer(() -> {
				Partida.subirPendiente(cuenta, nube, Guardado.local());

				if (Proceso.activo()) {
					volverEn(1);
				} else {
					mostrar("Otro PC siguió jugando desde una copia anterior, así que tus cambios no se pueden subir encima.\n"
							+ "Al pulsar Jugar se guardarán aparte, como otro mundo.", reintentar());
				}
			})));
		}

		opciones.add(new Boton("Copiar código de invitación", () -> {
			try {
				minecraft.keyboardHandler.setClipboard(Invitacion.codigo(cuenta));
				mostrar("Código copiado. Pásaselo a tu amigo por privado.\nEs como una contraseña: quien lo tenga puede entrar al mundo y a su Drive.", reintentar());
			} catch (IOException e) {
				mostrar("No se ha podido crear el código.", reintentar());
			}
		}));

		if (!pendiente && enDrive.version > 1) {
			opciones.add(new Boton("Volver a una copia anterior…", () -> hacer(() -> elegirCopia(cuenta, nube))));
		}

		opciones.add(new Boton(cuenta.puerto > 0 ? "Entrada directa a este PC: sí, puerto " + cuenta.puerto : "Entrada directa a este PC: no",
				() -> entradaDirecta(cuenta)));

		if (!pendiente) {
			opciones.add(new Boton("Dejar de usar este mundo compartido", () -> confirmar("¿Dejar de usarlo en este PC?",
					"El mundo se queda en Un jugador y en Drive, pero este PC deja de estar conectado.", () -> {
						Guardado.olvidar();
						Almacen.limpiar();
						volverEn(1);
					})));
		}

		String error = Proceso.error == null ? "" : "\n\nEl último backup falló: " + Proceso.error;
		mostrar("\"" + enDrive.nombre + "\" está libre.\n" + (pendiente ? "Tienes cambios en este PC que aún no están en Drive."
				: enDrive.version == 0 ? "Aún no se ha subido a Drive." : "Última copia: " + fecha(enDrive.fecha) + ", de " + enDrive.autor + ".") + error,
				opciones.toArray(Boton[]::new));
		volverEn(10_000);
	}

	/** El host desapareció sin ceder la partida ni subirla. */
	private void apagado(Cuenta cuenta, Nube nube, Estado estado, Manifiesto enDrive) throws IOException {
		Manifiesto replica = Almacen.leer(Almacen.REPLICA);
		boolean sirve = replica != null && estado.sesion.equals(replica.sesion) && replica.version == enDrive.version;
		long fecha = sirve ? replica.fecha : enDrive.fecha;
		mostrar("El PC de " + estado.jugador + " se apagó sin guardar en Drive.\n\nPuedes esperar a que vuelva a abrir Minecraft, que lo subirá solo, "
				+ "o seguir tú desde la última copia. Si sigues tú, lo que hiciera después se quedará aparte en su PC.",
				new Boton("Seguir con la copia del " + fecha(fecha), () -> hacer(() -> jugar(cuenta, nube, sirve ? replica : null))),
				new Boton("Volver a mirar", () -> hacer(this::revisar)));
		volverEn(15_000);
	}

	private void sinDrive(Cuenta cuenta, Local local, String motivo) {
		entrar = false;

		if (local.asumir || Files.isDirectory(cuenta.rutaMundo()) && (local.pendiente || local.version >= 0)) {
			mostrar(motivo + "\n\nPuedes jugar tú solo con la copia de este PC y se subirá cuando vuelva a funcionar. "
					+ "Pero si tu amigo juega mientras tanto, lo tuyo se quedará como un mundo aparte.", reintentar(),
					new Boton("Jugar sin conexión", () -> hacer(() -> {
						Local ahora = Guardado.local();

						if (ahora.asumir) {
							Partida.preparar(cuenta, null, null, (hecho, total) -> progreso("Preparando el mundo…", hecho, total));
						} else {
							ahora.pendiente = true;
							ahora.guardar();
						}

						Minecraft.getInstance().execute(() -> Partida.abrir(cuenta, null));
					})),
					new Boton("Volver a conectar con Google", () -> hacer(() -> conectar(cuenta))),
					pegarCodigo(cuenta, "Pegar un código nuevo"));
		} else {
			mostrar(motivo, reintentar(), new Boton("Volver a conectar con Google", () -> hacer(() -> conectar(cuenta))),
					pegarCodigo(cuenta, "Pegar un código nuevo"));
		}
	}

	// ---- Entrar ----

	private void unirse(Cuenta cuenta, Local local, Estado estado) throws IOException {
		mostrar("Entrando en el mundo de " + estado.jugador + "…");
		String direccion = Partida.entrada(estado);

		if (direccion == null) {
			mostrar(estado.jugador + " está abriendo el mundo…");
			entrar = true;
			volverEn(3000);
			return;
		}

		if (local.pendiente || local.asumir) {
			mostrar("Guardando aparte tus cambios sin subir…");
			String copia = Partida.apartarCambios(cuenta, local);
			mostrar("Tenías cambios que no se llegaron a subir, y " + estado.jugador + " ya está jugando desde otra copia.\nLos tienes en Un jugador, en \""
					+ copia + "\".", new Boton("Unirse a " + estado.jugador, () -> Partida.unirse(direccion)));
			return;
		}

		Minecraft.getInstance().execute(() -> Partida.unirse(direccion));
	}

	private void jugar(Cuenta cuenta, Nube nube, Manifiesto copia) throws IOException {
		entrar = true;
		receptor = null;
		mostrar("Abriendo el mundo…");
		String nuestra = Partida.reservar(nube);

		if (nuestra == null) {
			volverEn(1); // Se ha adelantado otro: ahora toca unirse a él.
			return;
		}

		preparar(cuenta, nube, nuestra, copia);
	}

	private void preparar(Cuenta cuenta, Nube nube, String nuestra, Manifiesto copia) throws IOException {
		String apartado;

		try {
			mostrar("Preparando el mundo…");
			apartado = Partida.preparar(cuenta, nube, copia, (hecho, total) -> progreso("Preparando el mundo…", hecho, total));
		} catch (IOException | RuntimeException e) {
			Proceso.orden("fin"); // Suelta la reserva. Si nos habían pasado la partida, la sube.
			throw e;
		}

		Runnable abrir = () -> Partida.abrir(cuenta, nuestra);

		if (apartado == null) {
			Minecraft.getInstance().execute(abrir);
		} else {
			mostrar("En este PC había cambios que ya no se podían subir, porque otro siguió jugando desde otra copia.\nLos tienes en Un jugador, en \""
					+ apartado + "\".", new Boton("Jugar", abrir));
		}
	}

	private void entradaDirecta(Cuenta cuenta) {
		if (cuenta.puerto > 0) {
			hacer(() -> {
				cuenta.puerto = 0;
				cuenta.guardar();
				volverEn(1);
			});
			return;
		}

		confirmar("¿Tienes abierto el puerto " + PUERTO + " en tu router?",
				"Cuando abras tú el mundo, tu amigo entrará directo a tu PC, con menos ping. En el router tiene que haber una regla TCP con el puerto " + PUERTO
				+ " hacia este PC. Si no se puede entrar así, se usa e4mc como hasta ahora. Quien no tenga vuestro código no podrá quedarse.", () -> {
					cuenta.puerto = PUERTO;
					cuenta.guardar();
					volverEn(1);
				});
	}

	private void elegirCopia(Cuenta cuenta, Nube nube) throws IOException {
		mostrar("Buscando las copias…");
		List<Boton> opciones = new ArrayList<>();

		for (Manifiesto copia : nube.copias()) {
			opciones.add(new Boton(fecha(copia.fecha) + ", de " + copia.autor, () -> confirmar("¿Volver a la copia del " + fecha(copia.fecha) + "?",
					"El mundo quedará como estaba entonces, para todos. La versión de ahora se queda entre las copias, por si te arrepientes.",
					() -> recuperar(cuenta, nube, copia))));
		}

		opciones.add(new Boton("Dejarlo como está", () -> hacer(this::revisar)));
		mostrar(opciones.size() == 1 ? "Todavía no hay copias anteriores." : "¿A qué copia quieres volver?", opciones.toArray(Boton[]::new));
	}

	/** La copia anterior se publica como una versión nueva, igual que si nos la hubiera pasado otro host. */
	private void recuperar(Cuenta cuenta, Nube nube, Manifiesto previa) throws IOException {
		mostrar("Volviendo a la copia anterior…");
		nube.bajar(previa, 6, (hecho, total) -> progreso("Bajando la copia…", hecho, total));

		if (Partida.reservar(nube) == null) {
			volverEn(1);
			return;
		}

		Local local = Guardado.local();
		Partida.apartarCambios(cuenta, local);
		previa.version = nube.manifiesto().version;
		Almacen.guardar(Almacen.REPLICA, previa);
		local.asumir = true;
		local.guardar();
		Proceso.orden("fin");
		volverEn(500);
	}

	// ---- Primera vez ----

	private void configurar(Cuenta cuenta) {
		Boton codigo = pegarCodigo(cuenta, "Pegar un código de invitación");

		if (cuenta.clienteId == null) {
			mostrar("Juega con un amigo en tu mundo de siempre, aunque uno de los dos se vaya.\n\n"
					+ "¿Te han invitado? Copia el código que te han pasado y pulsa el botón.\n\n"
					+ "¿El mundo es tuyo? Arrastra a esta ventana el archivo de Google (client_secret….json) o elígelo.",
					codigo, new Boton("Elegir el archivo de Google…", () -> hacer(this::elegirArchivo)));
		} else if (!cuenta.conectada()) {
			mostrar("Archivo de Google guardado.\n\nAhora se abrirá el navegador. Entra con la cuenta de Google del mundo y acepta. Solo hay que hacerlo una vez.",
					new Boton("Conectar con Google", () -> hacer(() -> conectar(cuenta))),
					new Boton("Elegir otro archivo de Google…", () -> hacer(this::elegirArchivo)), codigo);
		} else {
			try {
				elegirMundo(cuenta, 0);
			} catch (LevelStorageException e) {
				mostrar("No se pueden leer tus mundos.", reintentar());
			}
		}
	}

	private Boton pegarCodigo(Cuenta cuenta, String nombre) {
		return new Boton(nombre, () -> {
			String copiado = minecraft.keyboardHandler.getClipboard();
			hacer(() -> pegar(cuenta, copiado));
		});
	}

	private void elegirArchivo() throws IOException {
		mostrar("Elige el archivo en la ventana que se ha abierto.");
		String ruta;

		//#if <26.3
		try (MemoryStack pila = MemoryStack.stackPush()) {
			PointerBuffer filtro = pila.pointers(pila.UTF8("*.json"));
			ruta = TinyFileDialogs.tinyfd_openFileDialog("Archivo de Google", System.getProperty("user.home") + "/Downloads/", filtro, "Archivo de Google (.json)", false);
		}
		//#else
		//$ // Desde la 26.3 la ventana de elegir solo se puede abrir en el hilo principal, y contesta cuando se cierra.
		//$ var respuesta = new java.util.concurrent.CompletableFuture<String>();
		//$ var contestar = org.lwjgl.sdl.SDL_DialogFileCallback.create((datos, lista, filtro) -> {
		//$ 	long primera = lista == 0 ? 0 : org.lwjgl.system.MemoryUtil.memGetAddress(lista);
		//$ 	respuesta.complete(primera == 0 ? null : org.lwjgl.system.MemoryUtil.memUTF8(primera));
		//$ });
		//$ minecraft.execute(() -> org.lwjgl.sdl.SDLDialog.SDL_ShowOpenFileDialog(contestar, 0, 0, null, System.getProperty("user.home") + "/Downloads/", false));
		//$ ruta = respuesta.join();
		//$ contestar.free();
		//#end

		if (ruta != null) {
			leerArchivo(Path.of(ruta));
		}

		volverEn(1);
	}

	@Override
	public void onFilesDrop(List<Path> archivos) {
		if (!ocupada && !archivos.isEmpty()) {
			hacer(() -> {
				leerArchivo(archivos.get(0));
				volverEn(1);
			});
		}
	}

	private static void leerArchivo(Path archivo) throws IOException {
		Cuenta cuenta = Guardado.cuenta();

		if (cuenta.conectada()) {
			return;
		}

		if (Files.size(archivo) > 1 << 16) {
			throw new ErrorDrive("Ese no es el archivo de Google. Se llama client_secret_….json.");
		}

		Invitacion.leerGoogle(Files.readString(archivo), cuenta);
		cuenta.guardar();
	}

	private void conectar(Cuenta cuenta) throws IOException {
		mostrar("Acepta en el navegador. Esta pantalla sigue sola.\n\nSi Google avisa de que \"no ha verificado la aplicación\", es porque la has creado tú: "
				+ "pulsa \"Configuración avanzada\" y continúa.");
		InicioSesion.conectar(cuenta, direccion -> Util.getPlatform().openUri(direccion));
		cuenta.guardar();
		volverEn(1);
	}

	private void elegirMundo(Cuenta cuenta, int pagina) throws LevelStorageException {
		LevelStorageSource.LevelCandidates todos = Minecraft.getInstance().getLevelSource().findLevelCandidates();
		List<String> nombres = todos.levels().stream().map(LevelStorageSource.LevelDirectory::directoryName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
		List<Boton> opciones = new ArrayList<>();

		for (String nombre : nombres.subList(pagina * MUNDOS, Math.min((pagina + 1) * MUNDOS, nombres.size()))) {
			opciones.add(new Boton(nombre, () -> confirmar("¿Compartir \"" + nombre + "\"?",
					"Se sube entero a Google Drive. La primera vez puede tardar bastante; después solo sube lo que cambie.", () -> compartir(cuenta, nombre))));
		}

		if (nombres.size() > MUNDOS) {
			int siguiente = (pagina + 1) * MUNDOS < nombres.size() ? pagina + 1 : 0;
			opciones.add(new Boton("Más mundos…", () -> {
				try {
					elegirMundo(cuenta, siguiente);
				} catch (LevelStorageException e) {
					mostrar("No se pueden leer tus mundos.", reintentar());
				}
			}));
		}

		mostrar(nombres.isEmpty() ? "Conectado con Google.\nCrea primero un mundo en Un jugador y vuelve aquí." : "Conectado con Google.\n¿Qué mundo quieres compartir?",
				opciones.toArray(Boton[]::new));
	}

	private void compartir(Cuenta cuenta, String nombre) throws IOException {
		mostrar("Creando la carpeta en Drive…");
		Nube nube = new Nube(cuenta);
		cuenta.mundo = Minecraft.getInstance().getLevelSource().getLevelPath(nombre).toAbsolutePath().toString();
		cuenta.jugador = Minecraft.getInstance().getUser().getName();
		nube.crear(nombre);
		Local local = new Local();
		local.pendiente = true;
		local.guardar();
		cuenta.guardar();
		Partida.subirPendiente(cuenta, nube, local);
		volverEn(500);
	}

	private void pegar(Cuenta cuenta, String codigo) throws IOException {
		mostrar("Comprobando el código…");
		boolean renovar = cuenta.lista();
		String nombre = Invitacion.leer(codigo, cuenta);

		if (renovar) {
			new Nube(cuenta).manifiesto();
			cuenta.guardar();
			volverEn(1);
			return;
		}

		cuenta.mundo = Partida.carpetaNueva(Minecraft.getInstance(), nombre).toString();
		cuenta.jugador = Minecraft.getInstance().getUser().getName();
		new Nube(cuenta).manifiesto();
		Local local = new Local();
		local.version = -1;
		local.guardar();
		cuenta.guardar();
		volverEn(1);
	}

	// ---- Pequeñas ayudas ----

	private void confirmar(String titulo, String explicacion, Tarea accion) {
		minecraft.setScreen(new ConfirmScreen(si -> {
			minecraft.setScreen(this);

			if (si) {
				hacer(accion);
			}
		}, Component.literal(titulo), Component.literal(explicacion)));
	}

	private static String fecha(long cuando) {
		return new SimpleDateFormat("dd/MM HH:mm").format(new Date(cuando));
	}

	private static void dormir(long milisegundos) throws IOException {
		try {
			Thread.sleep(milisegundos);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		}
	}
}
