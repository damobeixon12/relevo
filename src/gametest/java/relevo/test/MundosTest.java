package relevo.test;

import java.nio.file.Files;
import java.nio.file.Path;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import relevo.Mundos;
import relevo.Version;

import static relevo.test.CreativoTest.cierto;
import static relevo.test.CreativoTest.comando;
import static relevo.test.CreativoTest.falso;
import static relevo.test.CreativoTest.igual;
import static relevo.test.CreativoTest.survival;
import static relevo.test.CreativoTest.terminar;

public class MundosTest implements FabricGameTest {
	private static String donde(ServerPlayer p) {
		return p.level().dimension().location().getPath();
	}

	private static ServerLevel nivel(MinecraftServer server, String id) {
		return server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("relevo", id)));
	}

	private static Path carpeta(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("dimensions/relevo");
	}

	private static void lleva(GameTestHelper t, ServerPlayer p, Item item, int cuantos) {
		igual(t, p.getInventory().countItem(item), cuantos, item + " en " + donde(p));
	}

	@GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
	public void cadaMundoTieneSuInventario(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "cr Mi-Plano plano");
		comando(p, "cr vacio1 vacio");
		comando(p, "cr normal1");
		comando(p, "cr creativo");
		comando(p, "cr nul plano");

		// Con el PC cargado, Minecraft retrasa un poco lo que se deja para el final del tick. Y no se puede meter una espera dentro de otra.
		t.startSequence().thenWaitUntil(() -> cierto(t, nivel(p.server, "normal1") != null, "no se ha creado")).thenExecute(() -> {
			MinecraftServer server = p.server;
			igual(t, Files.exists(carpeta(server).resolve("nul/level.dat")), false, "se ha creado un mundo con un nombre prohibido");
			comando(p, "sv mi-plano");
			igual(t, donde(p), "mi-plano", "mundo");
			igual(t, p.gameMode.getGameModeForPlayer(), GameType.CREATIVE, "modo en un mundo creado");
			lleva(t, p, Items.DIAMOND, 0);
			p.getInventory().setItem(0, new ItemStack(Items.STONE, 5));

			// De un mundo aparte a otro, sin pasar por el survival.
			comando(p, "sv vacio1");
			igual(t, donde(p), "vacio1", "mundo");
			lleva(t, p, Items.STONE, 0);
			falso(t, p.serverLevel().getBlockState(p.blockPosition().below()).isAir(), "aparece cayendo al vacío");
			p.getInventory().setItem(0, new ItemStack(Items.BEACON, 1));

			comando(p, "sv normal1");
			igual(t, donde(p), "normal1", "mundo");
			lleva(t, p, Items.BEACON, 0);
			cierto(t, p.serverLevel().getSeed() != server.overworld().getSeed(), "el mundo normal repite la semilla del survival");

			comando(p, "sv no-existe");
			igual(t, donde(p), "normal1", "mundo tras un nombre que no existe");
			comando(p, "survival");
			lleva(t, p, Items.DIAMOND, 7);
			comando(p, "sv mi-plano");
			lleva(t, p, Items.STONE, 5);
			comando(p, "sv survival");
			lleva(t, p, Items.DIAMOND, 7);
			terminar(t, p);
		});
	}

	/** El perfil de la 0.2.0, donde solo existía el otro mundo, tiene que seguir valiendo. */
	@GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
	public void conservaLosInventariosDeLaVersionAnterior(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "creativo");
		p.getInventory().setItem(0, new ItemStack(Items.STONE, 5));
		CompoundTag disco = Version.guardar(p);
		CompoundTag adjuntos = disco.getCompound("fabric:attachments");
		adjuntos.put("relevo:otro_perfil", adjuntos.getCompound("relevo:otro_perfil").getCompound("survival"));
		Version.cargar(p, disco);

		comando(p, "survival");
		lleva(t, p, Items.DIAMOND, 7);
		comando(p, "creativo");
		lleva(t, p, Items.STONE, 5);
		terminar(t, p);
	}

	/** El inventario de otro mundo guardado con la 1.21, donde la armadura iba en Inventory y no se apuntaba la versión. */
	@GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
	public void actualizaLosInventariosDeUnMinecraftAnterior(GameTestHelper t) {
		ServerPlayer p = survival(t);
		comando(p, "creativo");
		CompoundTag disco = Version.guardar(p);
		CompoundTag survival = disco.getCompound("fabric:attachments").getCompound("relevo:otro_perfil").getCompound("survival");
		survival.remove("DataVersion");
		survival.remove("equipment");
		CompoundTag casco = new CompoundTag();
		casco.putByte("Slot", (byte) 103);
		casco.putString("id", "minecraft:diamond_helmet");
		casco.putInt("count", 1);
		CompoundTag nombre = new CompoundTag();
		nombre.putString("minecraft:custom_name", "\"El de siempre\"");
		casco.put("components", nombre);
		net.minecraft.nbt.ListTag objetos = new net.minecraft.nbt.ListTag();
		objetos.add(casco);
		survival.put("Inventory", objetos);
		Version.cargar(p, disco);

		comando(p, "survival");
		ItemStack puesto = p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
		cierto(t, puesto.is(Items.DIAMOND_HELMET), "ha perdido el casco");
		igual(t, puesto.getHoverName().getString(), "El de siempre", "nombre del casco");
		terminar(t, p);
	}

	/** Si se quita la carpeta del mundo donde se quedó alguien, no puede aparecer en el survival con lo que llevaba. */
	@GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
	public void quitarUnMundoNoCuelaSuInventario(GameTestHelper t) {
		ServerPlayer p = survival(t);
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "creativo");
		p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_BLOCK, 64));
		CompoundTag disco = Version.guardar(p);
		disco.putString("Dimension", "relevo:quitado");
		p.server.getPlayerList().remove(p);

		ServerPlayer vuelve = survival(t);
		//#if >=1.21.9
		//$ relevo.Perfiles.alCargar(vuelve.server, disco); // Aquí lo hace Minecraft antes de crear al jugador.
		//#end
		Version.cargar(vuelve, disco);
		igual(t, disco.getString("Dimension"), "minecraft:overworld", "dimensión en la que aparece");
		lleva(t, vuelve, Items.DIAMOND, 7);
		lleva(t, vuelve, Items.NETHERITE_BLOCK, 0);
		CompoundTag otros = Version.guardar(vuelve).getCompound("fabric:attachments").getCompound("relevo:otro_perfil");
		igual(t, otros.getAllKeys(), java.util.Set.of("quitado"), "perfiles guardados");
		terminar(t, vuelve);
	}

	/** Al borrarlo salen los de dentro, desaparece del disco y otro con el mismo nombre empieza de cero. */
	@GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 2000)
	public void borrarUnMundo(GameTestHelper t) {
		ServerPlayer p = survival(t);
		MinecraftServer server = p.server;
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		comando(p, "cr viejo plano");

		t.startSequence().thenWaitUntil(() -> cierto(t, nivel(server, "viejo") != null, "no se ha creado")).thenExecute(() -> {
			comando(p, "sv viejo");
			p.getInventory().setItem(0, new ItemStack(Items.BEACON, 9));
			nivel(server, "viejo").setChunkForced(50, 50, true);
			comando(p, "borrar viejo seguro"); // No es el host.
		}).thenIdle(20).thenExecute(() -> {
			igual(t, donde(p), "viejo", "mundo tras borrarlo sin permiso");
			mandar(p, "borrar creativo seguro");
			mandar(p, "borrar viejo");
		}).thenIdle(20).thenExecute(() -> {
			igual(t, donde(p), "viejo", "mundo antes de confirmar");
			mandar(p, "borrar viejo seguro");
		}).thenWaitUntil(() -> {
			igual(t, donde(p), "overworld", "dónde aparece");
			cierto(t, nivel(server, "viejo") == null, "el mundo sigue abierto");
			falso(t, Files.exists(carpeta(server).resolve("viejo")), "la carpeta sigue ahí");
		}).thenExecute(() -> {
			lleva(t, p, Items.DIAMOND, 7);
			lleva(t, p, Items.BEACON, 0);
			cierto(t, nivel(server, "creativo") != null, "se ha borrado el creativo");
			comando(p, "cr viejo plano");
		}).thenWaitUntil(() -> cierto(t, nivel(server, "viejo") != null, "no se ha vuelto a crear")).thenExecute(() -> {
			comando(p, "sv viejo");
			igual(t, donde(p), "viejo", "mundo nuevo con el mismo nombre");
			lleva(t, p, Items.BEACON, 0);
			p.server.getPlayerList().remove(p);
		}).thenSucceed();
	}

	/** Como administrador. */
	private static void mandar(ServerPlayer p, String comando) {
		p.server.getCommands().performPrefixedCommand(p.createCommandSourceStack().withPermission(4), comando);
	}

	/** Un mundo copiado a la carpeta, con nombre de persona y no de Minecraft. Va aparte: vuelve a abrir todos los mundos, también los de otras pruebas. */
	@GameTest(template = EMPTY_STRUCTURE, batch = "carpeta", timeoutTicks = 200)
	public void detectaLosMundosPuestosAMano(GameTestHelper t) {
		ServerPlayer p = survival(t);
		comando(p, "cr molde vacio");

		t.startSequence().thenWaitUntil(() -> cierto(t, nivel(p.server, "molde") != null, "no se ha creado")).thenExecute(() -> {
			MinecraftServer server = p.server;
			Path carpeta = carpeta(server);

			try {
				for (String nombre : new String[] {"Mi Construcción", "Survival"}) {
					Files.createDirectories(carpeta.resolve(nombre));
					Files.copy(carpeta.resolve("molde/level.dat"), carpeta.resolve(nombre).resolve("level.dat"));
				}

				Files.createDirectories(carpeta.resolve("reusado/region")); // Lo que queda en el otro PC al quitar un mundo.
				Files.createDirectories(carpeta.resolve("roto"));
				Files.write(carpeta.resolve("roto/level.dat"), new byte[] {1, 2, 3});
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}

			Mundos.cargar(server);
			cierto(t, nivel(server, "mi_construccion") != null, "no ha detectado el mundo con espacios y tilde");
			cierto(t, nivel(server, "survival_2") != null, "no ha detectado el mundo llamado Survival");
			cierto(t, nivel(server, "survival") == null, "un mundo aparte se llama como el survival");
			cierto(t, nivel(server, "roto") == null && Files.exists(carpeta.resolve("roto")), "ha abierto o borrado un mundo roto");
			comando(p, "sv mi_construccion");
			igual(t, donde(p), "mi_construccion", "mundo");
			comando(p, "cr reusado vacio");
		}).thenWaitUntil(() -> cierto(t, nivel(p.server, "reusado") != null, "no deja reutilizar el nombre de un mundo quitado"))
				.thenExecute(() -> terminar(t, p));
	}
}
