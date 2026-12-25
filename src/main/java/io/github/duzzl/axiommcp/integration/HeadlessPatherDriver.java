package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.pather.async.AsyncToolPather;
import com.moulberry.axiom.pather.async.AsyncToolPatherCombined;
import com.moulberry.axiom.pather.async.AsyncToolPatherMinSDF;
import com.moulberry.axiom.pather.async.AsyncToolPatherUnique;
import io.github.duzzl.axiommcp.integration.mixin.AsyncToolPatherCombinedAccessor;
import io.github.duzzl.axiommcp.integration.mixin.AsyncToolPatherMinSdfAccessor;
import io.github.duzzl.axiommcp.integration.mixin.AsyncToolPatherUniqueAccessor;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Feeds an Axiom tool's pather the way Axiom's own path provider does (positions are accepted off the client thread,
 * the tool's per-position code runs in {@code update()} on the client thread), but in bounded slices: after each feed
 * round the pathers' output queues are drained here, split into chunks of at most {@value #CHUNK_POSITIONS} positions,
 * and handed back one chunk at a time inside short client-thread tasks of about {@value #SLICE_MILLIS} ms. Leaf pathers
 * are updated in Axiom's order (first before second of a combined pather), so later pathers see the complete output of
 * earlier ones for the same round.
 */
public final class HeadlessPatherDriver {
	static final int CHUNK_POSITIONS = 1024;
	static final long SLICE_MILLIS = 20;
	private static final int STEPS_PER_ROUND = 256;

	private final List<Leaf> leaves = new ArrayList<>();
	private final AsyncToolPather root;
	private long positions;

	/** A pather whose output queue we can reach, with chunks waiting to be processed. */
	private static final class Leaf {
		final AsyncToolPather pather;
		final ArrayBlockingQueue<long[]> longQueue;
		final ArrayBlockingQueue<int[]> intQueue;
		final ArrayDeque<Object> pending = new ArrayDeque<>();

		Leaf(AsyncToolPather pather) {
			this.pather = pather;
			if (pather instanceof AsyncToolPatherUnique && pather instanceof AsyncToolPatherUniqueAccessor unique) {
				this.longQueue = unique.axiommcp$outputPositions();
				this.intQueue = null;
			} else if (pather instanceof AsyncToolPatherMinSDF && pather instanceof AsyncToolPatherMinSdfAccessor sdf) {
				this.longQueue = null;
				this.intQueue = sdf.axiommcp$outputData();
			} else {
				throw AxiomHeadless.unavailable("terrain tool", "unknown pather type "
						+ pather.getClass().getName());
			}
		}

		/** Moves everything Axiom queued into {@link #pending}, split into small chunks; returns positions moved. */
		long collect() {
			long count = 0;
			if (longQueue != null) {
				long[] array;
				while ((array = longQueue.poll()) != null) {
					for (int start = 0; start < array.length; start += CHUNK_POSITIONS) {
						pending.add(Arrays.copyOfRange(array, start, Math.min(array.length, start + CHUNK_POSITIONS)));
					}
					count += array.length;
				}
			} else {
				int[] array;
				while ((array = intQueue.poll()) != null) {
					int step = CHUNK_POSITIONS * 4;
					for (int start = 0; start < array.length; start += step) {
						pending.add(Arrays.copyOfRange(array, start, Math.min(array.length, start + step)));
					}
					count += array.length / 4;
				}
			}
			return count;
		}

		/** Client thread: hands one chunk back to the pather and lets it run the tool's per-position code. */
		void processOne() {
			Object chunk = pending.poll();
			if (chunk == null) {
				return;
			}
			if (longQueue != null) {
				longQueue.add((long[]) chunk);
			} else {
				intQueue.add((int[]) chunk);
			}
			pather.update();
		}
	}

	public HeadlessPatherDriver(AsyncToolPather root) {
		this.root = root;
		flatten(root);
	}

	private void flatten(AsyncToolPather pather) {
		if (pather instanceof AsyncToolPatherCombined && pather instanceof AsyncToolPatherCombinedAccessor combined) {
			flatten(combined.axiommcp$one());
			flatten(combined.axiommcp$two());
		} else {
			leaves.add(new Leaf(pather));
		}
	}

	/** Positions handed to the tool so far (summed over all leaf pathers). */
	public long positions() {
		return positions;
	}

	/**
	 * Job thread: sweeps the pather's brush along {@code points} (one point = a single dab) and runs the tool's
	 * per-position code for every swept position in short client-thread slices inside {@code session}.
	 *
	 * @param maxPositions abort with an error once more positions than this were produced
	 * @param afterSlice   run on the client thread inside the session after every slice (the tool's own per-frame
	 *                     step, if it has one), or null
	 */
	public void drive(List<int[]> points, AxiomHeadless.Session session, long maxPositions, JobContext context,
					  double progressFrom, double progressTo, String label, Runnable afterSlice) throws Exception {
		TerrainCommon.PolylineFeeder feeder = new TerrainCommon.PolylineFeeder(root, points, false);
		boolean more = true;
		while (more) {
			if (context != null) {
				context.checkCancelled();
			}
			more = feeder.feed(STEPS_PER_ROUND);
			for (Leaf leaf : leaves) {
				positions += leaf.collect();
			}
			if (positions > maxPositions) {
				throw new InvalidSpecException("The brush sweep covers more than " + maxPositions + " positions; use a "
						+ "smaller brush or target, or split the work into several calls.");
			}
			processPending(session, context, progressFrom, progressTo, label, afterSlice);
		}
	}

	private void processPending(AxiomHeadless.Session session, JobContext context, double progressFrom,
								double progressTo, String label, Runnable afterSlice) throws Exception {
		for (Leaf leaf : leaves) {
			while (!leaf.pending.isEmpty()) {
				if (context != null) {
					context.checkCancelled();
					context.progress((progressFrom + progressTo) * 0.5, label + " (" + positions + " positions)");
				}
				ClientThread.call(() -> AxiomHeadless.run(session, () -> {
					AxiomBridge.requireWorldNow();
					long deadline = System.nanoTime() + SLICE_MILLIS * 1_000_000L;
					do {
						leaf.processOne();
					} while (!leaf.pending.isEmpty() && System.nanoTime() < deadline);
					if (afterSlice != null) {
						afterSlice.run();
					}
					return null;
				}), TerrainCommon.CLIENT_TIMEOUT);
			}
		}
	}

	/** Packs a point for {@link AsyncToolPather#acceptInitial}. */
	static long pack(int[] p) {
		return BlockPos.asLong(p[0], p[1], p[2]);
	}
}
