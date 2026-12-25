package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.ToolPatherPoint;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.sculpt_draw.SculptDrawTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Sculpt tool state for the headless driver: its dab source and its two result regions (add and carve). */
@Mixin(value = SculptDrawTool.class, remap = false)
public interface SculptDrawToolAccessor {
	@Accessor("toolPather")
	void axiommcp$setToolPather(ToolPatherPoint pather);

	@Accessor("blockRegion")
	ChunkedBlockRegion axiommcp$blockRegion();

	@Accessor("removeRegion")
	ChunkedBooleanRegion axiommcp$removeRegion();
}
