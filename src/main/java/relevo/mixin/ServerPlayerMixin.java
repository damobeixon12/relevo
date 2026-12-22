package relevo.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import relevo.Mundos;
import relevo.Perfiles;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	/** Todo viaje entre dimensiones pasa por aquí (/sv, /tp, perlas, otros mods), así que ninguno puede saltarse el cambio de perfil. */
	@Inject(method = "changeDimension", at = @At("HEAD"))
	private void relevo$cambiarPerfil(DimensionTransition transition, CallbackInfoReturnable<Entity> cir) {
		ServerPlayer player = (ServerPlayer) (Object) this;

		if (!player.isRemoved() && !Perfiles.mundo(player.level()).equals(Perfiles.mundo(transition.newLevel()))) {
			Perfiles.cambiar(player, transition.newLevel());
		}
	}

	/** Reaparecer no pasa por changeDimension: quien muere en un mundo reaparece en ese mismo mundo. */
	@Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("HEAD"), cancellable = true)
	private void relevo$reaparecer(boolean alive, DimensionTransition.PostDimensionTransition post, CallbackInfoReturnable<DimensionTransition> cir) {
		ServerPlayer player = (ServerPlayer) (Object) this;

		if (Mundos.aparte(player.level().dimension())) {
			ServerLevel level = player.serverLevel();
			cir.setReturnValue(new DimensionTransition(level, Mundos.spawn(level), Vec3.ZERO, 0, 0, post));
		} else if (Mundos.aparte(player.getRespawnDimension())) {
			player.setRespawnPosition(Level.OVERWORLD, (BlockPos) null, 0, false, false);
		}
	}

	@Inject(method = {"awardStat", "resetStat"}, at = @At("HEAD"), cancellable = true)
	private void relevo$sinEstadisticas(CallbackInfo ci) {
		if (Mundos.aparte(((ServerPlayer) (Object) this).level().dimension())) {
			ci.cancel();
		}
	}
}
