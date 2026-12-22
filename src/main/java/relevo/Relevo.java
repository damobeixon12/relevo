package relevo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import relevo.Mundos.Tipo;

public class Relevo implements ModInitializer {
	public static final ResourceLocation CREATIVO_ID = ResourceLocation.fromNamespaceAndPath("relevo", "creativo");
	public static final ResourceKey<Level> CREATIVO = ResourceKey.create(Registries.DIMENSION, CREATIVO_ID);

	private static final String MUNDO = "mundo", SEGURO = "seguro";

	@Override
	public void onInitialize() {
		Perfiles.registrar();

		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
			dispatcher.register(Commands.literal("creativo").executes(context -> ir(context, CREATIVO_ID.getPath())));
			dispatcher.register(Commands.literal("survival").executes(context -> ir(context, Perfiles.SURVIVAL)));
			dispatcher.register(Commands.literal("sv").executes(Relevo::lista)
					.then(Commands.argument(MUNDO, StringArgumentType.word())
							.suggests((context, builder) -> SharedSuggestionProvider.suggest(destinos(context.getSource().getServer()), builder))
							.executes(context -> ir(context, StringArgumentType.getString(context, MUNDO).toLowerCase(Locale.ROOT)))));

			RequiredArgumentBuilder<CommandSourceStack, String> crear = Commands.argument(MUNDO, StringArgumentType.word())
					.executes(context -> crear(context, Tipo.NORMAL));

			for (Tipo tipo : Tipo.values()) {
				crear.then(Commands.literal(tipo.name().toLowerCase(Locale.ROOT)).executes(context -> crear(context, tipo)));
			}

			dispatcher.register(Commands.literal("cr").then(crear));
			dispatcher.register(Commands.literal("borrar").then(Commands.argument(MUNDO, StringArgumentType.word())
					.suggests((context, builder) -> SharedSuggestionProvider.suggest(
							Mundos.nombres(context.getSource().getServer()).stream().filter(mundo -> !mundo.equals(CREATIVO_ID.getPath())), builder))
					.executes(context -> borrar(context, false))
					.then(Commands.literal(SEGURO).executes(context -> borrar(context, true)))));
		});

		ServerTickEvents.END_SERVER_TICK.register(Mundos::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(Mundos::alCerrar);

		// Un mundo abierto a LAN fuerza su modo de juego a todo el que entra, también a quien se quedó en un mundo aparte.
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (Mundos.aparte(handler.player.level().dimension()) && server.getForcedGameType() != null) {
				handler.player.setGameMode(Mundos.modo(handler.player.serverLevel()));
			}
		});
	}

	private static List<String> destinos(MinecraftServer server) {
		List<String> destinos = new ArrayList<>(List.of(Perfiles.SURVIVAL));
		destinos.addAll(Mundos.nombres(server));
		return destinos;
	}

	private static int lista(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		String actual = Perfiles.mundo(context.getSource().getPlayerOrException().level());
		MutableComponent texto = Component.literal("Mundos (haz clic para ir):");
		List<String> destinos = destinos(context.getSource().getServer());

		for (String mundo : destinos) {
			texto.append("\n - ").append(mundo.equals(actual) ? Component.literal(mundo + " (estás aquí)").withStyle(ChatFormatting.GRAY) : enlace(mundo));
		}

		Mundos.fallos().forEach((carpeta, motivo) ->
				texto.append(Component.literal("\n - " + carpeta + ": no se puede abrir, " + motivo + ".").withStyle(ChatFormatting.RED)));
		context.getSource().sendSuccess(() -> texto, false);
		return destinos.size();
	}

	private static Component enlace(String mundo) {
		return clic("[" + mundo + "]", ChatFormatting.GREEN, "/sv " + mundo);
	}

	private static Component clic(String texto, ChatFormatting color, String comando) {
		return Component.literal(texto).withStyle(estilo -> estilo.withColor(color).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, comando)));
	}

	/** Solo el host o quien sea administrador: no se puede deshacer. */
	private static int borrar(CommandContext<CommandSourceStack> context, boolean seguro) throws CommandSyntaxException {
		CommandSourceStack quien = context.getSource();
		ServerPlayer player = quien.getPlayerOrException();
		MinecraftServer server = quien.getServer();
		String mundo = StringArgumentType.getString(context, MUNDO).toLowerCase(Locale.ROOT);

		if (!server.isSingleplayerOwner(player.getGameProfile()) && !quien.hasPermission(2)) {
			quien.sendFailure(Component.literal("Solo puede borrar mundos quien tiene abierta la partida."));
			return 0;
		} else if (!seguro) {
			quien.sendSuccess(() -> Component.literal("Se borrará " + mundo + " para todos, con sus construcciones y lo que guardéis dentro. No se puede deshacer. ")
					.append(clic("[Sí, borrar " + mundo + "]", ChatFormatting.RED, "/borrar " + mundo + " " + SEGURO)), false);
			return 1;
		}

		server.tell(new TickTask(server.getTickCount(), () -> {
			try {
				Mundos.borrar(server, mundo);
				quien.sendSuccess(() -> Component.literal("Mundo " + mundo + " borrado."), true);
			} catch (IOException e) {
				quien.sendFailure(Component.literal("No se puede borrar: " + e.getMessage()));
			}
		}));
		return 1;
	}

	private static int crear(CommandContext<CommandSourceStack> context, Tipo tipo) throws CommandSyntaxException {
		CommandSourceStack quien = context.getSource();
		quien.getPlayerOrException();
		MinecraftServer server = quien.getServer();
		String nombre = StringArgumentType.getString(context, MUNDO);

		// Al terminar el tick: un bloque de comandos se ejecuta mientras el server recorre la lista de mundos.
		server.tell(new TickTask(server.getTickCount(), () -> {
			try {
				String mundo = Mundos.crear(server, nombre, tipo);
				quien.sendSuccess(() -> Component.literal("Mundo creado. Entra con ").append(enlace(mundo)), false);
			} catch (IOException e) {
				quien.sendFailure(Component.literal("No se puede crear: " + e.getMessage()));
			}
		}));
		return 1;
	}

	private static int ir(CommandContext<CommandSourceStack> context, String mundo) throws CommandSyntaxException {
		ServerPlayer player = context.getSource().getPlayerOrException();
		String problema = null;

		if (!player.isAlive()) {
			problema = "Primero tienes que reaparecer.";
		} else if (!destinos(player.server).contains(mundo)) {
			problema = "No hay ningún mundo que se llame " + mundo + ". Escribe /sv para verlos.";
		} else if (Perfiles.mundo(player.level()).equals(mundo)) {
			problema = "Ya estás en " + mundo + ".";
		}

		if (problema != null) {
			context.getSource().sendFailure(Component.literal(problema));
			return 0;
		}

		Perfiles.viajar(player, mundo);
		return 1;
	}
}
