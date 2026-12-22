package relevo.mixin.cliente;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import relevo.host.Emisor;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	// Mientras se cede la partida los jugadores ya están guardados: mover un objeto a un cofre en ese rato lo duplicaría.
	@Inject(method = "shouldHandleMessage", at = @At("HEAD"), cancellable = true)
	private void relevo$congelar(Packet<?> packet, CallbackInfoReturnable<Boolean> cir) {
		if (Emisor.actual != null && !player.server.isRunning()
				&& !(packet instanceof ServerboundCustomPayloadPacket || packet instanceof ServerboundKeepAlivePacket)) {
			cir.setReturnValue(false);
		}
	}
}
