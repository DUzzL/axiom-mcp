package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.tools.rock.RockTool;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Lets a headless session run the rock tool's release step without user input, and gives it a fixed marker block
 * instead of the user's active block (the palette is applied to the result afterwards).
 */
@Mixin(value = RockTool.class, remap = false)
public abstract class RockToolMixin {
	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;cancelUsing()Z"))
	private boolean axiommcp$cancelUsing() {
		return AxiomHeadless.cancelUsing("rock");
	}

	@Redirect(method = "render", at = @At(value = "INVOKE", target = "Lcom/moulberry/axiom/tools/Tool;isMouseDown(I)Z"))
	private boolean axiommcp$isMouseDown(int button) {
		return AxiomHeadless.isMouseDown("rock", button);
	}

	@Redirect(method = {"render", "createPatherTask"}, at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/tools/Tool;getActiveBlock()Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState axiommcp$activeBlock() {
		return AxiomHeadless.activeBlock("rock");
	}
}
