package io.github.duzzl.axiommcp.integration.clipboardmixin;

import com.moulberry.axiom.clipboard.Placement;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Calls Axiom's own rule for whether a pasted solid block replaces the block that is already there. */
@Mixin(value = Placement.class, remap = false)
public interface PlacementInvoker {
	@Invoker("shouldReplaceExisting")
	static boolean axiommcp$shouldReplaceExisting(boolean keepExisting, boolean prioritizeFullBlocks, BlockState existing, BlockState paste) {
		throw new AssertionError();
	}
}
