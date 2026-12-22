package relevo.host;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Lo que se dicen el host y los invitados por la propia conexión de la partida. */
public record Mensaje(Tipo tipo, String texto, long numero, byte[] datos) implements CustomPacketPayload {
	public static final Type<Mensaje> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("relevo", "mensaje"));
	private static final byte[] NADA = {};
	private static final StreamCodec<RegistryFriendlyByteBuf, Mensaje> CODEC = StreamCodec.of((buf, mensaje) -> {
		buf.writeEnum(mensaje.tipo);
		buf.writeUtf(mensaje.texto);
		buf.writeVarLong(mensaje.numero);
		buf.writeByteArray(mensaje.datos);
	}, buf -> new Mensaje(buf.readEnum(Tipo.class), buf.readUtf(), buf.readVarLong(), buf.readByteArray(1 << 16)));

	public enum Tipo {
		/** Invitado → host: tengo el mod y este mundo (texto = prueba de acceso). */
		HOLA,
		/** Host → invitado: te mandaré copias (texto = sesión). */
		APTO,
		/** Invitado → host: ya tengo lo de Drive, mándame lo que falte. */
		LISTO,
		/** Host → invitado: hay una foto nueva del mundo (texto = sha del manifiesto, numero = tamaño). */
		OFERTA,
		/** Invitado → host: me faltan estos archivos (texto = sha del manifiesto, datos = los suyos seguidos). */
		PEDIR,
		/** Host → invitado: siguiente trozo (texto = sha, numero = tamaño del archivo). */
		TROZO,
		/** Invitado → host: he recibido numero bytes. */
		RECIBIDO,
		/** Invitado → host: tengo entera la foto (texto = sha del manifiesto). */
		COMPLETO,
		/** Host → invitados: me voy, espera. */
		RELEVO,
		/** Host → invitado: sigues tú. */
		TOMA,
		/** Invitado → host: ya soy el host, puedes irte. */
		TOMADO
	}

	public static Mensaje de(Tipo tipo, String texto) {
		return new Mensaje(tipo, texto, 0, NADA);
	}

	public static void registrar() {
		PayloadTypeRegistry.playS2C().register(TYPE, CODEC);
		PayloadTypeRegistry.playC2S().register(TYPE, CODEC);
	}

	@Override
	public Type<Mensaje> type() {
		return TYPE;
	}
}
