package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.clipboard.SelectionBuffer;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import net.minecraft.core.BlockPos;

import java.util.concurrent.CompletableFuture;

/**
 * Completion signals of one Axiom copy started by {@code copy} (fed by the clipboard mixin). Axiom's copy runs
 * asynchronously and reports nothing back, so the hooks tell us when its block data arrived (or failed) and when it
 * put the result into the clipboard. Only the copy we armed is followed, recognised by the centre of the temporary
 * selection it copies; a copy the user starts meanwhile is ignored.
 */
public final class CopyWatch {
	private static volatile Armed armed;

	private CopyWatch() {
	}

	/** One armed copy; {@link #done} completes with Axiom's copy result once the clipboard holds it. */
	static final class Armed {
		final BlockPos center;
		final CompletableFuture<SelectionBuffer.CopyResult> done = new CompletableFuture<>();

		Armed(BlockPos center) {
			this.center = center;
		}
	}

	static Armed arm(BlockPos center) {
		Armed next = new Armed(center);
		armed = next;
		return next;
	}

	static void disarm(Armed which) {
		if (armed == which) {
			armed = null;
		}
	}

	private static Armed matching(BlockPos center) {
		Armed current = armed;
		return current != null && current.center.equals(center) ? current : null;
	}

	/** Mixin hook: Axiom's block data for a copy arrived ({@code result} null when the request failed). */
	public static void onResult(BlockPos center, SelectionBuffer.CopyResult result) {
		Armed current = matching(center);
		if (current == null) {
			return;
		}
		if (result == null) {
			current.done.completeExceptionally(new InvalidSpecException("Axiom could not read the area (the chunk data request failed). "
					+ "Move closer and retry."));
		} else if (result.chunkedBlockRegion().isEmpty()) {
			current.done.completeExceptionally(new InvalidSpecException("Nothing to copy: the target contains only air. Pass "
					+ "include_air:true to copy empty space as well. The clipboard was not changed."));
		}
	}

	/** Mixin hook: Axiom finished a copy and the clipboard holds its result. */
	public static void onFinalized(BlockPos center, SelectionBuffer.CopyResult result) {
		Armed current = matching(center);
		if (current != null) {
			current.done.complete(result);
		}
	}
}
