package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.tools.slope.SlopeTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The slope tool's two right-clicks (first and second slope point) take scripted positions during a session. */
@Mixin(value = SlopeTool.class, remap = false)
public abstract class SlopeToolMixin {
	@Redirect(method = "callAction", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;raycastBlock(ZZZ)Lcom/moulberry/axiom/RayCaster$RaycastResult;"))
	private RayCaster.RaycastResult axiommcp$raycast(boolean includeSelection, boolean includeNonSolid, boolean includeFluids) {
		return AxiomHeadless.raycast("slope", includeSelection, includeNonSolid, includeFluids);
	}
}
