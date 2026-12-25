package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.tools.path.PathTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Gives the path tool's rasterisers a fixed marker block instead of the user's active block during a headless session
 * (the palette is applied to the result afterwards).
 */
@Mixin(value = PathTool.class, remap = false)
public abstract class PathToolMixin {
	@Redirect(method = {"rasterizeBresenham", "rasterizeSinglePoint", "rasterizeNonBresenham"}, at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;getActiveBlock()Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState axiommcp$activeBlock() {
		return AxiomHeadless.activeBlock("path");
	}
}
