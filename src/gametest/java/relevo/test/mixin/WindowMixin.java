package relevo.test.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Los Minecraft de prueba corren sin enseñar la ventana ni quitar el foco: puede haber alguien usando el PC. */
@Mixin(Window.class)
abstract class WindowMixin {
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"))
	private long relevo$oculta(int ancho, int alto, CharSequence titulo, long monitor, long compartida, Operation<Long> crear) {
		GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
		return crear.call(ancho, alto, titulo, 0L, compartida);
	}
}
