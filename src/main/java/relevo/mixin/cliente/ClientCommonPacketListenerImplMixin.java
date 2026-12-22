package relevo.mixin.cliente;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import relevo.cliente.Partida;

@Mixin(ClientCommonPacketListenerImpl.class)
abstract class ClientCommonPacketListenerImplMixin {
	@Inject(method = "createDisconnectScreen", at = @At("HEAD"), cancellable = true)
	private void relevo$seguir(DisconnectionDetails motivo, CallbackInfoReturnable<Screen> cir) {
		Screen nuestra = Partida.alDesconectar();

		if (nuestra != null) {
			cir.setReturnValue(nuestra);
		}
	}
}
