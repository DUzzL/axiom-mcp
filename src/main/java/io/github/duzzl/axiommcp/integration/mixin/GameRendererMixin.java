package io.github.duzzl.axiommcp.integration.mixin;

import io.github.duzzl.axiommcp.integration.VisionAdapter;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lightweight render hook used only while a {@code screenshot} job is actively capturing: keeps any temporary
 * time-of-day override pinned before rendering and triggers framebuffer readback immediately after a frame renders.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Inject(method = "render", at = @At("HEAD"))
	private void axiommcp$beforeRender(CallbackInfo ci) {
		VisionAdapter.onBeforeFrameRender();
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void axiommcp$afterRender(CallbackInfo ci) {
		VisionAdapter.onAfterFrameRender();
	}
}
