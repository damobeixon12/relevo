package relevo.drive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.InflaterInputStream;

/**
 * Archivos .mca: 1024 chunks cada uno. Al jugar cambian pocos, pero Minecraft reescribe todos los cercanos solo para poner al día sus relojes.
 * Aquí se saca un parche con los que han cambiado de verdad, para no volver a guardar ni subir el archivo entero.
 */
final class Region {
	private static final int CHUNKS = 1024, SECTOR = 4096, ZLIB = 2;
	private static final byte[] GUARDADO = reloj("LastUpdate"), HABITADO = reloj("InhabitedTime");
	/** El tiempo habitado sube la dificultad de la zona: se deja atrasar como mucho una hora. */
	private static final long ATRASO = 72_000;

	private final byte[][] chunks = new byte[CHUNKS][];
	private final int[] fechas = new int[CHUNKS];

	private Region() {
	}

	/** Etiqueta NBT de tipo long con ese nombre. Detrás van sus 8 bytes. */
	private static byte[] reloj(String nombre) {
		return ByteBuffer.allocate(3 + nombre.length()).put((byte) 4).putShort((short) nombre.length()).put(nombre.getBytes(StandardCharsets.US_ASCII)).array();
	}

	/** Falla si algo no cuadra. Un archivo raro o dañado se guarda entero, tal cual está. */
	private static Region leer(byte[] datos) throws IOException {
		Region region = new Region();
		ByteBuffer mapa = ByteBuffer.wrap(datos);

		if (datos.length < 2 * SECTOR) {
			throw new IOException("Región sin cabecera");
		}

		for (int i = 0; i < CHUNKS; i++) {
			int lugar = mapa.getInt(i * 4);
			int inicio = (lugar >>> 8) * SECTOR;
			region.fechas[i] = mapa.getInt(SECTOR + i * 4);

			if (lugar == 0) {
				continue;
			}

			int tam = inicio < 2 * SECTOR || inicio > datos.length - 5 ? 0 : mapa.getInt(inicio);

			if (tam < 1 || tam > datos.length - inicio - 4 || tam + 4 > (lugar & 255) * SECTOR) {
				throw new IOException("Chunk dañado");
			}

			region.chunks[i] = Arrays.copyOfRange(datos, inicio + 4, inicio + 4 + tam);
		}

		return region;
	}

	private byte[] escribir() {
		int sectores = 2;

		for (byte[] chunk : chunks) {
			sectores += chunk == null ? 0 : sectores(chunk);
		}

		ByteBuffer datos = ByteBuffer.allocate(sectores * SECTOR);
		int lugar = 2;

		for (int i = 0; i < CHUNKS; i++) {
			if (chunks[i] != null) {
				datos.putInt(i * 4, lugar << 8 | sectores(chunks[i]));
				datos.putInt(SECTOR + i * 4, fechas[i]);
				datos.position(lugar * SECTOR).putInt(chunks[i].length).put(chunks[i]);
				lugar += sectores(chunks[i]);
			}
		}

		return datos.array();
	}

	private static int sectores(byte[] chunk) {
		return (chunk.length + 4 + SECTOR - 1) / SECTOR;
	}

	/** Parche: de cada chunk cambiado, su número, su fecha, su tamaño (0 si se ha borrado) y su contenido. */
	private void aplicar(byte[] parche) throws IOException {
		ByteBuffer datos = ByteBuffer.wrap(parche);

		while (datos.hasRemaining()) {
			int i = datos.remaining() < 10 ? -1 : datos.getShort();
			int fecha = i < 0 ? 0 : datos.getInt();
			int tam = i < 0 ? -1 : datos.getInt();

			if (i < 0 || i >= CHUNKS || tam < 0 || tam > Math.min(datos.remaining(), 255 * SECTOR - 4)) {
				throw new IOException("Parche dañado");
			}

			fechas[i] = fecha;
			chunks[i] = tam == 0 ? null : new byte[tam];

			if (tam > 0) {
				datos.get(chunks[i]);
			}
		}
	}

	static byte[] unir(byte[] base, byte[] parche) throws IOException {
		Region region = leer(base);
		region.aplicar(parche);
		return region.escribir();
	}

	/** Parche que lleva de {@code base} a {@code ahora}. Los chunks a los que solo les corre el reloj se quedan como en la copia anterior. */
	static byte[] parche(byte[] base, byte[] parcheAnterior, byte[] ahora) throws IOException {
		Region original = leer(base), antes = leer(base), nueva = leer(ahora);
		antes.aplicar(parcheAnterior);
		ByteArrayOutputStream parche = new ByteArrayOutputStream();

		for (int i = 0; i < CHUNKS; i++) {
			Region de = igual(antes.chunks[i], nueva.chunks[i]) ? antes : nueva;
			byte[] chunk = de.chunks[i];

			if (!Arrays.equals(chunk, original.chunks[i])) {
				int tam = chunk == null ? 0 : chunk.length;
				parche.writeBytes(ByteBuffer.allocate(10 + tam).putShort((short) i).putInt(de.fechas[i]).putInt(tam).put(chunk == null ? new byte[0] : chunk).array());
			}
		}

		return parche.toByteArray();
	}

	private static boolean igual(byte[] antes, byte[] ahora) throws IOException {
		if (Arrays.equals(antes, ahora)) {
			return true;
		}

		if (antes == null || ahora == null || antes[0] != ZLIB || ahora[0] != ZLIB) {
			return false;
		}

		byte[] a = descomprimir(antes), b = descomprimir(ahora);
		int guardado = buscar(a, GUARDADO), habitado = buscar(a, HABITADO);

		if (a.length != b.length || guardado < 0 || habitado < 0 || guardado != buscar(b, GUARDADO) || habitado != buscar(b, HABITADO)
				|| Math.abs(ByteBuffer.wrap(b).getLong(habitado) - ByteBuffer.wrap(a).getLong(habitado)) > ATRASO) {
			return false;
		}

		System.arraycopy(a, guardado, b, guardado, 8);
		System.arraycopy(a, habitado, b, habitado, 8);
		return Arrays.equals(a, b);
	}

	private static byte[] descomprimir(byte[] chunk) throws IOException {
		return new InflaterInputStream(new ByteArrayInputStream(chunk, 1, chunk.length - 1)).readAllBytes();
	}

	/** Dónde empieza el valor, o -1. */
	private static int buscar(byte[] datos, byte[] etiqueta) {
		for (int i = 0; i <= datos.length - etiqueta.length - 8; i++) {
			if (datos[i] == 4 && Arrays.equals(datos, i, i + etiqueta.length, etiqueta, 0, etiqueta.length)) {
				return i + etiqueta.length;
			}
		}

		return -1;
	}
}
