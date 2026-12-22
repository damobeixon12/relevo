package relevo.test.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.WorldLoader;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** El server de pruebas ignora las dimensiones de los mods. Los de verdad las cargan así. */
@Mixin(GameTestServer.class)
abstract class GameTestServerMixin {
	//#if <26
	private static final String METODO = "method_40377";
	//#else
	//$ private static final String METODO = "lambda$create$1";
	//#end

	@ModifyArg(method = METODO, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/WorldDimensions;bake(Lnet/minecraft/core/Registry;)Lnet/minecraft/world/level/levelgen/WorldDimensions$Complete;"))
	private static Registry<LevelStem> conDimensiones(Registry<LevelStem> vacio, @Local(argsOnly = true) WorldLoader.DataLoadContext context) {
		return context.datapackDimensions().registryOrThrow(Registries.LEVEL_STEM);
	}
}
