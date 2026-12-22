package relevo.mixin.cliente;

import net.minecraft.server.MinecraftServer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import relevo.cliente.Partida;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	// SERVER_STOPPING llega tarde para ceder la partida: con stopped = true el server ya rechaza los mensajes de los invitados.
	@Inject(method = "runServer", at = @At(value = "FIELD", target = "Lnet/minecraft/server/MinecraftServer;stopped:Z", opcode = Opcodes.PUTFIELD))
	private void relevo$ceder(CallbackInfo ci) {
		Partida.antesDeCerrar((MinecraftServer) (Object) this);
	}
}
