package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.editor.widgets.BrushWidget;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets an {@link AxiomHeadless} session hand a tool a brush shaped like the model's target region. */
@Mixin(value = BrushWidget.class, remap = false)
public abstract class BrushWidgetMixin {
	@Inject(method = "getBrushShape", at = @At("HEAD"), cancellable = true)
	private void axiommcp$brush(CallbackInfoReturnable<BrushShape> cir) {
		AxiomHeadless.Session session = AxiomHeadless.active();
		if (session != null && session.brush != null) {
			session.hit("brush");
			cir.setReturnValue(session.brush);
		}
	}

	@Inject(method = "createBrushShapeWithAdditional", at = @At("HEAD"), cancellable = true)
	private void axiommcp$expandedBrush(int extra, CallbackInfoReturnable<BrushShape> cir) {
		AxiomHeadless.Session session = AxiomHeadless.active();
		if (session != null && session.expandedBrush != null) {
			session.hit("brush.expanded");
			session.recordBrushExtra(extra);
			cir.setReturnValue(session.expandedBrush.apply(extra));
		}
	}
}
