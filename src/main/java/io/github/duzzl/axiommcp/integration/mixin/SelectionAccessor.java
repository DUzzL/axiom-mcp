package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Raw field access to {@code Selection.buffer} so terrain cores reading {@code MaskManager} can be isolated from the
 * user's active selection without calling {@code Selection.setBuffer} (which closes the previous buffer's GPU memory).
 */
@Mixin(value = Selection.class, remap = false)
public interface SelectionAccessor {
	@Accessor("buffer")
	static SelectionBuffer axiommcp$getBuffer() {
		throw new AssertionError();
	}

	@Accessor("buffer")
	static void axiommcp$setBuffer(SelectionBuffer buffer) {
		throw new AssertionError();
	}
}
