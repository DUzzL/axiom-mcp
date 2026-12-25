package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.tools.HeightmapApplier;
import com.moulberry.axiom.tools.slope.SlopeTool;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Slope tool entry points for the headless driver. */
@Mixin(value = SlopeTool.class, remap = false)
public interface SlopeToolAccessor {
	@Accessor("heightmapApplier")
	HeightmapApplier axiommcp$heightmapApplier();

	/** One brush dab at (x, y, z) towards the slope surface set up by the two right-clicks. */
	@Invoker("apply")
	void axiommcp$apply(ClientLevel level, int radius, int height, int x, int y, int z);
}
