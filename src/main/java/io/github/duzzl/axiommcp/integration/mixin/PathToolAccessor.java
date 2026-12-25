package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.path.PathTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Path tool result region and its rasterisation step, for the headless path driver. */
@Mixin(value = PathTool.class, remap = false)
public interface PathToolAccessor {
	@Accessor("chunkedBlockRegion")
	ChunkedBlockRegion axiommcp$chunkedBlockRegion();

	@Invoker("recalculate")
	void axiommcp$recalculate();
}
