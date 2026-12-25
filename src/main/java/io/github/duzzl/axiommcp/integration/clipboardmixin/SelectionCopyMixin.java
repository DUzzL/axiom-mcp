package io.github.duzzl.axiommcp.integration.clipboardmixin;

import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import io.github.duzzl.axiommcp.integration.CopyWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Observes Axiom's own copy ({@code Selection.callCopy}) without changing it: when the block data has arrived and
 * when the clipboard is filled. {@code copy} calls Axiom's copy and waits for these signals ({@link CopyWatch}).
 */
@Mixin(value = Selection.class, remap = false)
public abstract class SelectionCopyMixin {
	/** The callback that receives the copied blocks (null when the copy failed). Optional: without it a failed copy times out. */
	@Inject(method = "lambda$performCopyLikeAction$0", at = @At("HEAD"), require = 0)
	private static void axiommcp$copyResult(List<?> entities, boolean copyAir, boolean putInClipboard, boolean startPlacement, float yaw,
											BlockPos center, SelectionBuffer.CopyResult result, CallbackInfo info) {
		CopyWatch.onResult(center, result);
	}

	/** Runs after the clipboard is set (finalize returns), so the waiting copy sees the new clipboard. */
	@Inject(method = "finalizeCopyLikeAction", at = @At("RETURN"))
	private static void axiommcp$finalized(SelectionBuffer.CopyResult result, List<CompoundTag> entities, boolean includesAir,
										   boolean putInClipboard, boolean startPlacement, float yaw, BlockPos center, CallbackInfo info) {
		CopyWatch.onFinalized(center, result);
	}
}
