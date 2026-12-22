package relevo.cliente;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado;
import relevo.drive.Guardado.Cuenta;

/** Los textos que se pegan o se arrastran: el código de invitación y el archivo de Google. */
final class Invitacion {
	private static final String MARCA = "RELEVO1-";
	private static final int MAXIMO = 1 << 14;

	private Invitacion() {
	}

	/** Lleva el acceso a la cuenta de Google del mundo, por eso no hay que enseñarlo. */
	static String codigo(Cuenta cuenta) throws IOException {
		Cuenta copia = new Cuenta();
		copia.clienteId = cuenta.clienteId;
		copia.clienteSecreto = cuenta.clienteSecreto;
		copia.refresco = cuenta.refresco;
		copia.carpeta = cuenta.carpeta;
		copia.manifiesto = cuenta.manifiesto;
		copia.estado = cuenta.estado;
		copia.mundo = cuenta.rutaMundo().getFileName().toString();
		copia.jugador = null;
		copia.equipo = null;
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		try (DeflaterOutputStream salida = new DeflaterOutputStream(bytes)) {
			salida.write(Guardado.GSON.toJson(copia).getBytes(StandardCharsets.UTF_8));
		}

		return MARCA + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
	}

	/** Pone en la cuenta el acceso del código y devuelve el nombre de carpeta que propone para el mundo. */
	static String leer(String codigo, Cuenta cuenta) throws ErrorDrive {
		String limpio = codigo.replaceAll("\\s", "");

		if (!limpio.startsWith(MARCA)) {
			throw new ErrorDrive("Eso no es un código de invitación. Cópialo entero, desde RELEVO1.");
		}

		try (InflaterInputStream entrada = new InflaterInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(limpio.substring(MARCA.length()))))) {
			Cuenta copia = Guardado.GSON.fromJson(new String(entrada.readNBytes(MAXIMO), StandardCharsets.UTF_8), Cuenta.class);

			if (copia != null && copia.lista()) {
				if (cuenta.lista() && !cuenta.carpeta.equals(copia.carpeta)) {
					throw new ErrorDrive("Ese código es de otro mundo. Primero deja de usar el que tienes.");
				}

				cuenta.clienteId = copia.clienteId;
				cuenta.clienteSecreto = copia.clienteSecreto;
				cuenta.refresco = copia.refresco;
				cuenta.carpeta = copia.carpeta;
				cuenta.manifiesto = copia.manifiesto;
				cuenta.estado = copia.estado;
				// El nombre viene de otro PC: solo puede ser una carpeta normal dentro de saves.
				String nombre = copia.mundo.replaceAll("[^\\p{L}\\p{N} _()-]", "_").strip();
				return nombre.isEmpty() ? "Mundo compartido" : nombre;
			}
		} catch (ErrorDrive e) {
			throw e;
		} catch (IOException | IllegalArgumentException | JsonParseException e) {
			// Se explica abajo.
		}

		throw new ErrorDrive("El código está incompleto. Pide a tu amigo que lo copie otra vez.");
	}

	/** El .json que se descarga de Google Cloud. */
	static void leerGoogle(String texto, Cuenta cuenta) throws ErrorDrive {
		try {
			JsonObject json = JsonParser.parseString(texto).getAsJsonObject();
			JsonElement datos = json.get("installed");

			if (datos != null) {
				cuenta.clienteId = datos.getAsJsonObject().get("client_id").getAsString();
				cuenta.clienteSecreto = datos.getAsJsonObject().get("client_secret").getAsString();
				return;
			}

			if (json.has("web")) {
				throw new ErrorDrive("Ese archivo es de tipo \"Aplicación web\". En Google hay que elegir \"App de escritorio\".");
			}
		} catch (JsonParseException | IllegalStateException | NullPointerException e) {
			// Se explica abajo.
		}

		throw new ErrorDrive("Ese no es el archivo de Google. Se llama client_secret_….json.");
	}
}
