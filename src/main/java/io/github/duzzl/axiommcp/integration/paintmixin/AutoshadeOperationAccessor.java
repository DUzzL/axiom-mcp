package io.github.duzzl.axiommcp.integration.paintmixin;

import com.moulberry.axiom.operations.AutoshadeOperation;
import com.moulberry.axiom.operations.AutoshadeShading;
import com.moulberry.axiom.utils.BlockWithFloat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/**
 * Exposes Axiom's per-block autoshade computation so autoshade can run on any target (not only the user's selection)
 * through our edit engine, with our masks, limits and history description.
 */
@Mixin(value = AutoshadeOperation.class, remap = false)
public interface AutoshadeOperationAccessor {
	/** The shaded replacement for one block, or null when it is not a visible surface or would not change. */
	@Invoker("getShadedBlock")
	static BlockState axiommcp$getShadedBlock(Level level, int x, int y, int z, BlockPos.MutableBlockPos mutable,
											 boolean sunShade, boolean ambientShade, AutoshadeShading shading,
											 float globalIllumination, float dither, List<BlockWithFloat> customPalette,
											 float customPaletteTotal, int paletteFlags) {
		throw new AssertionError();
	}
}
