package relevo.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Maneja el Minecraft de prueba desde fuera: ejecuta las líneas que aparezcan en el archivo "ordenes" de su carpeta. */
public final class Mando implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("mando");
	private static BackupConfirmScreen aceptado;

	@Override
	public void onInitializeClient() {
		Path ordenes = Minecraft.getInstance().gameDirectory.toPath().resolve("ordenes");
		ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
			minecraft.options.pauseOnLostFocus = false;

			// El mundo de pruebas es plano y "experimental", y a veces de una versión anterior: se abre sin copia.
			if (minecraft.screen instanceof BackupConfirmScreen aviso && aviso != aceptado) {
				aceptado = aviso;
				aviso.children().stream().filter(pieza -> pieza instanceof Button boton && boton.getMessage().getString().startsWith("I "))
						.map(Button.class::cast).findFirst().ifPresent(Mando::pulsar);
			}

			if (!Files.exists(ordenes)) {
				return;
			}

			try {
				List<String> lineas = Files.readAllLines(ordenes);
				Files.delete(ordenes);

				for (String linea : lineas) {
					LOG.info("> {}", linea);
					hacer(minecraft, linea);
				}
			} catch (IOException e) {
				// Se está escribiendo: al siguiente tick.
			}
		});
	}

	private static void hacer(Minecraft minecraft, String linea) {
		String resto = linea.substring(linea.indexOf(' ') + 1);

		switch (linea.split(" ")[0]) {
		case "ver" -> {
			StringBuilder texto = new StringBuilder(minecraft.screen == null ? "jugando" : minecraft.screen.getClass().getSimpleName());

			if (minecraft.screen != null) {
				minecraft.screen.children().forEach(pieza -> {
					if (pieza instanceof AbstractWidget widget) {
						texto.append(" | ").append(widget.getMessage().getString().replace('\n', ' '));
					}
				});
			}

			if (minecraft.player != null) {
				texto.append(" # ").append(minecraft.player.position()).append(" en=").append(minecraft.player.level().dimension().location()).append(" host=").append(minecraft.getSingleplayerServer() != null)
						.append(" jugadores=").append(minecraft.getConnection().getOnlinePlayers().size())
						.append(" inventario=").append(minecraft.player.getInventory().items.stream().filter(item -> !item.isEmpty()).toList())
						.append(" casco=").append(minecraft.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD));
			}

			LOG.info("VER {}", texto);
		}
		case "clic" -> minecraft.screen.children().stream().filter(pieza -> pieza instanceof Button boton && boton.getMessage().getString().contains(resto))
				.map(Button.class::cast).findFirst().ifPresentOrElse(Mando::pulsar, () -> LOG.error("No hay botón: {}", resto));
		case "comando" -> minecraft.player.connection.sendCommand(resto);
		case "pausa" -> minecraft.setScreen(new PauseScreen(true));
		case "soltar" -> minecraft.setScreen(null);
		case "abrir" -> minecraft.createWorldOpenFlows().openWorld(resto, () -> LOG.info("cancelado"));
		case "entrar" -> ConnectScreen.startConnecting(new TitleScreen(), minecraft, ServerAddress.parseString(resto),
				new ServerData("prueba", resto, ServerData.Type.OTHER), false, null);
		case "salir" -> {
			//#if <1.21.6
			minecraft.level.disconnect();
			minecraft.disconnect(new GenericMessageScreen(Component.literal("Saliendo")));
			//#else
		//$ 	minecraft.level.disconnect(Component.literal("Saliendo"));
		//$ 	minecraft.disconnect(new GenericMessageScreen(Component.literal("Saliendo")), false);
			//#end
			minecraft.setScreen(new TitleScreen());
		}
		case "altf4" -> minecraft.stop();
		case "apagar" -> Runtime.getRuntime().halt(1);
		default -> LOG.error("¿?");
		}
	}

	private static void pulsar(Button boton) {
		if (boton.active) {
			//#if <1.21.9
			boton.onPress();
			//#else
			//$ boton.onPress(new net.minecraft.client.input.KeyEvent(0, 0, 0));
			//#end
		}
	}
}
