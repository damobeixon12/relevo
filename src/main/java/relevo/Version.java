package relevo;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
//#if >=1.21.6
//$ import net.minecraft.util.ProblemReporter;
//$ import net.minecraft.world.level.storage.TagValueInput;
//$ import net.minecraft.world.level.storage.TagValueOutput;
//#end

/** Lo que cada versión de Minecraft hace a su manera y no se arregla cambiando un nombre (eso está en versiones.json). */
public final class Version {
	private Version() {
	}

	public static void llevar(ServerPlayer player, ServerLevel level, double x, double y, double z, float giro, float inclinacion) {
		//#if <1.21.2
		player.teleportTo(level, x, y, z, giro, inclinacion);
		//#else
		//$ player.teleportTo(level, x, y, z, java.util.Set.of(), giro, inclinacion, true);
		//#end
	}

	public static CompoundTag guardar(ServerPlayer player) {
		//#if <1.21.6
		return player.saveWithoutId(new CompoundTag());
		//#else
		//$ TagValueOutput salida = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, player.registryAccess());
		//$ player.saveWithoutId(salida);
		//$ return salida.buildResult();
		//#end
	}

	public static void cargar(ServerPlayer player, CompoundTag datos) {
		//#if <1.21.6
		player.load(datos);
		//#else
		//$ player.load(TagValueInput.create(ProblemReporter.DISCARDING, player.registryAccess(), datos));
		//#end
	}

	/** Si puede usar trucos. */
	public static boolean manda(net.minecraft.commands.CommandSourceStack quien) {
		//#if <1.21.11
		return quien.hasPermission(2);
		//#else
		//$ return quien.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
		//#end
	}

	/** Dónde reaparece. Nulo si no tiene cama. */
	public static ResourceKey<Level> cama(ServerPlayer player) {
		//#if <1.21.5
		return player.getRespawnPosition() == null ? null : player.getRespawnDimension();
		//#elif <1.21.9
		//$ return player.getRespawnConfig() == null ? null : player.getRespawnConfig().dimension();
		//#else
		//$ return player.getRespawnConfig() == null ? null : player.getRespawnConfig().respawnData().dimension();
		//#end
	}

	public static void ponerCama(ServerPlayer player, ResourceKey<Level> level, BlockPos pos) {
		//#if <1.21.5
		player.setRespawnPosition(level, pos, 0, pos != null, false);
		//#elif <1.21.9
		//$ player.setRespawnPosition(pos == null ? null : new ServerPlayer.RespawnConfig(level, pos, 0, true), false);
		//#else
		//$ player.setRespawnPosition(pos == null ? null : new ServerPlayer.RespawnConfig(
		//$ 		net.minecraft.world.level.storage.LevelData.RespawnData.of(level, pos, 0, 0), true), false);
		//#end
	}
}
