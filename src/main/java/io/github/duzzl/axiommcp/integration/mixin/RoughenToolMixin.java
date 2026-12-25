package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.tools.Tool;
import com.moulberry.axiom.tools.roughen.RoughenTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Lets a headless session run the roughen tool's release step (its {@code render} branch after the mouse button is
 * let go) without user input: the tool is told it is not cancelled and the button is up.
 */
@Mixin(value = RoughenTool.class, remap = false)
public abstract class RoughenToolMixin {
	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;cancelUsing()Z"))
	private boolean axiommcp$cancelUsing() {
		return AxiomHeadless.cancelUsing("roughen");
	}

	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;isMouseDown(I)Z"))
	private boolean axiommcp$isMouseDown(int button) {
		return AxiomHeadless.isMouseDown("roughen", button);
	}
}
