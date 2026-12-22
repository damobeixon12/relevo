package relevo.test;

import com.mojang.serialization.Lifecycle;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.phys.Vec3;

import relevo.Relevo;
import relevo.test.mixin.ChunkMapInvoker;

public class CreativoTest implements FabricGameTest {
	static ServerPlayer survival(GameTestHelper t) {
		ServerPlayer p = t.makeMockServerPlayerInLevel();
		p.setGameMode(GameType.SURVIVAL);
		BlockPos pos = t.absolutePos(new BlockPos(1, 2, 1));
		p.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		p.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		return p;
	}

	static void comando(ServerPlayer p, String comando) {
		p.server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), comando);
	}

	static void igual(GameTestHelper t, Object real, Object esperado, String que) {
		t.assertTrue(esperado.equals(real), que + ": esperaba " + esperado + " y hay " + real);
	}

	private static void enCreativo(GameTestHelper t, ServerPlayer p, boolean si) {
		igual(t, p.level().dimension() == Relevo.CREATIVO, si, "está en el creativo");
	}

	static void terminar(GameTestHelper t, ServerPlayer p) {
		p.server.getPlayerList().remove(p);
		t.succeed();
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void idaYVueltaNoMezclaNada(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(3, new ItemStack(Items.DIAMOND, 7));
		p.getInventory().armor.set(3, new ItemStack(Items.IRON_HELMET));
		p.getEnderChestInventory().setItem(5, new ItemStack(Items.ELYTRA));
		p.giveExperienceLevels(12);
		p.getFoodData().setFoodLevel(9);
		p.setHealth(6);
		p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 2000, 1));
		p.addTag("equipo_rojo");
		double velocidad = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
		double x = p.getX(), y = p.getY(), z = p.getZ();

		comando(p, "creativo");
		enCreativo(t, p, true);
		igual(t, p.gameMode.getGameModeForPlayer(), GameType.CREATIVE, "modo en creativo");
		t.assertTrue(p.getAbilities().mayfly, "debería poder volar");
		t.assertTrue(p.getInventory().isEmpty(), "el inventario pasó al creativo");
		t.assertTrue(p.getEnderChestInventory().isEmpty(), "el ender chest pasó al creativo");
		igual(t, p.experienceLevel, 0, "XP en creativo");
		igual(t, p.getFoodData().getFoodLevel(), 20, "hambre en creativo");
		igual(t, p.getHealth(), 20f, "vida en creativo");
		t.assertTrue(p.getActiveEffects().isEmpty(), "los efectos pasaron al creativo");
		t.assertTrue(p.getTags().isEmpty(), "las etiquetas pasaron al creativo");
		igual(t, (float) p.getAttributeValue(Attributes.MOVEMENT_SPEED), 0.1f, "velocidad en creativo");

		p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_BLOCK, 64));
		p.getEnderChestInventory().setItem(0, new ItemStack(Items.BEACON, 64));
		p.giveExperienceLevels(500);
		p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 99999, 4));
		p.addTag("trampa");
		p.getAttribute(Attributes.SCALE).setBaseValue(4);
		p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
		p.setRespawnPosition(Relevo.CREATIVO, new BlockPos(9, -60, 9), 0, true, false);

		comando(p, "survival");
		enCreativo(t, p, false);
		igual(t, p.gameMode.getGameModeForPlayer(), GameType.SURVIVAL, "modo en survival");
		t.assertFalse(p.getAbilities().mayfly, "puede volar en survival");
		t.assertTrue(p.position().distanceTo(new Vec3(x, y, z)) < 0.01, "no volvió a su sitio");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 7, "diamantes");
		igual(t, p.getInventory().countItem(Items.NETHERITE_BLOCK), 0, "netherite del creativo");
		t.assertTrue(p.getInventory().armor.get(3).is(Items.IRON_HELMET), "perdió el casco");
		t.assertTrue(p.getEnderChestInventory().getItem(5).is(Items.ELYTRA), "perdió el élitro");
		igual(t, p.getEnderChestInventory().countItem(Items.BEACON), 0, "faros del creativo");
		igual(t, p.experienceLevel, 12, "niveles");
		igual(t, p.getFoodData().getFoodLevel(), 9, "hambre");
		igual(t, p.getHealth(), 6f, "vida");
		igual(t, p.getMaxHealth(), 20f, "vida máxima");
		igual(t, p.getAttributeValue(Attributes.SCALE), 1.0, "tamaño");
		igual(t, p.getAttributeValue(Attributes.MOVEMENT_SPEED), velocidad, "velocidad");
		t.assertTrue(p.hasEffect(MobEffects.MOVEMENT_SPEED), "perdió el efecto");
		t.assertFalse(p.hasEffect(MobEffects.DAMAGE_RESISTANCE), "efecto del creativo");
		igual(t, p.getTags(), java.util.Set.of("equipo_rojo"), "etiquetas");
		t.assertTrue(p.getRespawnPosition() == null, "reaparecería en el creativo");

		comando(p, "creativo");
		igual(t, p.getInventory().countItem(Items.NETHERITE_BLOCK), 64, "inventario creativo guardado");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 0, "diamantes en creativo");
		terminar(t, p);
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void ambosPerfilesSobrevivenAGuardarYCargar(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "creativo");
		p.getInventory().setItem(0, new ItemStack(Items.STONE, 5));

		CompoundTag disco = p.saveWithoutId(new CompoundTag());
		ServerPlayer otro = survival(t);
		p.server.getPlayerList().remove(p);
		p = otro;
		p.teleportTo(p.server.getLevel(Relevo.CREATIVO), 0.5, -60, 0.5, 0, 0);
		p.load(disco);

		igual(t, p.getInventory().countItem(Items.STONE), 5, "piedra tras recargar");
		comando(p, "survival");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 7, "diamantes tras recargar");
		igual(t, p.getInventory().countItem(Items.STONE), 0, "piedra en survival");
		p.server.getPlayerList().remove(p);
		t.succeed();
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void teletransportarseTambienCambiaElPerfil(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		p.teleportTo(p.server.getLevel(Relevo.CREATIVO), 50, 0, 50, 0, 0);
		igual(t, p.getInventory().countItem(Items.DIAMOND), 0, "diamantes tras /tp al creativo");
		p.getInventory().setItem(0, new ItemStack(Items.BEACON, 64));
		p.teleportTo(t.getLevel(), 5, 100, 5, 0, 0);
		igual(t, p.getInventory().countItem(Items.BEACON), 0, "faros tras /tp al survival");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 7, "diamantes tras volver");
		igual(t, p.gameMode.getGameModeForPlayer(), GameType.SURVIVAL, "modo tras volver");
		terminar(t, p);
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void morirEnCreativoReapareceEnCreativo(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "creativo");
		p.hasChangedDimension(); // Lo que confirma el cliente: hasta entonces es invulnerable.
		p.kill();
		t.assertFalse(p.isAlive(), "no murió");
		comando(p, "survival");
		enCreativo(t, p, true);

		p = p.server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
		enCreativo(t, p, true);
		igual(t, p.gameMode.getGameModeForPlayer(), GameType.CREATIVE, "modo al reaparecer");
		comando(p, "survival");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 7, "diamantes tras morir en creativo");
		terminar(t, p);
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void sinLogrosNiEstadisticasEnCreativo(GameTestHelper t) {
		ServerPlayer p = survival(t);
		AdvancementHolder logro = p.server.getAdvancements().get(ResourceLocation.withDefaultNamespace("story/mine_diamond"));
		String criterio = logro.value().criteria().keySet().iterator().next();
		comando(p, "creativo");
		p.awardStat(Stats.JUMP, 10);
		t.assertFalse(p.getAdvancements().award(logro, criterio), "logro conseguido en creativo");
		igual(t, p.getStats().getValue(Stats.CUSTOM.get(Stats.JUMP)), 0, "saltos contados en creativo");

		comando(p, "survival");
		p.awardStat(Stats.JUMP, 10);
		t.assertTrue(p.getAdvancements().award(logro, criterio), "en survival los logros deben funcionar");
		igual(t, p.getStats().getValue(Stats.CUSTOM.get(Stats.JUMP)), 10, "saltos en survival");
		terminar(t, p);
	}

	/** Un chunk que se está generando mientras se descarga dejaba a Minecraft dando vueltas para siempre al cerrar. */
	@GameTest(template = EMPTY_STRUCTURE)
	public void descargarUnChunkOcupadoNoCuelga(GameTestHelper t) {
		ServerLevel creativo = t.getLevel().getServer().getLevel(Relevo.CREATIVO);
		creativo.setChunkForced(200, 200, true);

		t.runAfterDelay(40, () -> {
			ChunkMapInvoker mapa = (ChunkMapInvoker) creativo.getChunkSource().chunkMap;
			long pos = ChunkPos.asLong(200, 200);
			ChunkHolder chunk = mapa.relevo$chunk(pos);
			chunk.increaseGenerationRefCount();
			mapa.relevo$descargar(pos, chunk);
			int[] vueltas = {0};

			try {
				creativo.getChunkSource().tick(() -> {
					if (++vueltas[0] > 100_000) {
						throw new IllegalStateException("se ha quedado dando vueltas");
					}

					return true;
				}, false);
			} finally {
				chunk.decreaseGenerationRefCount();
				creativo.setChunkForced(200, 200, false);
			}

			t.succeed();
		});
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void losPortalesSoloFuncionanFueraDelCreativo(GameTestHelper t) {
		ServerLevel creativo = t.getLevel().getServer().getLevel(Relevo.CREATIVO);

		for (ServerLevel level : new ServerLevel[] {creativo, t.getLevel()}) {
			ItemEntity item = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND));
			item.setAsInsidePortal((Portal) Blocks.END_PORTAL, BlockPos.ZERO);
			igual(t, item.portalProcess != null, level != creativo, "portal activo en " + level.dimension().location());
		}

		t.succeed();
	}

	@GameTest(template = EMPTY_STRUCTURE)
	public void laDimensionExisteYNoEsExperimental(GameTestHelper t) {
		ServerLevel creativo = t.getLevel().getServer().getLevel(Relevo.CREATIVO);
		creativo.getChunk(0, 0);
		t.assertTrue(creativo.getBlockState(new BlockPos(0, -61, 0)).is(Blocks.GRASS_BLOCK), "el creativo no es plano");
		igual(t, t.getLevel().getServer().getWorldData().worldGenSettingsLifecycle(), Lifecycle.stable(), "estabilidad del mundo");
		t.succeed();
	}
}
