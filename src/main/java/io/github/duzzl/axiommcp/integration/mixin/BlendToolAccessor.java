package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.tools.blend.BlendTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Blend tool entry points for the headless driver (its two finishing passes push through the captured history). */
@Mixin(value = BlendTool.class, remap = false)
public interface BlendToolAccessor {
	@Accessor("pathProvider")
	AsyncToolPathProvider axiommcp$pathProvider();

	/** The seed setting is not part of the tool's saved settings, so it is set directly. */
	@Accessor("seed")
	int[] axiommcp$seed();

	@Invoker("applySpread")
	void axiommcp$applySpread();

	@Invoker("applyWarp")
	void axiommcp$applyWarp();
}
