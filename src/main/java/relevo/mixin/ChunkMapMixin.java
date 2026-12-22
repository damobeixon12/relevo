package relevo.mixin;

import java.util.Queue;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Al cerrar, Minecraft descarga chunks sin límite de tiempo, y uno que aún se está generando vuelve a ponerse él solo en la cola. Como para
 * terminar necesita este mismo hilo, el cierre no acababa nunca. Con esto cada vuelta mira la cola una sola vez y deja trabajar entre medias.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	@Unique
	private int relevo$quedan;

	@Inject(method = "processUnloads", at = @At("HEAD"))
	private void relevo$empezar(CallbackInfo ci) {
		this.relevo$quedan = -1;
	}

	@WrapOperation(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
	private Object relevo$unaVuelta(Queue<Runnable> cola, Operation<Object> sacar) {
		if (this.relevo$quedan < 0) {
			this.relevo$quedan = cola.size();
		}

		return this.relevo$quedan-- > 0 ? sacar.call(cola) : null;
	}
}
