package relevo.drive;

import java.awt.GraphicsEnvironment;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import relevo.drive.Almacen.Manifiesto;
import relevo.drive.Guardado.Cuenta;
import relevo.drive.Guardado.Local;
import relevo.drive.Nube.Fase;

/**
 * Programa aparte que acompaña a la partida: avisa en Drive de que el mundo está abierto y hace la subida final.
 * El juego le habla por la entrada estándar. Si se corta, es que Minecraft ya no existe (cierre, Alt+F4 o crasheo):
 * enseña su ventana y sube el mundo él solo.
 */
public final class Ayudante {
	private static final BlockingQueue<String> ORDENES = new LinkedBlockingQueue<>();
	private static volatile Fase fase = Fase.JUGANDO;
	/** Por dónde se entra: la de e4mc, y la directa si este PC tiene un puerto abierto. */
	private static volatile String direccion, directa;
	private static volatile int puerto;
	private static long miradaIp;
	private static volatile boolean callado;
	private static volatile Ventana ventana;
	private static volatile String mensaje = "Preparando la copia…";
	private static volatile long hecho, total;

	private static final String CERROJO = "ayudante.lock";

	private Ayudante() {
	}

	/** ¿Hay un ayudante en marcha en este PC? Puede ser el de un Minecraft que ya se cerró y aún está subiendo. */
	public static boolean ocupado() throws IOException {
		Files.createDirectories(Guardado.DIR);

		try (FileChannel cerrojo = FileChannel.open(Guardado.DIR.resolve(CERROJO), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				FileLock turno = cerrojo.tryLock()) {
			return turno == null;
		}
	}

	public static void main(String[] args) throws Exception {
		String sesion = args[0];
		Files.createDirectories(Guardado.DIR);
		FileLock turno = FileChannel.open(Guardado.DIR.resolve(CERROJO), StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock();

		if (turno == null) {
			System.out.println("error El backup anterior aún no ha terminado.");
			System.exit(1);
		}

		Cuenta cuenta = Guardado.cuenta();
		Nube nube = new Nube(cuenta);
		hilo(Ayudante::leerOrdenes, "ordenes").start();

		ScheduledExecutorService latido = Executors.newSingleThreadScheduledExecutor(tarea -> hilo(tarea, "latido"));
		Runnable latir = () -> {
			try {
				if (!callado) {
					mirarIp();
					nube.avisar(fase, sesion, direccion, directa);
				}
			} catch (IOException e) {
				e.printStackTrace(); // Se vuelve a intentar en el siguiente latido.
			}
		};
		latido.scheduleAtFixedRate(latir, Nube.LATIDO, Nube.LATIDO, TimeUnit.SECONDS);

		while (true) {
			String orden = ORDENES.take();

			if (orden.startsWith("direccion ")) {
				direccion = orden.substring("direccion ".length());
				latido.execute(latir);
			} else if (orden.startsWith("puerto ")) {
				puerto = Integer.parseInt(orden.substring("puerto ".length()));
				latido.execute(latir);
			} else if (orden.equals("callar")) {
				// Otro PC va a apuntarse como host. Al volver de aquí no queda ningún aviso nuestro en camino que lo pise.
				latido.submit(() -> callado = true).get();
				System.out.println("callado");
			} else if (orden.equals("relevado")) {
				System.exit(relevado(cuenta) ? 0 : 1);
			} else if (orden.equals("fin")) {
				callado = false;
				fase = Fase.SUBIENDO;
				direccion = directa = null;
				puerto = 0;
				latido.execute(latir);
				boolean bien = subirTodo(cuenta, nube, sesion);

				// Primero se para el latido: si no, podría volver a marcar el mundo como ocupado.
				latido.shutdown();
				latido.awaitTermination(2, TimeUnit.MINUTES);

				if (bien) {
					soltar(nube, sesion);
				}

				System.out.println((bien ? "fin " : "error ") + mensaje);
				despedir(bien);
				System.exit(bien ? 0 : 1);
			}
		}
	}

	/** Nuestra dirección en internet puede cambiar a mitad de partida, por ejemplo si se reinicia el router. */
	private static void mirarIp() {
		if (puerto == 0 || directa != null && System.currentTimeMillis() - miradaIp < 600_000) {
			return;
		}

		try {
			directa = Drive.ipPublica() + ":" + puerto;
			miradaIp = System.currentTimeMillis();
		} catch (IOException e) {
			e.printStackTrace(); // Se entra por e4mc. En el siguiente latido se vuelve a probar.
		}
	}

	private static Thread hilo(Runnable tarea, String nombre) {
		Thread hilo = new Thread(tarea, nombre);
		hilo.setDaemon(true);
		return hilo;
	}

	private static void leerOrdenes() {
		try (BufferedReader entrada = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
			for (String linea; (linea = entrada.readLine()) != null;) {
				if (linea.equals("dejar")) {
					System.exit(1); // Se puede cortar en cualquier momento: la versión nueva solo cuenta cuando está entera.
				}

				ORDENES.add(linea);
			}
		} catch (IOException e) {
			// Igual que el final de la entrada.
		}

		ProcessHandle.current().parent().ifPresent(juego -> {
			try {
				juego.onExit().get(30, TimeUnit.SECONDS);
			} catch (Exception e) {
				// Si no termina de cerrarse se sigue: ya no puede dar órdenes.
			}
		});

		if (!GraphicsEnvironment.isHeadless()) { // Las pruebas corren sin ventanas.
			SwingUtilities.invokeLater(() -> {
				ventana = new Ventana();
				ventana.actualizar();
			});
		}

		ORDENES.add("fin");
	}

	/** Otro PC ya es el host. Se apunta cómo queda el mundo aquí para no confundirlo luego con cambios sin subir. */
	private static boolean relevado(Cuenta cuenta) {
		try {
			Local local = Guardado.local();
			Almacen.capturar(cuenta.rutaMundo(), local);
			local.pendiente = false;
			local.guardar();
			return true;
		} catch (IOException e) {
			e.printStackTrace(); // Sigue marcado como pendiente: al volver a jugar se guardará aparte, sin perder nada.
			return false;
		}
	}

	private static boolean subirTodo(Cuenta cuenta, Nube nube, String sesion) throws InterruptedException {
		Local local;
		Manifiesto foto;

		for (int intento = 1;; intento++) {
			try {
				local = Guardado.local();

				if (local.asumir) {
					foto = Almacen.leer(Almacen.REPLICA);
					local.version = foto.version;
				} else if (local.pendiente) {
					decir("Preparando la copia…");
					foto = Almacen.capturar(cuenta.rutaMundo(), local);
					local.guardar();
				} else {
					return true; // No se llegó a abrir el mundo.
				}

				break;
			} catch (IOException | RuntimeException e) {
				e.printStackTrace();

				if (intento == 5) {
					decir("No se puede leer el mundo: " + e.getMessage());
					return false;
				}

				Thread.sleep(2000); // Puede que Minecraft o un antivirus aún tenga algún archivo abierto.
			}
		}

		while (true) {
			try {
				decir("Haciendo backup en Google Drive…");
				nube.publicar(foto, local, sesion, (a, b) -> {
					hecho = a;
					total = b;
					pintar();
				});
				decir("Backup terminado.");
				return true;
			} catch (Nube.Conflicto e) {
				decir("Otro PC siguió con el mundo. Tu copia no se pierde: se guardará aparte al volver a jugar.");
				return false;
			} catch (Drive.ErrorDrive | RuntimeException e) {
				e.printStackTrace();
				decir(e instanceof Drive.ErrorDrive ? e.getMessage() : "Error inesperado: " + e);
				return false;
			} catch (IOException e) {
				e.printStackTrace();
				decir("Sin conexión con Google. Se vuelve a intentar…");
				Thread.sleep(15_000);
			}
		}
	}

	private static void soltar(Nube nube, String sesion) {
		for (int intento = 1; intento <= 3; intento++) {
			try {
				nube.avisar(Fase.LIBRE, sesion, null, null);
				return;
			} catch (IOException e) {
				e.printStackTrace(); // Si no se consigue, caduca solo en un par de minutos. La copia ya está entera.
			}
		}
	}

	private static void decir(String texto) {
		mensaje = texto;
		pintar();
	}

	private static void pintar() {
		System.out.println("progreso " + hecho + " " + total + " " + mensaje);
		SwingUtilities.invokeLater(() -> {
			if (ventana != null) {
				ventana.actualizar();
			}
		});
	}

	private static void despedir(boolean bien) throws Exception {
		if (ventana == null) {
			return;
		}

		if (bien) {
			Thread.sleep(2500);
		} else {
			SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(ventana,
					mensaje + "\n\nTus cambios siguen en este PC. Abre Minecraft para volver a intentarlo.", "Relevo", JOptionPane.WARNING_MESSAGE));
		}
	}

	private static final class Ventana extends JFrame {
		private final JLabel texto = new JLabel(" ");
		private final JProgressBar barra = new JProgressBar(0, 1000);

		Ventana() {
			super("Relevo - Guardando tu mundo");
			JPanel panel = new JPanel();
			panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
			panel.setBorder(BorderFactory.createEmptyBorder(18, 22, 18, 22));
			texto.setFont(texto.getFont().deriveFont(15f));
			barra.setStringPainted(true);
			barra.setBorder(BorderFactory.createEmptyBorder(12, 0, 12, 0));

			for (JComponent pieza : new JComponent[] {texto, barra, new JLabel("No apagues el PC. Esta ventana se cierra sola.")}) {
				pieza.setAlignmentX(LEFT_ALIGNMENT);
				panel.add(pieza);
			}

			add(panel);
			setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
			addWindowListener(new WindowAdapter() {
				@Override
				public void windowClosing(WindowEvent evento) {
					if (JOptionPane.showConfirmDialog(Ventana.this,
							"El backup no ha terminado. Si cierras, se subirá la próxima vez que abras Minecraft.\n¿Cerrar?",
							"Relevo", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
						System.exit(1);
					}
				}
			});
			setSize(580, 170);
			setLocationRelativeTo(null);
			setAlwaysOnTop(true);
			setAutoRequestFocus(false); // Que no corte a quien ya esté en otro juego.
			setVisible(true);
		}

		void actualizar() {
			texto.setText(mensaje);
			barra.setIndeterminate(total == 0);
			barra.setValue(total == 0 ? 0 : (int) (hecho * 1000 / total));
			barra.setString(total == 0 ? "" : String.format("%.1f de %.1f MB", hecho / 1048576.0, total / 1048576.0));
		}
	}
}
