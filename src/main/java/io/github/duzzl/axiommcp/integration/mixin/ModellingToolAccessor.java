package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.modelling.ModellingTool;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** The modelling tool's surface rasteriser (pure: points in, block region out). */
@Mixin(value = ModellingTool.class, remap = false)
public interface ModellingToolAccessor {
	@Invoker("calculate")
	static ChunkedBlockRegion axiommcp$calculate(int mode, List<List<BlockPos>> positions, BlockState block,
												 boolean visualizeMesh, int thickness) {
		throw new AssertionError("mixin invoker not applied");
	}
}
