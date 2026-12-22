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
import net.minecraft.world.entity.EquipmentSlot;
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
import relevo.Version;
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

	static void cierto(GameTestHelper t, boolean si, String que) {
		//#if <1.21.5
		t.assertTrue(si, que);
		//#else
		//$ t.assertTrue(si, net.minecraft.network.chat.Component.literal(que));
		//#end
	}

	static void falso(GameTestHelper t, boolean no, String que) {
		cierto(t, !no, que);
	}

	static void igual(GameTestHelper t, Object real, Object esperado, String que) {
		cierto(t, esperado.equals(real), que + ": esperaba " + esperado + " y hay " + real);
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
		p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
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
		cierto(t, p.getAbilities().mayfly, "debería poder volar");
		cierto(t, p.getInventory().isEmpty(), "el inventario pasó al creativo");
		cierto(t, p.getEnderChestInventory().isEmpty(), "el ender chest pasó al creativo");
		igual(t, p.experienceLevel, 0, "XP en creativo");
		igual(t, p.getFoodData().getFoodLevel(), 20, "hambre en creativo");
		igual(t, p.getHealth(), 20f, "vida en creativo");
		cierto(t, p.getActiveEffects().isEmpty(), "los efectos pasaron al creativo");
		cierto(t, p.getTags().isEmpty(), "las etiquetas pasaron al creativo");
		igual(t, (float) p.getAttributeValue(Attributes.MOVEMENT_SPEED), 0.1f, "velocidad en creativo");

		p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_BLOCK, 64));
		p.getEnderChestInventory().setItem(0, new ItemStack(Items.BEACON, 64));
		p.giveExperienceLevels(500);
		p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 99999, 4));
		p.addTag("trampa");
		p.getAttribute(Attributes.SCALE).setBaseValue(4);
		p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
		Version.ponerCama(p, Relevo.CREATIVO, new BlockPos(9, -60, 9));

		comando(p, "survival");
		enCreativo(t, p, false);
		igual(t, p.gameMode.getGameModeForPlayer(), GameType.SURVIVAL, "modo en survival");
		falso(t, p.getAbilities().mayfly, "puede volar en survival");
		cierto(t, p.position().distanceTo(new Vec3(x, y, z)) < 0.01, "no volvió a su sitio");
		igual(t, p.getInventory().countItem(Items.DIAMOND), 7, "diamantes");
		igual(t, p.getInventory().countItem(Items.NETHERITE_BLOCK), 0, "netherite del creativo");
		cierto(t, p.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "perdió el casco");
		cierto(t, p.getEnderChestInventory().getItem(5).is(Items.ELYTRA), "perdió el élitro");
		igual(t, p.getEnderChestInventory().countItem(Items.BEACON), 0, "faros del creativo");
		igual(t, p.experienceLevel, 12, "niveles");
		igual(t, p.getFoodData().getFoodLevel(), 9, "hambre");
		igual(t, p.getHealth(), 6f, "vida");
		igual(t, p.getMaxHealth(), 20f, "vida máxima");
		igual(t, p.getAttributeValue(Attributes.SCALE), 1.0, "tamaño");
		igual(t, p.getAttributeValue(Attributes.MOVEMENT_SPEED), velocidad, "velocidad");
		cierto(t, p.hasEffect(MobEffects.MOVEMENT_SPEED), "perdió el efecto");
		falso(t, p.hasEffect(MobEffects.DAMAGE_RESISTANCE), "efecto del creativo");
		igual(t, p.getTags(), java.util.Set.of("equipo_rojo"), "etiquetas");
		cierto(t, Version.cama(p) == null, "reaparecería en el creativo");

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

		CompoundTag disco = Version.guardar(p);
		ServerPlayer otro = survival(t);
		p.server.getPlayerList().remove(p);
		p = otro;
		Version.llevar(p, p.server.getLevel(Relevo.CREATIVO), 0.5, -60, 0.5, 0, 0);
		Version.cargar(p, disco);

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
		Version.llevar(p, p.server.getLevel(Relevo.CREATIVO), 50, 0, 50, 0, 0);
		igual(t, p.getInventory().countItem(Items.DIAMOND), 0, "diamantes tras /tp al creativo");
		p.getInventory().setItem(0, new ItemStack(Items.BEACON, 64));
		Version.llevar(p, t.getLevel(), 5, 100, 5, 0, 0);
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
		p.setHealth(0);
		p.die(p.damageSources().genericKill());
		falso(t, p.isAlive(), "no murió");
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
		falso(t, p.getAdvancements().award(logro, criterio), "logro conseguido en creativo");
		igual(t, p.getStats().getValue(Stats.CUSTOM.get(Stats.JUMP)), 0, "saltos contados en creativo");

		comando(p, "survival");
		p.awardStat(Stats.JUMP, 10);
		cierto(t, p.getAdvancements().award(logro, criterio), "en survival los logros deben funcionar");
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
		cierto(t, creativo.getBlockState(new BlockPos(0, -61, 0)).is(Blocks.GRASS_BLOCK), "el creativo no es plano");
		//#if <26
		igual(t, t.getLevel().getServer().getWorldData().worldGenSettingsLifecycle(), Lifecycle.stable(), "estabilidad del mundo");
		//#else
		//$ // El server de pruebas ya es experimental de por sí, con su Nether y su End planos: se mira un mundo normal con el creativo.
		//$ var registros = t.getLevel().registryAccess();
		//$ var soloCreativo = new net.minecraft.core.MappedRegistry<>(net.minecraft.core.registries.Registries.LEVEL_STEM, Lifecycle.stable());
		//$ var clave = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LEVEL_STEM, Relevo.CREATIVO_ID);
		//$ soloCreativo.register(clave, registros.lookupOrThrow(net.minecraft.core.registries.Registries.LEVEL_STEM).getValueOrThrow(clave), net.minecraft.core.RegistrationInfo.BUILT_IN);
		//$ var normal = registros.lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET).getOrThrow(net.minecraft.world.level.levelgen.presets.WorldPresets.NORMAL).value();
		//$ igual(t, normal.createWorldDimensions().bake(soloCreativo.freeze()).lifecycle(), Lifecycle.stable(), "estabilidad del mundo");
		//#end
		t.succeed();
	}
}
