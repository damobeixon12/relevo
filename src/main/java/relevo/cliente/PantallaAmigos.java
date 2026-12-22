package relevo.cliente;

import java.util.List;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import relevo.host.Emisor;
import relevo.host.Emisor.Amigo;

/** Quién puede seguir con la partida si nos vamos, y un botón para pasársela sin salir del juego. */
final class PantallaAmigos extends Screen {
	private final Screen anterior;
	private List<Amigo> amigos = List.of();

	PantallaAmigos(Screen anterior) {
		super(Component.literal("Pasar la partida"));
		this.anterior = anterior;
	}

	private static List<Amigo> ahora() {
		Emisor emisor = Emisor.actual;
		return emisor == null ? List.of() : emisor.amigos;
	}

	@Override
	protected void init() {
		amigos = ahora();
		MultiLineTextWidget parrafo = new MultiLineTextWidget(Component.literal(amigos.isEmpty()
				? "Ahora no hay ningún amigo con el mod en la partida."
				: "Tu amigo abre el mundo en su PC y tú vuelves a entrar solo. Habrá un corte corto."), font).setMaxWidth(Math.min(width - 40, 340)).setCentered(true);
		parrafo.setPosition((width - parrafo.getWidth()) / 2, 40);
		addRenderableWidget(parrafo);
		int y = 40 + parrafo.getHeight() + 16;

		for (Amigo amigo : amigos) {
			Button boton = Button.builder(Component.literal(amigo.listo() ? "Pasar la partida a " + amigo.nombre() : amigo.nombre() + " está recibiendo su copia…"),
					pulsado -> Partida.pasar(amigo.nombre())).bounds(width / 2 - 130, y, 260, 20).build();
			boton.active = amigo.listo();
			addRenderableWidget(boton);
			y += 24;
		}

		addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, boton -> onClose()).bounds(width / 2 - 60, height - 28, 120, 20).build());
	}

	@Override
	public void tick() {
		if (!amigos.equals(ahora())) {
			rebuildWidgets();
		}
	}

	@Override
	public void onClose() {
		minecraft.setScreen(anterior);
	}
}
