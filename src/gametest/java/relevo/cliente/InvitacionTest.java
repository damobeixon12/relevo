package relevo.cliente;

import relevo.drive.Drive.ErrorDrive;
import relevo.drive.Guardado.Cuenta;

/** Los textos que llegan de fuera. Lo lanza DriveTest. */
public final class InvitacionTest {
	public static void probar() throws Exception {
		Cuenta cuenta = new Cuenta();
		Invitacion.leerGoogle("{\"installed\":{\"client_id\":\"cliente\",\"client_secret\":\"secreto\"}}", cuenta);
		cuenta.refresco = "refresco";
		cuenta.carpeta = "c";
		cuenta.manifiesto = "m";
		cuenta.estado = "e";
		cuenta.jugador = "Jugador";
		cuenta.mundo = "C:/juego/saves/Mi ñundo (1)";
		String codigo = Invitacion.codigo(cuenta);
		Cuenta amigo = new Cuenta();
		comprobar(Invitacion.leer(" " + codigo + "\r\n", amigo).equals("Mi ñundo (1)"), "nombre del mundo");
		comprobar(amigo.refresco.equals("refresco") && amigo.estado.equals("e") && !amigo.equipo.equals(cuenta.equipo), "acceso del código");

		// Con el mundo ya puesto, el código solo sirve para renovar el acceso a ese mismo mundo.
		amigo.mundo = "C:/otro/saves/mundo";
		cuenta.refresco = "nuevo";
		Invitacion.leer(Invitacion.codigo(cuenta), amigo);
		comprobar(amigo.refresco.equals("nuevo") && amigo.mundo.equals("C:/otro/saves/mundo"), "renovar el acceso");
		cuenta.carpeta = "otra";
		String deOtro = Invitacion.codigo(cuenta);
		falla(() -> Invitacion.leer(deOtro, amigo), "código de otro mundo");

		// Un código trucado no puede sacar el mundo de la carpeta saves.
		cuenta.mundo = "C:/saves/..";
		comprobar(!Invitacion.leer(Invitacion.codigo(cuenta), new Cuenta()).contains("."), "nombre con puntos");

		for (String malo : new String[] {"", "hola", "RELEVO1-", "RELEVO1-%%%", codigo.substring(0, codigo.length() - 30)}) {
			falla(() -> Invitacion.leer(malo, new Cuenta()), "código " + malo);
		}

		for (String malo : new String[] {"", "[]", "{}", "no", "{\"installed\":{}}", "{\"web\":{\"client_id\":\"x\"}}"}) {
			falla(() -> Invitacion.leerGoogle(malo, new Cuenta()), "archivo " + malo);
		}
	}

	private interface Accion {
		void hacer() throws Exception;
	}

	private static void falla(Accion accion, String que) throws Exception {
		try {
			accion.hacer();
		} catch (ErrorDrive e) {
			return;
		}

		throw new AssertionError("se ha aceptado: " + que);
	}

	private static void comprobar(boolean bien, String que) {
		if (!bien) {
			throw new AssertionError(que);
		}
	}
}
