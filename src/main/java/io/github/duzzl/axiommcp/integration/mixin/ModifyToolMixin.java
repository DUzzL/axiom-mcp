package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.tools.modify.ModifyTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Gives the modify tool's array-rotate step a scripted pivot during a headless session. */
@Mixin(value = ModifyTool.class, remap = false)
public abstract class ModifyToolMixin {
	@Redirect(method = "rightClickArrayRotate", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;raycastBlock()Lcom/moulberry/axiom/RayCaster$RaycastResult;"))
	private RayCaster.RaycastResult axiommcp$raycast() {
		return AxiomHeadless.raycast("array_rotate");
	}
}
