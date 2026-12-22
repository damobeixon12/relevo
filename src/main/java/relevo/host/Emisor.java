package relevo.host;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import relevo.drive.Almacen;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.Nube;
import relevo.host.Mensaje.Tipo;

/**
 * Lado del host: mientras se juega manda a los invitados una foto del mundo cada pocos minutos, y al irse les pasa los últimos cambios
 * y le cede la partida a uno. Todo ocurre en el hilo del server, salvo copiar los archivos.
 */
public final class Emisor {
	private static final Logger LOG = LoggerFactory.getLogger("relevo");
	private static final long CADA = Long.getLong("relevo.cada", 300) * 1000;
	private static final int TROZO = 16 * 1024;
	// shortcut: 640 KB/s fijos para no subir el ping con una conexión normal; medir la subida real si a alguien le sobra o le falta.
	private static final long POR_TICK = 2 * TROZO;
	private static final long VENTANA = 128 * 1024, VENTANA_RELEVO = 4 << 20;
	private static final long SIN_AVANCE = 60_000;

	/** Con el puerto abierto a internet puede llegar cualquiera: lo que se espera a que demuestre que está invitado. */
	private static final long SIN_PRUEBA = 10_000;

	/** {@code listo}: tiene una copia entera en su PC y puede seguir con la partida. */
	public record Amigo(String nombre, boolean listo) {
	}

	/** La partida compartida que está hosteando este PC, si la hay. */
	public static volatile Emisor actual;

	private final MinecraftServer server;
	private final Cuenta cuenta;
	private final Local local;
	private final String sesion;
	private final BooleanSupplier callar;
	private final Map<ServerGamePacketListenerImpl, Invitado> invitados = new LinkedHashMap<>();
	private final Map<ServerGamePacketListenerImpl, Long> sinPrueba = new LinkedHashMap<>();
	public volatile List<Amigo> amigos = List.of();
	/** A quién se le pasa la partida al cerrar. Nulo = al primero que esté listo. */
	public volatile String elegido;
	private CompletableFuture<Void> foto;
	private long siguienteFoto;
	private volatile String oferta;
	private volatile long tamOferta;
	private long avance, aviso;
	private volatile String mensaje;

	private static final class Invitado {
		final ServerGamePacketListenerImpl conexion;
		final Deque<String> cola = new ArrayDeque<>();
		boolean listo, tomado;
		String completo;
		long sinConfirmar;
		String sha;
		InputStream archivo;
		long tam, queda;

		Invitado(ServerGamePacketListenerImpl conexion) {
			this.conexion = conexion;
		}

		boolean sirve() {
			return listo && conexion.isAcceptingMessages();
		}

		String nombre() {
			return conexion.player.getGameProfile().getName();
		}

		void enviar(Mensaje mensaje) {
			ServerPlayNetworking.send(conexion.player, mensaje);
		}

		void soltarArchivo() {
			if (archivo != null) {
				try {
					archivo.close();
				} catch (IOException e) {
					// Solo se estaba leyendo.
				}

				archivo = null;
			}
		}
	}

	/** {@code callar} deja de marcar el mundo como nuestro en Drive; devuelve falso si no se ha podido. */
	public Emisor(MinecraftServer server, Cuenta cuenta, Local local, String sesion, BooleanSupplier callar) {
		this.server = server;
		this.cuenta = cuenta;
		this.local = local;
		this.sesion = sesion;
		this.callar = callar;
	}

	/** Qué está pasando mientras se cierra el mundo, para enseñarlo en pantalla. */
	public static String mensaje() {
		Emisor emisor = actual;
		return emisor == null ? null : emisor.mensaje;
	}

	/** Ha entrado alguien. Solo se le exige la prueba si este PC tiene un puerto abierto: por e4mc hace falta saber la dirección. */
	public void entra(ServerPlayer player) {
		if (cuenta.puerto > 0 && !esElHost(player)) {
			sinPrueba.put(player.connection, Util.getMillis() + SIN_PRUEBA);
		}
	}

	private boolean esElHost(ServerPlayer player) {
		return server.isSingleplayerOwner(player.getGameProfile());
	}

	/** Aún no se sabe si está invitado: no puede tocar nada. */
	public boolean esDesconocido(ServerGamePacketListenerImpl conexion) {
		return sinPrueba.containsKey(conexion);
	}

	public void recibir(ServerPlayer player, Mensaje recibido) {
		if (recibido.tipo() == Tipo.HOLA) {
			if (recibido.texto().equals(Nube.prueba(cuenta))) {
				Invitado nuevo = new Invitado(player.connection);
				invitados.put(player.connection, nuevo);
				sinPrueba.remove(player.connection);
				nuevo.enviar(Mensaje.de(Tipo.APTO, sesion));
			}

			return;
		}

		Invitado invitado = invitados.get(player.connection);

		if (invitado == null) {
			return; // No tiene acceso a este mundo: no se le manda nada.
		}

		avance = Util.getMillis();

		switch (recibido.tipo()) {
		case LISTO -> {
			invitado.listo = true;

			if (oferta == null) {
				siguienteFoto = 0;
			} else {
				ofrecer(invitado);
			}
		}
		case PEDIR -> {
			if (!recibido.texto().equals(oferta)) {
				return; // Lo pedía de una foto anterior. Ya tiene la nueva en camino.
			}

			for (int i = 0; i + 32 <= recibido.datos().length; i += 32) {
				invitado.cola.add(HexFormat.of().formatHex(recibido.datos(), i, i + 32));
			}
		}
		case RECIBIDO -> invitado.sinConfirmar -= recibido.numero();
		case COMPLETO -> invitado.completo = recibido.texto();
		case TOMADO -> invitado.tomado = true;
		default -> { }
		}
	}

	public void tick() {
		invitados.values().removeIf(invitado -> {
			if (invitado.conexion.isAcceptingMessages()) {
				return false;
			}

			invitado.soltarArchivo();
			return true;
		});
		amigos = invitados.values().stream().map(invitado -> new Amigo(invitado.nombre(), invitado.sirve() && invitado.completo != null)).toList();

		// Copia: echar a alguien puede avisar aquí mismo de que se ha ido.
		List.copyOf(sinPrueba.entrySet()).forEach(entrada -> {
			if (!entrada.getKey().isAcceptingMessages()) {
				sinPrueba.remove(entrada.getKey());
			} else if (Util.getMillis() > entrada.getValue()) {
				sinPrueba.remove(entrada.getKey());
				entrada.getKey().disconnect(Component.literal("Este mundo es privado. Pide a tu amigo un código de invitación del mod Relevo."));
			}
		});

		if (foto != null && foto.isDone()) {
			try {
				foto.join();
				invitados.values().stream().filter(Invitado::sirve).forEach(this::ofrecer);
			} catch (CompletionException e) {
				LOG.error("No se ha podido copiar el mundo para los invitados", e);
			}

			foto = null;
			siguienteFoto = Util.getMillis() + CADA;
		}

		if (foto == null && Util.getMillis() >= siguienteFoto && invitados.values().stream().anyMatch(Invitado::sirve)) {
			empezarFoto();
		}

		for (Invitado invitado : invitados.values()) {
			mandar(invitado, POR_TICK, VENTANA);
		}
	}

	/** Se guarda todo y se deja de escribir en el disco mientras otro hilo copia lo que ha cambiado. La partida sigue. */
	private void empezarFoto() {
		server.saveEverything(true, true, true);
		List<ServerLevel> parados = new ArrayList<>();

		for (ServerLevel level : server.getAllLevels()) {
			if (!level.noSave) {
				level.noSave = true;
				parados.add(level);
			}
		}

		foto = capturarAparte().whenComplete((nada, error) -> server.execute(() -> parados.forEach(level -> level.noSave = false)));
	}

	private CompletableFuture<Void> capturarAparte() {
		return CompletableFuture.runAsync(() -> {
			try {
				capturar();
			} catch (IOException e) {
				throw new CompletionException(e);
			}
		}, Util.ioPool());
	}

	private void capturar() throws IOException {
		Manifiesto manifiesto = Almacen.capturar(cuenta.rutaMundo(), local);
		manifiesto.nombre = cuenta.rutaMundo().getFileName().toString();
		manifiesto.autor = cuenta.jugador;
		manifiesto.equipo = cuenta.equipo;
		manifiesto.sesion = sesion;
		local.guardar();
		Almacen.guardar(Almacen.REPLICA, manifiesto);
		Almacen.limpiar();

		// El manifiesto viaja como un archivo más, porque puede no caber en un mensaje.
		byte[] datos = Guardado.GSON.toJson(manifiesto).getBytes(StandardCharsets.UTF_8);
		Path temporal = Almacen.temporal();
		Files.write(temporal, datos);
		String sha = HexFormat.of().formatHex(Almacen.sha256().digest(datos));
		Almacen.meter(temporal, sha);
		tamOferta = datos.length;
		oferta = sha;
	}

	private void ofrecer(Invitado invitado) {
		invitado.cola.clear();
		invitado.soltarArchivo();
		invitado.enviar(new Mensaje(Tipo.OFERTA, oferta, tamOferta, new byte[0]));
	}

	private void mandar(Invitado invitado, long presupuesto, long ventana) {
		while (presupuesto > 0 && invitado.sinConfirmar < ventana) {
			try {
				if (invitado.archivo == null) {
					invitado.sha = invitado.cola.poll();

					if (invitado.sha == null) {
						return;
					}

					Path objeto = Almacen.objeto(invitado.sha);
					invitado.archivo = Files.newInputStream(objeto);
					invitado.tam = invitado.queda = Files.size(objeto);
				}

				byte[] datos = invitado.archivo.readNBytes((int) Math.min(TROZO, invitado.queda));
				invitado.enviar(new Mensaje(Tipo.TROZO, invitado.sha, invitado.tam, datos));
				invitado.sinConfirmar += datos.length;
				invitado.queda -= datos.length;
				presupuesto -= datos.length;

				if (invitado.queda <= 0) {
					invitado.soltarArchivo();
				} else if (datos.length == 0) {
					throw new IOException("Archivo cortado: " + invitado.sha);
				}
			} catch (IOException e) {
				if (!(e instanceof NoSuchFileException)) {
					LOG.error("No se ha podido leer un archivo de la copia", e);
				}

				// Sin ese archivo no puede completar esta foto. Le llegará la siguiente.
				invitado.soltarArchivo();
				invitado.cola.clear();
				return;
			}
		}
	}

	/**
	 * Se llama al cerrar el mundo, cuando ya no hay más ticks pero el server aún atiende la red. Devuelve si otro PC sigue con la partida;
	 * si no, hay que subirla a Drive, y los invitados esperan a que termine.
	 */
	public boolean ceder() {
		try {
			if (invitados.values().stream().noneMatch(Invitado::sirve)) {
				return false;
			}

			mensaje = "Pasando el mundo a tu amigo…";
			// El cierre puede empezar a mitad de un tick, con los envíos retenidos. Nadie más los va a reanudar.
			invitados.keySet().forEach(ServerGamePacketListenerImpl::resumeFlushing);

			if (foto != null) {
				CompletableFuture<Void> enCurso = foto;
				server.managedBlock(() -> {
					avisar();
					return enCurso.isDone();
				});
			}

			for (ServerLevel level : server.getAllLevels()) {
				level.noSave = false;
			}

			avisar();
			server.saveEverything(true, true, true);
			CompletableFuture<Void> ultima = capturarAparte();
			server.managedBlock(() -> {
				avisar();
				return ultima.isDone();
			});
			ultima.join();
			List<Invitado> candidatos = new ArrayList<>(invitados.values().stream().filter(Invitado::sirve)
					.filter(invitado -> elegido == null || elegido.equals(invitado.nombre())).toList());
			candidatos.forEach(this::ofrecer);

			while (true) {
				esperar(candidatos, () -> candidatos.stream().anyMatch(i -> oferta.equals(i.completo)));
				Invitado siguiente = candidatos.stream().filter(i -> i.sirve() && oferta.equals(i.completo)).findFirst().orElse(null);

				if (siguiente == null || !callar.getAsBoolean()) {
					return false;
				}

				siguiente.enviar(Mensaje.de(Tipo.TOMA, oferta));
				esperar(List.of(siguiente), () -> siguiente.tomado);

				if (siguiente.tomado) {
					LOG.info("{} sigue con la partida", siguiente.nombre());
					return true;
				}

				candidatos.remove(siguiente);
			}
		} catch (RuntimeException e) {
			LOG.error("No se ha podido ceder la partida", e);
			return false;
		} finally {
			invitados.values().forEach(Invitado::soltarArchivo);
			mensaje = null;
		}
	}

	/** Sigue atendiendo la red hasta que se cumpla, se vayan todos o pase un minuto sin ningún avance. */
	private void esperar(List<Invitado> de, BooleanSupplier hecho) {
		avance = Util.getMillis();
		server.managedBlock(() -> {
			avisar();
			de.forEach(invitado -> mandar(invitado, Long.MAX_VALUE, VENTANA_RELEVO));
			return hecho.getAsBoolean() || de.stream().noneMatch(Invitado::sirve) || Util.getMillis() - avance > SIN_AVANCE;
		});
	}

	/** Se repite cada pocos segundos: si no llega nada en 30, Minecraft da la conexión por perdida. */
	private void avisar() {
		//#if >=1.21.9
		//$ // Lo que manda la red espera a un tick, y al cerrar ya no hay: sin esto no llegarían las respuestas del amigo.
		//$ server.packetProcessor().processQueuedPackets();
		//#end
		if (Util.getMillis() - aviso > 5000) {
			aviso = Util.getMillis();
			invitados.values().stream().filter(invitado -> invitado.conexion.isAcceptingMessages())
					.forEach(invitado -> invitado.enviar(Mensaje.de(Tipo.RELEVO, cuenta.jugador)));
		}
	}
}
