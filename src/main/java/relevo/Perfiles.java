package relevo;

import java.util.List;
import java.util.Optional;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Cada jugador tiene un perfil completo por mundo: el que está usando y los demás, guardados aparte. El survival incluye su Nether y su End. */
public final class Perfiles {
	static final String SURVIVAL = "survival";
	/** Va dentro de los datos del propio jugador para que todos los perfiles se guarden a la vez: un crasheo no puede duplicar objetos. */
	private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("relevo", "otro_perfil");
	private static final AttachmentType<CompoundTag> OTROS = AttachmentRegistry.<CompoundTag>builder()
			.persistent(CompoundTag.CODEC)
			.copyOnDeath()
			.buildAndRegister(ID);

	private Perfiles() {
	}

	static void registrar() {
		// Carga la clase, y con ella registra OTROS antes de que entre nadie.
	}

	/** Todas las dimensiones del mismo mundo comparten perfil. */
	public static String mundo(Level level) {
		return mundo(level.dimension());
	}

	private static String mundo(ResourceKey<Level> dimension) {
		return Mundos.aparte(dimension) ? dimension.location().getPath() : SURVIVAL;
	}

	private static ResourceKey<Level> dimension(CompoundTag perfil) {
		ResourceLocation id = ResourceLocation.tryParse(perfil.getString("Dimension"));
		return ResourceKey.create(Registries.DIMENSION, id == null ? Level.OVERWORLD.location() : id);
	}

	private static CompoundTag porMundo(CompoundTag otros) {
		CompoundTag nuevo = new CompoundTag();

		if (otros == null) {
			return nuevo;
		}

		if (otros.contains("Dimension", Tag.TAG_STRING)) {
			// Hasta la 0.2.0 solo había otro mundo, y se guardaba su perfil a secas.
			nuevo.put(mundo(dimension(otros)), alDia(otros));
		} else {
			otros.getAllKeys().forEach(mundo -> nuevo.put(mundo, alDia(otros.getCompound(mundo))));
		}

		return nuevo;
	}

	/** Al pasar a un Minecraft más nuevo, el juego solo actualiza el perfil en uso: sin esto se perderían objetos de los demás. */
	private static CompoundTag alDia(CompoundTag perfil) {
		int version = NbtUtils.getDataVersion(perfil, 3953); // Hasta la 0.3.0 no se apuntaba, y solo había para la 1.21.
		return NbtUtils.addCurrentDataVersion(DataFixTypes.PLAYER.updateToCurrentVersion(DataFixers.getDataFixer(), perfil.copy(), version));
	}

	/** Si se vuelve a crear un mundo con ese nombre, que no aparezca el inventario del que se borró. */
	static void olvidar(ServerPlayer player, String mundo) {
		CompoundTag otros = porMundo(player.removeAttached(OTROS));
		otros.remove(mundo);
		player.setAttached(OTROS, otros);
	}

	/** Lleva al jugador a donde lo dejó en ese mundo. El perfil lo cambia {@link #cambiar} durante el propio viaje. */
	static void viajar(ServerPlayer player, String mundo) {
		MinecraftServer server = player.server;
		CompoundTag destino = porMundo(player.getAttached(OTROS)).getCompound(mundo);
		ServerLevel level = destino.isEmpty() ? null : server.getLevel(dimension(destino));

		if (level == null) {
			boolean aparte = !mundo.equals(SURVIVAL);
			level = aparte ? server.getLevel(Mundos.clave(mundo)) : server.overworld();
			Vec3 spawn = aparte ? Mundos.spawn(level) : player.adjustSpawnLocation(level, level.getSharedSpawnPos()).getBottomCenter();
			Version.llevar(player, level, spawn.x, spawn.y, spawn.z, 0, 0);
			return;
		}

		ListTag pos = destino.getList("Pos", Tag.TAG_DOUBLE);
		ListTag rot = destino.getList("Rotation", Tag.TAG_FLOAT);
		Version.llevar(player, level, pos.getDouble(0), pos.getDouble(1), pos.getDouble(2), rot.getFloat(0), rot.getFloat(1));
	}

	/**
	 * Han quitado la carpeta del mundo donde se quedó este jugador. Minecraft lo mandaría al survival con el inventario que llevaba:
	 * aquí se cambian sus datos por los del survival antes de que los lea. Los otros se guardan por si el mundo vuelve.
	 */
	public static void alCargar(MinecraftServer server, CompoundTag datos) {
		ResourceKey<Level> quitado = dimension(datos);
		CompoundTag otros = porMundo(datos.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY).getCompound(ID.toString()));

		if (!Mundos.aparte(quitado) || server.getLevel(quitado) != null || !otros.contains(SURVIVAL)) {
			return;
		}

		CompoundTag survival = otros.getCompound(SURVIVAL);
		CompoundTag saliente = NbtUtils.addCurrentDataVersion(datos.copy());
		saliente.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY).remove(ID.toString());
		otros.remove(SURVIVAL);
		otros.put(mundo(quitado), saliente);
		List.copyOf(datos.getAllKeys()).forEach(datos::remove);
		datos.merge(survival);
		CompoundTag adjuntos = datos.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY);
		adjuntos.put(ID.toString(), otros);
		datos.put(AttachmentTarget.NBT_ATTACHMENT_KEY, adjuntos);
	}

	/** Guarda el perfil actual y carga el del otro mundo. Se llama justo antes de cruzar, y el cambio de dimensión lo sincroniza con el cliente. */
	public static void cambiar(ServerPlayer player, ServerLevel destino) {
		// Lo que esté a medias se resuelve en el mundo de origen.
		player.stopRiding();

		if (player.isSleeping()) {
			player.stopSleepInBed(true, true);
		}

		player.stopUsingItem();
		player.closeContainer();

		CompoundTag otros = porMundo(player.removeAttached(OTROS));
		CompoundTag entrante = otros.getCompound(mundo(destino));
		otros.remove(mundo(destino));

		if (entrante.isEmpty()) {
			entrante = perfilNuevo(player, Mundos.modo(destino));
		}

		CompoundTag saliente = NbtUtils.addCurrentDataVersion(Version.guardar(player));

		limpiar(player);
		entrante.put("Pos", saliente.get("Pos"));

		// Estas claves solo se leen si existen: sin ellas se colaría lo del otro mundo.
		for (String hombro : new String[] {"ShoulderEntityLeft", "ShoulderEntityRight"}) {
			if (!entrante.contains(hombro)) {
				entrante.put(hombro, new CompoundTag());
			}
		}

		if (!entrante.contains("Tags")) {
			entrante.put("Tags", new ListTag());
		}

		Version.cargar(player, entrante);
		otros.put(mundo(player.level()), saliente);
		player.setAttached(OTROS, otros);

		// load() ya deja puesto el modo, salvo que el server fuerce otro. Los demás jugadores se enteran aquí.
		if (!player.setGameMode(GameType.byId(entrante.getInt("playerGameType")))) {
			player.server.getPlayerList().broadcastAll(
					new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE, player));
		}
	}

	/** Quita lo que load() suma a lo que ya hubiera en vez de sustituirlo. */
	private static void limpiar(ServerPlayer player) {
		player.removeAllEffects();
		player.stopFallFlying();
		Version.ponerCama(player, Level.OVERWORLD, null);
		player.setLastDeathLocation(Optional.empty());

		AttributeSupplier base = DefaultAttributes.getSupplier(EntityType.PLAYER);

		for (Holder<Attribute> atributo : BuiltInRegistries.ATTRIBUTE.asHolderIdMap()) {
			if (!base.hasAttribute(atributo)) {
				continue;
			}

			AttributeInstance valor = player.getAttribute(atributo);
			valor.setBaseValue(base.getBaseValue(atributo));

			// Solo los permanentes, que son los que se guardan: los del equipo los gestiona el juego al cambiar de objeto.
			//#if <1.21.5
			for (Tag modificador : valor.save().getList("modifiers", Tag.TAG_COMPOUND)) {
				valor.removeModifier(ResourceLocation.parse(((CompoundTag) modificador).getString("id")));
			}
			//#else
			//$ List.copyOf(valor.getPermanentModifiers()).forEach(valor::removeModifier);
			//#end
		}
	}

	private static CompoundTag perfilNuevo(ServerPlayer player, GameType modo) {
		ServerPlayer nuevo = new ServerPlayer(player.server, player.serverLevel(), player.getGameProfile(), player.clientInformation());
		// Crear un ServerPlayer le asigna los logros de ese UUID: hay que devolvérselos al jugador real.
		player.server.getPlayerList().getPlayerAdvancements(player);

		CompoundTag perfil = Version.guardar(nuevo);
		perfil.putInt("playerGameType", modo.getId());
		return perfil;
	}
}
