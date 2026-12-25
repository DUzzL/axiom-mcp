package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.sculpt_draw.SculptDrawTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Lets a headless session run the sculpt tool's per-frame stroke step ({@code render} with the button held) without a
 * render context: input queries are scripted and the preview drawing is skipped.
 */
@Mixin(value = SculptDrawTool.class, remap = false)
public abstract class SculptDrawToolMixin {
	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;cancelUsing()Z"))
	private boolean axiommcp$cancelUsing() {
		return AxiomHeadless.cancelUsing("sculpt");
	}

	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;isMouseDown(I)Z"))
	private boolean axiommcp$isMouseDown(int button) {
		return AxiomHeadless.isMouseDown("sculpt", button);
	}

	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/render/AxiomWorldRenderContext;nanos()J"))
	private long axiommcp$nanos(AxiomWorldRenderContext rc) {
		return AxiomHeadless.nanos("sculpt", rc);
	}

	@Redirect(method = "render", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;render(Lcom/moulberry/axiom/render/AxiomWorldRenderContext;Lnet/minecraft/world/phys/Vec3;FF)V"))
	private void axiommcp$renderBlocks(ChunkedBlockRegion region, AxiomWorldRenderContext rc, Vec3 offset, float a, float b) {
		if (!AxiomHeadless.skipRender("sculpt")) {
			region.render(rc, offset, a, b);
		}
	}

	@Redirect(method = "render", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/render/regions/ChunkedBooleanRegion;render(Lcom/moulberry/axiom/render/AxiomWorldRenderContext;Lnet/minecraft/world/phys/Vec3;I)V"))
	private void axiommcp$renderPositions(ChunkedBooleanRegion region, AxiomWorldRenderContext rc, Vec3 offset, int effects) {
		if (!AxiomHeadless.skipRender("sculpt")) {
			region.render(rc, offset, effects);
		}
	}
}
