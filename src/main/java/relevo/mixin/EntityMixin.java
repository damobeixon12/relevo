package relevo.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Portal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import relevo.Mundos;
import relevo.Perfiles;

@Mixin(Entity.class)
abstract class EntityMixin {
	@Shadow
	public abstract Level level();

	/** Los portales de los mundos aparte no llevan a ningún sitio: ni jugadores ni objetos pueden salir por ellos. */
	@Inject(method = "setAsInsidePortal", at = @At("HEAD"), cancellable = true)
	private void relevo$sinPortales(Portal portal, BlockPos pos, CallbackInfo ci) {
		if (Mundos.aparte(this.level().dimension())) {
			ci.cancel();
		}
	}

	//#if <1.21.6
	@Inject(method = "load", at = @At("HEAD"))
	private void relevo$mundoQuitado(CompoundTag datos, CallbackInfo ci) {
		if ((Object) this instanceof ServerPlayer player) {
			Perfiles.alCargar(player.server, datos);
		}
	}
	//#elif <1.21.9
	//$ @Inject(method = "load", at = @At("HEAD"))
	//$ private void relevo$mundoQuitado(net.minecraft.world.level.storage.ValueInput datos, CallbackInfo ci) {
	//$ 	if ((Object) this instanceof ServerPlayer player && datos instanceof TagValueInputAccessor deDisco) {
	//$ 		Perfiles.alCargar(player.server, deDisco.relevo$datos());
	//$ 	}
	//$ }
	//#end
}
