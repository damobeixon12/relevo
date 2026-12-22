package relevo.test.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
//#if <26.3
import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
//#end
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Los Minecraft de prueba corren sin enseñar la ventana ni quitar el foco: puede haber alguien usando el PC. */
//#if <26.3
@Mixin(Window.class)
abstract class WindowMixin {
	//#if <26
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"))
	private long relevo$oculta(int ancho, int alto, CharSequence titulo, long monitor, long compartida, Operation<Long> crear) {
	//#else
	//$ @WrapOperation(method = "createGlfwWindow", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"))
	//$ private static long relevo$oculta(int ancho, int alto, CharSequence titulo, long monitor, long compartida, Operation<Long> crear) {
	//#end
		GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
		return crear.call(ancho, alto, titulo, 0L, compartida);
	}
}
//#else
//$ @Mixin(targets = {"com.mojang.renderpearl.backend.opengl.GlBackend", "com.mojang.renderpearl.backend.vulkan.VulkanBackend"})
//$ abstract class WindowMixin {
//$ 	@WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lorg/lwjgl/sdl/SDLVideo;SDL_CreateWindow(Ljava/lang/CharSequence;IIJ)J"))
//$ 	private long relevo$oculta(CharSequence titulo, int ancho, int alto, long opciones, Operation<Long> crear) {
//$ 		return crear.call(titulo, ancho, alto, opciones & ~org.lwjgl.sdl.SDLVideo.SDL_WINDOW_FULLSCREEN | org.lwjgl.sdl.SDLVideo.SDL_WINDOW_HIDDEN);
//$ 	}
//$ }
//#end
