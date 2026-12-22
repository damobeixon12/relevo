package relevo.cliente;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonParseException;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import relevo.drive.Almacen;
import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.Nube;
import relevo.host.Mensaje;
import relevo.host.Mensaje.Tipo;

/**
 * Lado del invitado: va guardando en este PC la copia que manda el host, y cuando el host se va se queda con la partida.
 * Todo corre en un único hilo propio, en el orden en que llega.
 */
final class Receptor {
	private static final Logger LOG = LoggerFactory.getLogger("relevo");
	/** Cada mensaje del cliente al server admite como mucho 32 KB. */
	private static final int POR_PETICION = 500;

	/** La partida a la que estamos conectados, si es la del mundo compartido. */
	static volatile Receptor actual;

	final String sesion;
	/** Ya somos el host: al cortarse la conexión hay que abrir el mundo aquí. */
	volatile String sesionNueva;

	private final Cuenta cuenta;
	private final ExecutorService hilo = Executors.newSingleThreadExecutor(tarea -> {
		Thread nuevo = new Thread(tarea, "relevo-receptor");
		nuevo.setDaemon(true);
		return nuevo;
	});
	private String oferta;
	private Manifiesto manifiesto;
	private String sha;
	private Path temporal;
	private DigestOutputStream archivo;
	private long queda;

	Receptor(Cuenta cuenta, String sesion) {
		this.cuenta = cuenta;
		this.sesion = sesion;
		hilo.execute(this::prepararse);
	}

	/** Lo gordo se baja de Drive, para no gastar la subida del host. Por la partida solo llega lo que haya cambiado. */
	private void prepararse() {
		for (int espera = 5;; espera = Math.min(espera * 2, 60)) {
			try {
				Almacen.limpiarTemporales();
				Nube nube = new Nube(cuenta);
				Manifiesto enDrive = nube.manifiesto();
				nube.bajar(enDrive, 2, (hecho, total) -> { });

				Almacen.guardar(Almacen.PUBLICADO, enDrive);
				enviar(Mensaje.de(Tipo.LISTO, ""));
				return;
			} catch (IOException e) {
				LOG.warn("No se puede preparar la copia del mundo: {}", e.getMessage());

				try {
					Thread.sleep(espera * 1000L);
				} catch (InterruptedException interrumpido) {
					return;
				}

				if (actual != this) {
					return;
				}
			}
		}
	}

	void recibir(Mensaje mensaje) {
		if (mensaje.tipo() == Tipo.RELEVO) {
			Minecraft.getInstance().gui.setOverlayMessage(Component.literal(mensaje.texto() + " se va. Pasando el mundo, espera un momento…"), false);
			return;
		}

		if (hilo.isShutdown()) {
			return;
		}

		hilo.execute(() -> {
			try {
				switch (mensaje.tipo()) {
				case OFERTA -> {
					oferta = mensaje.texto();
					manifiesto = null;
					soltar();
					pedir(List.of(oferta));
				}
				case TROZO -> trozo(mensaje);
				case TOMA -> tomar(mensaje.texto());
				default -> { }
				}
			} catch (IOException | RuntimeException e) {
				LOG.error("Error al recibir la copia del mundo", e);
				soltar();
			}
		});
	}

	private void trozo(Mensaje mensaje) throws IOException {
		enviar(new Mensaje(Tipo.RECIBIDO, "", mensaje.datos().length, new byte[0]));

		if (!mensaje.texto().equals(sha)) {
			soltar();
			sha = mensaje.texto();
			Almacen.objeto(sha); // Rechaza lo que no tenga forma de sha.
			temporal = Almacen.temporal();
			archivo = new DigestOutputStream(Files.newOutputStream(temporal), Almacen.sha256());
			queda = mensaje.numero();
		}

		archivo.write(mensaje.datos());
		queda -= mensaje.datos().length;

		if (queda > 0) {
			return;
		}

		archivo.close();
		String real = HexFormat.of().formatHex(archivo.getMessageDigest().digest());
		String recibido = sha;
		Path entero = temporal;
		archivo = null;
		temporal = null;
		sha = null;

		if (!real.equals(recibido)) {
			Files.deleteIfExists(entero);
			throw new IOException("Un archivo ha llegado dañado");
		}

		Almacen.meter(entero, recibido);

		if (recibido.equals(oferta)) {
			leerManifiesto();
		}

		if (manifiesto != null && Almacen.faltan(manifiesto).isEmpty()) {
			Almacen.guardar(Almacen.REPLICA, manifiesto);
			manifiesto = null;
			Almacen.limpiar();
			enviar(Mensaje.de(Tipo.COMPLETO, oferta));
		}
	}

	private void leerManifiesto() throws IOException {
		try {
			manifiesto = Guardado.GSON.fromJson(Files.readString(Almacen.objeto(oferta)), Manifiesto.class);
		} catch (JsonParseException e) {
			throw new IOException("La copia del host no se entiende", e);
		}

		List<String> faltan = new ArrayList<>(Almacen.faltan(manifiesto).keySet());

		for (int i = 0; i < faltan.size(); i += POR_PETICION) {
			pedir(faltan.subList(i, Math.min(i + POR_PETICION, faltan.size())));
		}
	}

	private void pedir(List<String> archivos) {
		byte[] datos = new byte[archivos.size() * 32];

		for (int i = 0; i < archivos.size(); i++) {
			System.arraycopy(HexFormat.of().parseHex(archivos.get(i)), 0, datos, i * 32, 32);
		}

		enviar(new Mensaje(Tipo.PEDIR, oferta, 0, datos));
	}

	/** El host anterior espera nuestra respuesta para irse: primero se deja todo apuntado, aquí y en Drive. */
	private void tomar(String elegida) throws IOException {
		Manifiesto replica = Almacen.leer(Almacen.REPLICA);

		if (!elegida.equals(oferta) || replica == null) {
			return;
		}

		String nueva = UUID.randomUUID().toString();
		Local local = Guardado.local();
		Partida.apartarCambios(cuenta, local);
		local.version = replica.version;
		local.asumir = true;
		local.guardar();

		try {
			new Nube(cuenta).avisar(Nube.Fase.JUGANDO, nueva, null);
			Proceso.iniciar(nueva);
		} catch (IOException e) {
			local.asumir = false;
			local.version = -1;
			local.guardar();
			throw e;
		}

		sesionNueva = nueva;
		enviar(Mensaje.de(Tipo.TOMADO, ""));
	}

	private static void enviar(Mensaje mensaje) {
		Minecraft.getInstance().execute(() -> {
			if (Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(Mensaje.TYPE)) {
				ClientPlayNetworking.send(mensaje);
			}
		});
	}

	private void soltar() {
		try {
			if (archivo != null) {
				archivo.close();
				Files.deleteIfExists(temporal);
			}
		} catch (IOException e) {
			// Es un archivo temporal: se borra en la próxima limpieza.
		}

		archivo = null;
		sha = null;
	}

	/** Termina lo que haya a medias y cierra. */
	void cerrar() {
		if (!hilo.isShutdown()) {
			hilo.execute(this::soltar);
			hilo.shutdown();
		}
	}

	/** Tras el corte: ¿nos hemos quedado con la partida? El relevo puede estar apuntándose aún. */
	boolean esperar() {
		cerrar();

		try {
			hilo.awaitTermination(sesionNueva == null ? 20 : 60, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}

		return sesionNueva != null;
	}
}
