package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.tools.elevation.ElevationTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Scripted inputs for the elevation tool: the stroke start comes from the session instead of a raycast, and the stamp
 * rotation comes from the session instead of the player's position relative to the dab.
 */
@Mixin(value = ElevationTool.class, remap = false)
public abstract class ElevationToolMixin {
	@Redirect(method = "callAction", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;raycastBlock(ZZZ)Lcom/moulberry/axiom/RayCaster$RaycastResult;"))
	private RayCaster.RaycastResult axiommcp$raycast(boolean includeSelection, boolean includeNonSolid, boolean includeFluids) {
		return AxiomHeadless.raycast("elevation", includeSelection, includeNonSolid, includeFluids);
	}

	@Redirect(method = "apply", at = @At(value = "INVOKE", target = "Ljava/lang/Math;atan2(DD)D"))
	private double axiommcp$angle(double y, double x) {
		AxiomHeadless.Session session = AxiomHeadless.active();
		if (session == null || session.angle == null) {
			return Math.atan2(y, x);
		}
		session.hit("elevation.angle");
		return session.angle;
	}
}
