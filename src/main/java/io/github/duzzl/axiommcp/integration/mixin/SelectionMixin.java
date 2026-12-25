package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.clipboard.Selection;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * During an {@link AxiomHeadless} session, tool code may call {@code Selection.render} (no render context exists) and
 * clear the selection it worked on; both become no-ops so the user's selection is restored by our own code.
 */
@Mixin(value = Selection.class, remap = false)
public abstract class SelectionMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private static void axiommcp$suppressRender(CallbackInfo ci) {
		if (AxiomHeadless.suppress("selection.render")) {
			ci.cancel();
		}
	}

	@Inject(method = {"clearSelection", "clearSelectionNoHistory"}, at = @At("HEAD"), cancellable = true)
	private static void axiommcp$suppressClear(CallbackInfo ci) {
		if (AxiomHeadless.suppress("selection.clear")) {
			ci.cancel();
		}
	}
}
