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
	//#if <1.21.9
	private static final String METODO = "load";
	//#else
	//$ private static final String METODO = "loadPlayerData";
	//#end

	@Shadow
	@Final
	private MinecraftServer server;

	// level.dat guarda el inventario del último host, sea quien sea. El de cada uno está siempre en playerdata.
	//#if <26
	@ModifyExpressionValue(method = METODO, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/WorldData;getLoadedPlayerTag()Lnet/minecraft/nbt/CompoundTag;"))
	private CompoundTag relevo$suInventario(CompoundTag delUltimoHost) {
		return Partida.compartido(server) ? null : delUltimoHost;
	}
	//#else
	//$ // Desde la 26, level.dat dice de quién era la partida y se cargaría el inventario de ese jugador.
	//$ @ModifyExpressionValue(method = METODO, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/WorldData;getSinglePlayerUUID()Ljava/util/UUID;"))
	//$ private java.util.UUID relevo$suInventario(java.util.UUID delUltimoHost) {
	//$ 	return Partida.compartido(server) ? null : delUltimoHost;
	//$ }
	//#end
}
