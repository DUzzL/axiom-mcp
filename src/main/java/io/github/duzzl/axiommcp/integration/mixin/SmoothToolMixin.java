package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.tools.smooth.SmoothTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Gives the smooth tool's stroke start (its right-click handler) a scripted start position during a session. */
@Mixin(value = SmoothTool.class, remap = false)
public abstract class SmoothToolMixin {
	@Redirect(method = "callAction", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;raycastBlock()Lcom/moulberry/axiom/RayCaster$RaycastResult;"))
	private RayCaster.RaycastResult axiommcp$raycast() {
		return AxiomHeadless.raycast("smooth");
	}
}
