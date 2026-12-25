package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.render.ChunkRenderOverrider;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Turns Axiom's preview overrider into a no-op while an {@link AxiomHeadless} session runs: headless tool runs never
 * acquire it (so a preview the user has open is never disturbed and acquire can never fail) and leave no preview
 * blocks behind.
 */
@Mixin(value = ChunkRenderOverrider.class, remap = false)
public abstract class ChunkRenderOverriderMixin {
	@Inject(method = {"acquire", "release", "setBlock", "revertBlock", "cutoutBoolean", "clear"},
			at = @At("HEAD"), cancellable = true)
	private static void axiommcp$suppress(CallbackInfo ci) {
		if (AxiomHeadless.suppress("overrider")) {
			ci.cancel();
		}
	}
}
