package relevo.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import relevo.Relevo;

/** Sin esto, Minecraft avisaría de "mundo experimental" cada vez que se abre la partida. Otras dimensiones siguen avisando. */
@Mixin(WorldDimensions.class)
abstract class WorldDimensionsMixin {
	@Inject(method = "isVanillaLike", at = @At("HEAD"), cancellable = true)
	private static void relevo$estable(ResourceKey<LevelStem> key, LevelStem stem, CallbackInfoReturnable<Boolean> cir) {
		if (key.location().equals(Relevo.CREATIVO_ID)) {
			cir.setReturnValue(true);
		}
	}

	//#if <26
	@ModifyExpressionValue(method = "bake", at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
	private int relevo$noContarCreativo(int size, @Local(argsOnly = true) Registry<LevelStem> registry) {
		boolean incluida = registry.containsKey(Relevo.CREATIVO_ID)
				|| ((WorldDimensions) (Object) this).dimensions().keySet().stream().anyMatch(key -> key.location().equals(Relevo.CREATIVO_ID));
		return incluida ? size - 1 : size;
	}
	//#end
}
