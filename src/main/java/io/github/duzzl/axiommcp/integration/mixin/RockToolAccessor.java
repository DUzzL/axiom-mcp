package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.tools.rock.RockTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Rock tool state for the headless driver. */
@Mixin(value = RockTool.class, remap = false)
public interface RockToolAccessor {
	@Accessor("pathProvider")
	AsyncToolPathProvider axiommcp$pathProvider();

	/** Not part of the tool's saved settings, so it is set directly. */
	@Accessor("extendToGround")
	void axiommcp$setExtendToGround(boolean extendToGround);
}
