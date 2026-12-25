package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.world_modification.HistoryEntry;

/**
 * A one-shot slot that takes what an Axiom operation would push to its history (a block region or a history entry),
 * while one of our calls is running it. Client thread only: the operation runs synchronously inside the capture.
 */
public final class PaintCapture {
	private static boolean active;
	private static Object captured;

	private PaintCapture() {
	}

	/**
	 * Runs {@code operation} and returns the block region it tried to push (null when it pushed nothing).
	 * {@code pushingMethod} of {@code target} is the Axiom method whose push our mixin redirects.
	 */
	static ChunkedBlockRegion captureRegion(Class<?> target, String pushingMethod, Runnable operation) {
		return capture(target, pushingMethod, operation) instanceof ChunkedBlockRegion region ? region : null;
	}

	/** Like {@link #captureRegion}, for an operation that pushes a history entry. */
	static HistoryEntry<?> captureEntry(Class<?> target, String pushingMethod, Runnable operation) {
		return capture(target, pushingMethod, operation) instanceof HistoryEntry<?> entry ? entry : null;
	}

	private static Object capture(Class<?> target, String pushingMethod, Runnable operation) {
		// Without the hook the operation would push the edit itself, past our limits, description and result.
		HookCheck.require(target, pushingMethod);
		if (active) {
			throw new IllegalStateException("capture already running");
		}
		active = true;
		captured = null;
		try {
			operation.run();
			return captured;
		} catch (AssertionError | IncompatibleClassChangeError e) {
			throw HookCheck.unsupported(e);
		} finally {
			active = false;
			captured = null;
		}
	}

	/** Called by our mixins instead of the push; false when nothing is capturing (then the push goes ahead). */
	public static boolean offer(Object pushed) {
		if (!active) {
			return false;
		}
		captured = pushed;
		return true;
	}
}
