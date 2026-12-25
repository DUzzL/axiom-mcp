package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.smooth.SmoothTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Smooth tool state and its per-frame resolve step, for the headless driver. */
@Mixin(value = SmoothTool.class, remap = false)
public interface SmoothToolAccessor {
	@Accessor("pathProvider")
	AsyncToolPathProvider axiommcp$pathProvider();

	@Accessor("blockRegion")
	ChunkedBlockRegion axiommcp$getBlockRegion();

	@Invoker("updateFromNewSortedPositions")
	void axiommcp$updateFromNewSortedPositions();
}
