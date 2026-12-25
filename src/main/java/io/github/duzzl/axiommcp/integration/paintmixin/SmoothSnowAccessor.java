package io.github.duzzl.axiommcp.integration.paintmixin;

import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.operations.smooth.SmoothSnow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Runs Axiom's smooth-snow pass on a box instead of the user's selection. */
@Mixin(value = SmoothSnow.class, remap = false)
public interface SmoothSnowAccessor {
	@Invoker("smoothSnow")
	static void axiommcp$smoothSnow(SelectionBuffer.AABB box) {
		throw new AssertionError();
	}
}
