package relevo.mixin.cliente;

import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import relevo.cliente.Partida;

@Mixin(WorldOpenFlows.class)
abstract class WorldOpenFlowsMixin {
	@Inject(method = "openWorld", at = @At("HEAD"), cancellable = true)
	private void relevo$mirarDrive(String nombre, Runnable alCancelar, CallbackInfo ci) {
		if (Partida.interceptar(nombre)) {
			ci.cancel();
		}
	}
}
