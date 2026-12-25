package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.block_maps.HDVoxelMap;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The stairs-and-slabs downsizer picks its block family from the active block; during a headless session it gets the
 * session's marker block instead (the palette's families are applied to the result afterwards).
 */
@Mixin(value = HDVoxelMap.class, remap = false)
public abstract class HDVoxelMapMixin {
	@Redirect(method = "downsizePathTool", at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;getActiveBlock()Lnet/minecraft/world/level/block/state/BlockState;"))
	private static BlockState axiommcp$activeBlock() {
		return AxiomHeadless.activeBlock("path.downsize");
	}
}
