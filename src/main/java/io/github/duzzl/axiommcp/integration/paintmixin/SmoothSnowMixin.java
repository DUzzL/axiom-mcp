package io.github.duzzl.axiommcp.integration.paintmixin;

import com.moulberry.axiom.operations.smooth.SmoothSnow;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import io.github.duzzl.axiommcp.integration.PaintCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While {@link PaintCapture} is capturing (only during our own call, on the client thread), smooth snow hands its
 * result to us instead of pushing it, so we can commit it with our options and description. Otherwise (the user's
 * own smooth snow) the call goes through unchanged.
 */
@Mixin(value = SmoothSnow.class, remap = false)
public abstract class SmoothSnowMixin {
	@Redirect(method = "doSmoothSnow", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/utils/RegionHelper;pushBlockRegionChange(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Ljava/lang/String;)V"))
	private static void axiommcp$capturePush(ChunkedBlockRegion region, String description) {
		if (!PaintCapture.offer(region)) {
			RegionHelper.pushBlockRegionChange(region, description);
		}
	}
}
