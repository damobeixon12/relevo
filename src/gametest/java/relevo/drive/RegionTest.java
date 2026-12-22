package relevo.drive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.TreeMap;
import java.util.zip.DeflaterOutputStream;

public final class RegionTest {
	/** Para probar con archivos de verdad: base, versión nueva y dónde dejar el resultado. */
	public static void main(String[] args) throws IOException {
		Path base = Path.of(args[0]);
		byte[] parche = Region.parche(Files.readAllBytes(base), new byte[0], Files.readAllBytes(Path.of(args[1])));
		Files.write(Path.of(args[2]), Region.unir(Files.readAllBytes(base), parche));
		System.out.println(parche.length);
	}

	public static void probar() throws IOException {
		byte[] nada = new byte[0];
		TreeMap<Integer, byte[]> chunks = new TreeMap<>();

		for (int i = 0; i < 40; i++) {
			chunks.put(i * 25, chunk(i, 100, 50));
		}

		byte[] base = region(chunks);

		for (int i = 0; i < 40; i++) {
			chunks.put(i * 25, chunk(i, 900, 60));
		}

		igual(Region.parche(base, nada, region(chunks)).length, 0, "solo han corrido los relojes");

		byte[] cambiado = chunk(777, 900, 60), nuevo = chunk(778, 900, 60), habitado = chunk(3, 900, 80_000);
		chunks.put(25, cambiado);
		chunks.put(75, habitado);
		chunks.put(1023, nuevo);
		chunks.remove(50);
		byte[] parche = Region.parche(base, nada, region(chunks));
		igual(parche.length, 4 * 10 + cambiado.length + nuevo.length + habitado.length, "el parche solo lleva los cuatro cambios");

		// Lo que no ha cambiado se queda con su reloj de antes.
		for (int i = 0; i < 40; i++) {
			if (i == 0 || i > 3) {
				chunks.put(i * 25, chunk(i, 100, 50));
			}
		}

		byte[] esperado = region(chunks);
		igual(Arrays.equals(Region.unir(base, parche), esperado), true, "base y parche dan el mundo");

		// Otro día: solo corren los relojes, también los de lo ya cambiado, y el parche sale idéntico.
		chunks.put(25, chunk(777, 5000, 70));
		chunks.put(1023, chunk(778, 5000, 70));
		igual(Arrays.equals(Region.parche(base, parche, region(chunks)), parche), true, "sin cambios el parche no cambia");

		for (byte[] mala : new byte[][] {nada, Arrays.copyOf(base, 8192), basura()}) {
			try {
				Region.parche(base, nada, mala);
			} catch (IOException e) {
				continue; // Es lo que tiene que pasar: se guardará entera.
			}

			throw new AssertionError("una región dañada se ha dado por buena");
		}
	}

	private static byte[] basura() {
		byte[] datos = new byte[300_000];
		new Random(5).nextBytes(datos);
		return datos;
	}

	private static byte[] chunk(int contenido, long guardado, long habitado) throws IOException {
		byte[] datos = new byte[6000];
		new Random(contenido).nextBytes(datos);
		ByteArrayOutputStream chunk = new ByteArrayOutputStream();
		chunk.write(2);

		try (DeflaterOutputStream zlib = new DeflaterOutputStream(chunk)) {
			zlib.write(ByteBuffer.allocate(6100).put((byte) 4).putShort((short) 10).put("LastUpdate".getBytes()).putLong(guardado)
					.put(datos).put((byte) 4).putShort((short) 13).put("InhabitedTime".getBytes()).putLong(habitado).array());
		}

		return chunk.toByteArray();
	}

	private static byte[] region(TreeMap<Integer, byte[]> chunks) {
		ByteBuffer datos = ByteBuffer.allocate(8192 + chunks.values().stream().mapToInt(c -> (c.length + 4 + 4095) / 4096 * 4096).sum());
		int lugar = 2;

		for (var chunk : chunks.entrySet()) {
			int sectores = (chunk.getValue().length + 4 + 4095) / 4096;
			datos.putInt(chunk.getKey() * 4, lugar << 8 | sectores);
			datos.position(lugar * 4096).putInt(chunk.getValue().length).put(chunk.getValue());
			lugar += sectores;
		}

		return datos.array();
	}

	/** Chunks de un mundo de mentira, con relojes a la hora indicada y, si se pide, uno cambiado de verdad. */
	public static byte[] ejemplo(long hora, boolean cambiado) throws IOException {
		TreeMap<Integer, byte[]> chunks = new TreeMap<>();

		for (int i = 0; i < 20; i++) {
			chunks.put(i, chunk(cambiado && i == 2 ? 99 : i, hora, hora));
		}

		return region(chunks);
	}

	private static void igual(Object real, Object esperado, String que) {
		if (!esperado.equals(real)) {
			throw new AssertionError(que + ": esperaba " + esperado + " y hay " + real);
		}
	}
}
