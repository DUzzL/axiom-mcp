package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.distort.DistortTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Distort tool state read by the headless driver: its path provider (to reach the pather) and its result region. */
@Mixin(value = DistortTool.class, remap = false)
public interface DistortToolAccessor {
	@Accessor("pathProvider")
	AsyncToolPathProvider axiommcp$pathProvider();

	@Accessor("blockRegion")
	ChunkedBlockRegion axiommcp$blockRegion();
}
