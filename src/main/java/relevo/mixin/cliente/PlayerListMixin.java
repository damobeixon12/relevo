package relevo.mixin.cliente;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import relevo.cliente.Partida;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
	@Shadow
	@Final
	private MinecraftServer server;

	// level.dat guarda el inventario del último host, sea quien sea. El de cada uno está siempre en playerdata.
	@ModifyExpressionValue(method = "load", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/WorldData;getLoadedPlayerTag()Lnet/minecraft/nbt/CompoundTag;"))
	private CompoundTag relevo$suInventario(CompoundTag delUltimoHost) {
		return Partida.compartido(server) ? null : delUltimoHost;
	}
}
