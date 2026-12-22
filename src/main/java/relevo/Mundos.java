package relevo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import com.mojang.serialization.Dynamic;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.progress.LoggerChunkProgressListener;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.border.BorderChangeListener;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorPresets;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import relevo.mixin.MinecraftServerAccessor;

/**
 * Mundos aparte del survival: cada carpeta de {@code dimensions/relevo} es uno, lo haya creado /cr o sea un mundo normal que alguien ha puesto ahí.
 * Los dos casos se leen igual, de su level.dat. Van dentro del mundo compartido, así que se copian y se pasan con él.
 */
public final class Mundos {
	private static final Logger LOG = LoggerFactory.getLogger("relevo");
	/** Nombres que Windows no admite como carpeta. */
	private static final String PROHIBIDOS = "con|prn|aux|nul|com\\d|lpt\\d";
	private static final Map<ResourceLocation, Datos> DATOS = new ConcurrentHashMap<>();
	/** Carpetas que no se han podido abrir, y por qué. */
	private static final Map<String, String> FALLOS = new TreeMap<>();

	public enum Tipo {
		NORMAL, PLANO, VACIO
	}

	private record Datos(LevelStem stem, long semilla, GameType modo, BlockPos spawn) {
	}

	/** Todos los niveles de un server comparten semilla. Estos tienen la suya, para que el terreno siga sin cortes. */
	private static final class MundoAparte extends ServerLevel {
		MundoAparte(MinecraftServer server, ResourceKey<Level> clave, Datos datos) {
			super(server, ((MinecraftServerAccessor) server).relevo$executor(), ((MinecraftServerAccessor) server).relevo$carpeta(),
					new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData()), clave, datos.stem, LoggerChunkProgressListener.createCompleted(),
					false, BiomeManager.obfuscateSeed(datos.semilla), List.of(), false, server.overworld().getRandomSequences());
		}

		/** El constructor de ServerLevel ya la pide: por eso no es un campo. */
		@Override
		public long getSeed() {
			return DATOS.get(this.dimension().location()).semilla;
		}
	}

	private Mundos() {
	}

	public static boolean aparte(ResourceKey<Level> clave) {
		return clave.location().getNamespace().equals(Relevo.CREATIVO_ID.getNamespace());
	}

	/** Con qué modo se entra por primera vez. */
	static GameType modo(ServerLevel level) {
		return aparte(level.dimension()) ? DATOS.get(level.dimension().location()).modo : level.getServer().getDefaultGameType();
	}

	static ResourceKey<Level> clave(String id) {
		return ResourceKey.create(Registries.DIMENSION, Relevo.CREATIVO_ID.withPath(id));
	}

	static List<String> nombres(MinecraftServer server) {
		return server.levelKeys().stream().filter(Mundos::aparte).map(clave -> clave.location().getPath()).sorted().toList();
	}

	static Map<String, String> fallos() {
		return FALLOS;
	}

	private static Path carpeta(MinecraftServer server) {
		return ((MinecraftServerAccessor) server).relevo$carpeta().getDimensionPath(Relevo.CREATIVO).getParent();
	}

	/** Al arrancar el server: abre los mundos que haya en la carpeta. */
	public static void cargar(MinecraftServer server) {
		DATOS.clear();
		FALLOS.clear();
		DATOS.put(Relevo.CREATIVO_ID, new Datos(null, 0, GameType.CREATIVE, BlockPos.ZERO));
		List<Path> puestos;

		try {
			Files.createDirectories(carpeta(server));

			try (Stream<Path> todo = Files.list(carpeta(server))) {
				puestos = todo.filter(Files::isDirectory).filter(mundo -> !mundo.endsWith(Relevo.CREATIVO_ID.getPath())).sorted().toList();
			}
		} catch (IOException e) {
			LOG.error("No se pueden mirar los mundos de la carpeta", e);
			return;
		}

		for (Path mundo : puestos) {
			String nombre = mundo.getFileName().toString();

			try {
				if (vacia(mundo)) {
					continue;
				}

				if (!Files.exists(mundo.resolve("level.dat"))) {
					throw new IOException("no tiene level.dat dentro");
				}

				Datos datos = leer(server, mundo);
				String id = id(nombre);

				if (!id.equals(nombre) || reservado(id)) {
					// Minecraft solo admite minúsculas sin espacios. En Windows, cambiar solo mayúsculas no choca con nadie.
					for (int i = 2; !id.equalsIgnoreCase(nombre) && Files.exists(mundo.resolveSibling(id)) || reservado(id); i++) {
						id = id(nombre) + "_" + i;
					}

					Files.move(mundo, mundo.resolveSibling(id));
				}

				abrir(server, id, datos);
			} catch (IOException | RuntimeException e) {
				LOG.error("No se puede abrir el mundo {}", nombre, e);
				FALLOS.put(nombre, e.getClass() == IOException.class ? e.getMessage() : "está dañado o lo usa otro programa");
			}
		}
	}

	/** Al quitar un mundo, en el otro PC se borran sus archivos pero no las carpetas. */
	private static boolean vacia(Path mundo) throws IOException {
		try (Stream<Path> todo = Files.walk(mundo)) {
			return todo.noneMatch(Files::isRegularFile);
		}
	}

	private static boolean reservado(String id) {
		return id.equals(Perfiles.SURVIVAL) || id.equals(Relevo.CREATIVO_ID.getPath()) || id.matches(PROHIBIDOS);
	}

	private static String id(String nombre) {
		return Normalizer.normalize(nombre, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
	}

	private static Datos leer(MinecraftServer server, Path mundo) throws IOException {
		CompoundTag datos = NbtIo.readCompressed(mundo.resolve("level.dat"), NbtAccounter.create(100L << 20)).getCompound("Data");
		int version = NbtUtils.getDataVersion(datos, -1);

		if (version > SharedConstants.getCurrentVersion().getDataVersion().getVersion()) {
			throw new IOException("es de una versión más nueva de Minecraft");
		}

		// Igual que Minecraft al abrir un mundo de una versión anterior.
		Dynamic<Tag> actual = DataFixTypes.LEVEL.updateToCurrentVersion(server.getFixerUpper(), new Dynamic<>(NbtOps.INSTANCE, datos), version);
		Dynamic<Tag> terreno = DataFixTypes.WORLD_GEN_SETTINGS.updateToCurrentVersion(server.getFixerUpper(), actual.get("WorldGenSettings").orElseEmptyMap(), version);
		Optional<LevelStem> stem = LevelStem.CODEC.parse(server.registryAccess().createSerializationContext(NbtOps.INSTANCE),
				terreno.get("dimensions").get(LevelStem.OVERWORLD.location().toString()).orElseEmptyMap().getValue())
				.resultOrPartial(error -> LOG.warn("Terreno desconocido en {}: lo nuevo saldrá vacío. {}", mundo.getFileName(), error));
		return new Datos(stem.orElseGet(() -> stem(server, Tipo.VACIO)), terreno.get("seed").asLong(0), GameType.byId(actual.get("GameType").asInt(0)),
				new BlockPos(actual.get("SpawnX").asInt(0), 0, actual.get("SpawnZ").asInt(0)));
	}

	private static void abrir(MinecraftServer server, String id, Datos datos) {
		ResourceKey<Level> clave = clave(id);
		DATOS.put(clave.location(), datos);
		ServerLevel level = new MundoAparte(server, clave, datos);
		level.getWorldBorder().applySettings(server.overworld().getWorldBorder().createSettings());
		server.overworld().getWorldBorder().addListener(new BorderChangeListener.DelegateBorderChangeListener(level.getWorldBorder()));
		((MinecraftServerAccessor) server).relevo$niveles().put(clave, level);
		ServerWorldEvents.LOAD.invoker().onWorldLoad(server, level);
	}

	/** No se puede llamar mientras el server recorre los niveles. Devuelve el nombre con el que queda. */
	static String crear(MinecraftServer server, String nombre, Tipo tipo) throws IOException {
		String id = id(nombre);
		Path mundo = carpeta(server).resolve(id);

		if (reservado(id)) {
			throw new IOException("Ese nombre no se puede usar.");
		} else if (Files.exists(mundo) && !vacia(mundo)) {
			throw new IOException("Ya hay un mundo que se llama " + id + ".");
		}

		CompoundTag dimensiones = new CompoundTag();
		dimensiones.put(LevelStem.OVERWORLD.location().toString(),
				LevelStem.CODEC.encodeStart(server.registryAccess().createSerializationContext(NbtOps.INSTANCE), stem(server, tipo)).getOrThrow());
		CompoundTag terreno = new CompoundTag();
		terreno.putLong("seed", server.overworld().getRandom().nextLong());
		terreno.put("dimensions", dimensiones);
		CompoundTag datos = NbtUtils.addCurrentDataVersion(new CompoundTag());
		datos.put("WorldGenSettings", terreno);
		datos.putInt("GameType", GameType.CREATIVE.getId());
		CompoundTag raiz = new CompoundTag();
		raiz.put("Data", datos);
		Files.createDirectories(mundo);
		NbtIo.writeCompressed(raiz, mundo.resolve("level.dat"));
		abrir(server, id, leer(server, mundo));
		return id;
	}

	private static LevelStem stem(MinecraftServer server, Tipo tipo) {
		LevelStem normal = server.registryAccess().registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL).overworld().orElseThrow();
		return switch (tipo) {
		case NORMAL -> normal;
		case PLANO -> new LevelStem(normal.type(), server.getLevel(Relevo.CREATIVO).getChunkSource().getGenerator());
		case VACIO -> new LevelStem(normal.type(), new FlatLevelSource(server.registryAccess().registryOrThrow(Registries.FLAT_LEVEL_GENERATOR_PRESET)
				.getOrThrow(FlatLevelGeneratorPresets.THE_VOID).settings()));
		};
	}

	public static Vec3 spawn(ServerLevel level) {
		BlockPos spawn = DATOS.get(level.dimension().location()).spawn;
		level.getChunk(spawn);
		int alto = level.getHeight(Heightmap.Types.MOTION_BLOCKING, spawn.getX(), spawn.getZ());

		if (alto <= level.getMinBuildHeight()) {
			alto = 64;
			level.setBlockAndUpdate(spawn.atY(63), Blocks.GLASS.defaultBlockState()); // Que nadie aparezca cayendo al vacío.
		}

		return spawn.atY(alto).getBottomCenter();
	}
}
