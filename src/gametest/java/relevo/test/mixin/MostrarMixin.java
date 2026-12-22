package relevo.test.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
//#if >=26.2 <26.3
//$ import org.spongepowered.asm.mixin.injection.At;
//$ import org.spongepowered.asm.mixin.injection.Redirect;
//#end

/** La 26.2 crea la ventana oculta y la enseña más tarde: ver {@link WindowMixin}. */
@Mixin(Minecraft.class)
abstract class MostrarMixin {
	//#if >=26.2 <26.3
	//$ @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwShowWindow(J)V"))
	//$ private void relevo$noEnsenar(long ventana) {
	//$ }
	//#end
}
