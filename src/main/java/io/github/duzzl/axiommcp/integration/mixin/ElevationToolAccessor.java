package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.collections.Position2dToFloatMap;
import com.moulberry.axiom.tools.HeightmapApplier;
import com.moulberry.axiom.tools.elevation.ElevationTool;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.awt.image.BufferedImage;

/** Elevation tool entry points for the headless driver. */
@Mixin(value = ElevationTool.class, remap = false)
public interface ElevationToolAccessor {
	@Accessor("heightmapApplier")
	HeightmapApplier axiommcp$heightmapApplier();

	/** One brush dab at (x, y, z); {@code accumulate} null means the tool's apply-once mode. */
	@Invoker("apply")
	void axiommcp$apply(ClientLevel level, int radius, int height, Position2dToFloatMap accumulate, int x, int y, int z);

	/** Loads a heightmap stamp image the way the tool's own image picker does. */
	@Invoker("setHeightmapImage")
	void axiommcp$setHeightmapImage(BufferedImage image);
}
