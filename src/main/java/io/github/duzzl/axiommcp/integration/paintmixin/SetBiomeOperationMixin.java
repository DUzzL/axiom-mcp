package io.github.duzzl.axiommcp.integration.paintmixin;

import com.moulberry.axiom.operations.SetBiomeOperation;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.HistoryEntry;
import io.github.duzzl.axiommcp.integration.PaintCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While {@link PaintCapture} is capturing (only during our own call, on the client thread), the set-biome operation
 * hands its history entry to us instead of pushing it, so we push it with our description and wait for the server.
 * Otherwise (the user's own set-biome) the call goes through unchanged.
 */
@Mixin(value = SetBiomeOperation.class, remap = false)
public abstract class SetBiomeOperationMixin {
	@Redirect(method = {"setBiomeAABB", "setBiomeSet"}, at = @At(value = "INVOKE",
			target = "Lcom/moulberry/axiom/world_modification/Dispatcher;push(Lcom/moulberry/axiom/world_modification/HistoryEntry;)V"),
			require = 2)
	private static void axiommcp$capturePush(HistoryEntry<?> entry) {
		if (!PaintCapture.offer(entry)) {
			pushThrough(entry);
		}
	}

	@Unique
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void pushThrough(HistoryEntry entry) {
		Dispatcher.push(entry);
	}
}
