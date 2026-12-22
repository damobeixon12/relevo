package relevo.mixin;

//#if >=1.21.9
//$ import java.util.Optional;
//$
//$ import com.llamalad7.mixinextras.injector.ModifyReturnValue;
//$ import net.minecraft.nbt.CompoundTag;
//$ import net.minecraft.server.MinecraftServer;
//$ import net.minecraft.server.players.PlayerList;
//$ import org.spongepowered.asm.mixin.Final;
//$ import org.spongepowered.asm.mixin.Mixin;
//$ import org.spongepowered.asm.mixin.Shadow;
//$ import org.spongepowered.asm.mixin.injection.At;
//$
//$ import relevo.Perfiles;
//$
//$ /** Minecraft mira en qué mundo estaba el jugador antes de crearlo, así que hay que llegar antes. */
//$ @Mixin(PlayerList.class)
//$ abstract class CargarJugadorMixin {
//$ 	@Shadow
//$ 	@Final
//$ 	private MinecraftServer server;
//$
//$ 	@ModifyReturnValue(method = "loadPlayerData", at = @At("RETURN"))
//$ 	private Optional<CompoundTag> relevo$mundoQuitado(Optional<CompoundTag> datos) {
//$ 		datos.ifPresent(tag -> Perfiles.alCargar(this.server, tag));
//$ 		return datos;
//$ 	}
//$ }
//#end
