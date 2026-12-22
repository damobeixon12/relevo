package relevo.test.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkMap.class)
public interface ChunkMapInvoker {
	@Invoker("getUpdatingChunkIfPresent")
	ChunkHolder relevo$chunk(long pos);

	@Invoker("scheduleUnload")
	void relevo$descargar(long pos, ChunkHolder chunk);
}
