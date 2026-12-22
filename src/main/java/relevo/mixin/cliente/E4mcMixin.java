package relevo.mixin.cliente;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import relevo.cliente.Partida;

/** e4mc solo enseña la dirección en el chat, con "clic para copiar". Se coge al crear ese mensaje. */
@Pseudo
@Mixin(targets = "link.e4mc.Mirror", remap = false)
abstract class E4mcMixin {
	@Inject(method = "copyToClipboard", at = @At("HEAD"), remap = false)
	private static void relevo$direccion(String direccion, CallbackInfoReturnable<?> cir) {
		Partida.direccion(direccion);
	}
}
