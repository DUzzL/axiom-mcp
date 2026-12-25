package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.shatter.ShatterTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Shatter tool state read by the headless driver: its path provider and the positions it cracked open. */
@Mixin(value = ShatterTool.class, remap = false)
public interface ShatterToolAccessor {
	@Accessor("pathProvider")
	AsyncToolPathProvider axiommcp$pathProvider();

	@Accessor("removeRegion")
	ChunkedBooleanRegion axiommcp$removeRegion();
}
