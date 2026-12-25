package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.operations.DistortSelection;
import com.moulberry.axiom.operations.DrainOperation;
import com.moulberry.axiom.operations.ExpandSelection;
import com.moulberry.axiom.operations.FillNearestOperation;
import com.moulberry.axiom.operations.HollowOperation;
import com.moulberry.axiom.operations.SimulateGravityOperation;
import com.moulberry.axiom.operations.UpdateBlocksOperation;
import com.moulberry.axiom.operations.WaterlogOperation;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.magic_select.MagicSelectionRangedTask;
import com.moulberry.axiom.tools.magic_select.MagicSelectionSurfaceTask;
import com.moulberry.axiom.tools.magic_select.MagicSelectionTask;
import com.moulberry.axiom.world_modification.Dispatcher;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.ReshapeCost;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Axiom's selection and the operations that work on it. The selection is global editor state shared with the user:
 * tools that are meant to change it ({@code select}, {@code modify_selection}) do so on purpose, every other use sets
 * a temporary selection and puts the user's one back ({@link #snapshot()} / {@link #restore}).
 *
 * <p>Selection changes made here never go into Axiom's undo history: Axiom records selection steps in the same
 * index space as block edits, which would make {@code undo} undo a selection step instead of the last edit. Any
 * selection steps Axiom recorded itself are dropped after a change.
 *
 * <p>All methods marked "client thread" must be called from there ({@link ClientThread}).
 */
public final class SelectionAdapter {
	private static final Duration CALL = Duration.ofSeconds(30);
	/** Positions visited per client-thread call. */
	private static final long BATCH = 262_144;

	private SelectionAdapter() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Snapshot

	/** A copy of the selection; {@code min == null} means empty, {@code set == null} a plain box. */
	public record Snapshot(BlockPos min, BlockPos max, PositionSet set) {
		public boolean empty() {
			return min == null;
		}
	}

	/** Client thread. */
	public static Snapshot snapshot() {
		SelectionBuffer buffer = Selection.getSelectionBuffer();
		if (buffer == null || buffer.isEmpty()) {
			return new Snapshot(null, null, null);
		}
		if (buffer instanceof SelectionBuffer.Set set && set.selectionRegion != null) {
			return new Snapshot(buffer.min(), buffer.max(), set.selectionRegion.copyPositionSet());
		}
		return new Snapshot(buffer.min(), buffer.max(), null);
	}

	/** Client thread: makes the selection what the snapshot saved. */
	public static void restore(Snapshot snapshot) {
		if (snapshot.empty()) {
			Selection.setBuffer(SelectionBuffer.EMPTY);
		} else if (snapshot.set() != null) {
			Selection.setBuffer(new SelectionBuffer.Set(new ChunkedBooleanRegion(snapshot.set().copy())));
		} else {
			Selection.setBuffer(new SelectionBuffer.AABB(snapshot.min(), snapshot.max()));
		}
		Dispatcher.clearActiveSelectionHistory();
	}

	/** Client thread: bounds and size of the selection, or null when nothing is selected. */
	public static JsonObject describe() {
		return AxiomState.selectionJson();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Select

	public enum Mode {
		SET, ADD, SUBTRACT, INTERSECT;

		public static Mode parse(String text) {
			return valueOf(text.toUpperCase(java.util.Locale.ROOT));
		}
	}

	/** One part to combine with the selection: a plain box ({@code set == null}) or a set of positions. */
	public record Part(BlockPos min, BlockPos max, PositionSet set) {
		public static Part box(Box box) {
			return new Part(new BlockPos(box.minX(), box.minY(), box.minZ()), new BlockPos(box.maxX(), box.maxY(), box.maxZ()), null);
		}

		public static Part set(PositionSet set) {
			return new Part(null, null, set);
		}

		public boolean isEmpty() {
			return set != null && set.isEmpty();
		}
	}

	/**
	 * Client thread: combines the selection with {@code part}. An empty part changes nothing, except that intersecting
	 * with nothing leaves nothing.
	 *
	 * @param maxVolume the largest box selection that may be turned into a set of positions, which add, subtract and
	 *                  intersect do for most combinations (the user may have selected a box of any size)
	 * @return true if the selection was changed
	 */
	public static boolean apply(Mode mode, Part part, long maxVolume) {
		SelectionBuffer current = Selection.getSelectionBuffer();
		if (part.isEmpty()) {
			if (mode != Mode.INTERSECT || current.isEmpty()) {
				return false;
			}
			clear();
			return true;
		}
		// Two boxes intersect to a box, without looking at positions.
		if (mode != Mode.SET && !(mode == Mode.INTERSECT && part.set() == null)) {
			requireCombinable(current, maxVolume);
		}
		SelectionBuffer next;
		if (part.set() == null) {
			next = switch (mode) {
				case SET -> new SelectionBuffer.AABB(part.min(), part.max());
				case ADD -> current.addAABB(part.min(), part.max(), false);
				case SUBTRACT -> current.subtractAABB(part.min(), part.max(), false);
				case INTERSECT -> current.intersectAABB(part.min(), part.max(), false);
			};
		} else {
			next = switch (mode) {
				case SET -> new SelectionBuffer.Set(new ChunkedBooleanRegion(part.set()));
				case ADD -> current.addSet(part.set(), false);
				case SUBTRACT -> current.subtractSet(part.set(), false);
				case INTERSECT -> current.intersectSet(part.set(), false);
			};
		}
		Selection.setBuffer(next);
		Dispatcher.clearActiveSelectionHistory();
		return true;
	}

	private static void requireCombinable(SelectionBuffer current, long maxVolume) {
		if (!(current instanceof SelectionBuffer.AABB) || current.isEmpty()) {
			return;
		}
		long volume = new Box(current.min().getX(), current.min().getY(), current.min().getZ(), current.max().getX(), current.max().getY(),
				current.max().getZ()).volume();
		if (volume > maxVolume) {
			throw new InvalidSpecException("The current selection is a box of " + volume + " positions. Combining it position by position "
					+ "would freeze the game, so at most " + maxVolume + " are allowed (limits.maxReadVolume); the selection was not changed. "
					+ "Select a smaller box first, or use mode set or intersect with one box.");
		}
	}

	/** Client thread. */
	public static void clear() {
		Selection.setBuffer(SelectionBuffer.EMPTY);
		Dispatcher.clearActiveSelectionHistory();
	}

	/**
	 * Collects the positions of a shape (optionally only where a mask is true) into a set, in client-thread batches.
	 * Positions in unloaded chunks cannot be tested against a mask and are skipped.
	 *
	 * @param shape          resolved target; must not be the live selection
	 * @param maskExpression Axiom mask expression or null
	 * @return the positions and how many mask tests were skipped because the chunk is not loaded
	 */
	public record Collected(PositionSet set, long skippedUnloaded) {
	}

	public static Collected collect(Shape shape, String maskExpression, JobContext context) throws Exception {
		PositionSet set = new PositionSet();
		long[] skipped = {0};
		AxiomMasks.Compiled[] mask = new AxiomMasks.Compiled[1];
		net.minecraft.world.level.Level[] pinned = new net.minecraft.world.level.Level[1];
		List<Box> parts = shape.bounds().split(BATCH);
		for (int index = 0; index < parts.size(); index++) {
			Box part = parts.get(index);
			if (context != null) {
				context.checkCancelled();
				context.progress(0.9 * index / parts.size(), "Selected " + set.count() + " positions");
			}
			ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				pinned[0] = WorldReader.pin(pinned[0], reader.level());
				if (maskExpression != null && mask[0] == null) {
					mask[0] = AxiomMasks.compile(maskExpression, reader.level());
				}
				int minY = Math.max(part.minY(), reader.minY());
				int maxY = Math.min(part.maxY(), reader.maxY());
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int z = part.minZ(); z <= part.maxZ(); z++) {
						boolean loaded = maskExpression == null || reader.isLoaded(x, z);
						for (int y = minY; y <= maxY; y++) {
							if (!shape.contains(x, y, z)) {
								continue;
							}
							if (maskExpression != null) {
								if (!loaded) {
									skipped[0]++;
									continue;
								}
								if (!mask[0].test(x, y, z)) {
									continue;
								}
							}
							set.add(x, y, z);
						}
					}
				}
				return null;
			}, CALL);
		}
		return new Collected(set, skipped[0]);
	}

	/** Client thread: refuses boxes that touch chunks the client has not loaded. */
	public static void requireLoaded(Box box) {
		WorldReader reader = WorldReader.current();
		for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
			for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
				if (reader.chunk(cx, cz) == null) {
					throw new InvalidSpecException("Part of the area is in chunks the client has not loaded (outside the render distance), "
							+ "so nothing was changed. Move the player closer (e.g. with /tp) or make the area smaller.");
				}
			}
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Magic select

	/** compare modes of Axiom's magic select. */
	public static int compareMode(String name) {
		return switch (name) {
			case "block" -> 0;
			case "state" -> 1;
			case "solid" -> 2;
			case "family" -> 3;
			case "non_air" -> 4;
			default -> throw new InvalidSpecException("compare must be one of block, state, solid, family, non_air");
		};
	}

	/** A prepared flood fill; {@link #run} may be called on any thread. */
	public interface Flood {
		/** @return the selected positions (possibly empty) */
		PositionSet run(int limit);
	}

	/**
	 * Client thread: prepares Axiom's magic select flood fill from {@code seed}. Constructing the task snapshots the
	 * level for background use, so {@link Flood#run} can run on a job thread.
	 */
	public static Flood prepareFlood(BlockPos seed, int compare, boolean surfaceOnly, int range, int propagationFlags, MaskElement mask) {
		WorldReader reader = WorldReader.current();
		if (reader.get(seed.getX(), seed.getY(), seed.getZ()) == null) {
			throw new InvalidSpecException("The seed position is in a chunk the client has not loaded.");
		}
		PositionSet out = new PositionSet();
		MagicSelectionTask task;
		if (range > 1) {
			task = new MagicSelectionRangedTask(out, reader.level(), seed, compare, mask, range, propagationFlags);
		} else if (surfaceOnly) {
			task = new MagicSelectionSurfaceTask(out, reader.level(), seed, compare, mask, propagationFlags);
		} else {
			task = new MagicSelectionTask(out, reader.level(), seed, compare, mask, propagationFlags);
		}
		return limit -> {
			task.fill(limit);
			return task.positionSet;
		};
	}

	public static int propagationFlags(boolean up, boolean down, boolean horizontal, boolean corners) {
		return (up ? MagicSelectionTask.PROPAGATION_FLAG_UP : 0) | (down ? MagicSelectionTask.PROPAGATION_FLAG_DOWN : 0)
				| (horizontal ? MagicSelectionTask.PROPAGATION_FLAG_HORIZONTAL : 0) | (corners ? MagicSelectionTask.PROPAGATION_FLAG_CORNERS : 0);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Modify

	/**
	 * Client thread: refuses to rework a selection whose bounding box (grown by {@code growth} blocks on every side) has
	 * more than {@code maxVolume} positions. The reshaping helpers of Axiom run in one go on the game thread.
	 */
	public static void requireWorkable(long maxVolume, int growth) {
		SelectionBuffer buffer = Selection.getSelectionBuffer();
		if (buffer == null || buffer.isEmpty()) {
			throw new InvalidSpecException("There is no selection. Use select first.");
		}
		// The product of three world-sized sides does not fit into a long.
		long volume = Box.saturatedProduct(Box.saturatedProduct((long) buffer.max().getX() - buffer.min().getX() + 1 + 2L * growth,
				(long) buffer.max().getY() - buffer.min().getY() + 1 + 2L * growth), (long) buffer.max().getZ() - buffer.min().getZ() + 1 + 2L * growth);
		if (volume > maxVolume) {
			throw new InvalidSpecException("The selection's bounding box has " + volume + " positions" + (growth > 0 ? " after growing" : "")
					+ "; reshaping runs on the game thread, so at most " + maxVolume + " are allowed (limits.maxReadVolume). "
					+ "Select a smaller area.");
		}
	}

	/** Client thread: Axiom's expand (negative amounts shrink). */
	public static void expand(int amount) {
		ExpandSelection.expand(amount);
		Dispatcher.clearActiveSelectionHistory();
	}

	public static void shrink(int amount) {
		ExpandSelection.shrink(amount);
		Dispatcher.clearActiveSelectionHistory();
	}

	public static void distort(float noiseRadius, float stddev) {
		DistortSelection.distort(noiseRadius, stddev);
		Dispatcher.clearActiveSelectionHistory();
	}

	public static void smooth(float stddev, float threshold) {
		DistortSelection.smooth(stddev, Math.max(0.01F, threshold));
		Dispatcher.clearActiveSelectionHistory();
	}

	public static void move(int dx, int dy, int dz) {
		Selection.move(dx, dy, dz, false);
		Dispatcher.clearActiveSelectionHistory();
	}

	/** Snapshot membership: inside the bounds and, for a set selection, in the set. */
	public static boolean contains(Snapshot snapshot, int x, int y, int z) {
		if (snapshot.empty() || x < snapshot.min().getX() || y < snapshot.min().getY() || z < snapshot.min().getZ()
				|| x > snapshot.max().getX() || y > snapshot.max().getY() || z > snapshot.max().getZ()) {
			return false;
		}
		return snapshot.set() == null || snapshot.set().contains(x, y, z);
	}

	private static Box bounds(Snapshot snapshot) {
		return new Box(snapshot.min().getX(), snapshot.min().getY(), snapshot.min().getZ(), snapshot.max().getX(), snapshot.max().getY(),
				snapshot.max().getZ());
	}

	private static long count(Snapshot snapshot) {
		return snapshot.set() == null ? bounds(snapshot).volume() : snapshot.set().count();
	}

	/** Client thread: refuses when the selection is no longer the one {@code snapshot} copied (the user changed it meanwhile). */
	public static void requireUnchanged(Snapshot snapshot) {
		SelectionBuffer buffer = Selection.getSelectionBuffer();
		boolean same = buffer != null && !buffer.isEmpty() && !snapshot.empty() && buffer.min().equals(snapshot.min())
				&& buffer.max().equals(snapshot.max()) && buffer.size() == count(snapshot);
		if (!same) {
			throw new InvalidSpecException("The selection changed while the request was being checked; nothing was changed. Run it again.");
		}
	}

	/**
	 * Estimated work of Axiom's expand/shrink by {@code radius} on the snapshot ({@link ReshapeCost}). Any thread: it only
	 * reads the snapshot copy. A set selection is scanned over its bounding box (bounded by {@link #requireWorkable}).
	 */
	public static long reshapeWork(Snapshot snapshot, int radius, JobContext context) {
		if (snapshot.empty()) {
			return 0;
		}
		Box box = bounds(snapshot);
		if (snapshot.set() == null) {
			return ReshapeCost.estimate(ReshapeCost.boxOpenFaces(box.sizeX(), box.sizeY(), box.sizeZ()), radius);
		}
		long[] byOpenFaces = new long[7];
		for (int x = box.minX(); x <= box.maxX(); x++) {
			if (context != null) {
				context.checkCancelled();
			}
			for (int z = box.minZ(); z <= box.maxZ(); z++) {
				for (int y = box.minY(); y <= box.maxY(); y++) {
					if (!snapshot.set().contains(x, y, z)) {
						continue;
					}
					int open = 0;
					open += contains(snapshot, x + 1, y, z) ? 0 : 1;
					open += contains(snapshot, x - 1, y, z) ? 0 : 1;
					open += contains(snapshot, x, y + 1, z) ? 0 : 1;
					open += contains(snapshot, x, y - 1, z) ? 0 : 1;
					open += contains(snapshot, x, y, z + 1) ? 0 : 1;
					open += contains(snapshot, x, y, z - 1) ? 0 : 1;
					byOpenFaces[open]++;
				}
			}
		}
		return ReshapeCost.estimate(byOpenFaces, radius);
	}

	/**
	 * Keeps only the selected positions where the mask is true. The mask is tested on a copy of the selection in
	 * client-thread batches (like {@link #collect}); the selection is replaced at the end, after checking that the user
	 * did not change it meanwhile.
	 *
	 * @return positions that were removed from the selection
	 */
	public static long applyMask(String expression, long maxVolume, JobContext context) throws Exception {
		Snapshot snapshot = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			requireWorkable(maxVolume, 0);
			return snapshot();
		}, CALL);
		PositionSet keep = new PositionSet();
		long[] unloaded = {0};
		AxiomMasks.Compiled[] mask = new AxiomMasks.Compiled[1];
		net.minecraft.world.level.Level[] pinned = new net.minecraft.world.level.Level[1];
		List<Box> parts = bounds(snapshot).split(BATCH);
		for (int index = 0; index < parts.size(); index++) {
			Box part = parts.get(index);
			if (context != null) {
				context.checkCancelled();
				context.progress(0.9 * index / parts.size(), "Tested " + index + "/" + parts.size() + " batches");
			}
			ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				pinned[0] = WorldReader.pin(pinned[0], reader.level());
				if (mask[0] == null) {
					mask[0] = AxiomMasks.compile(expression, reader.level());
				}
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int z = part.minZ(); z <= part.maxZ(); z++) {
						boolean loaded = reader.isLoaded(x, z);
						for (int y = part.minY(); y <= part.maxY(); y++) {
							if (!contains(snapshot, x, y, z)) {
								continue;
							}
							if (!loaded) {
								unloaded[0]++;
							} else if (mask[0].test(x, y, z)) {
								keep.add(x, y, z);
							}
						}
					}
				}
				return null;
			}, CALL);
		}
		if (unloaded[0] > 0) {
			throw new InvalidSpecException(unloaded[0] + " selected positions are in chunks the client has not loaded, so the mask cannot be "
					+ "tested there. Move the player closer; the selection was not changed.");
		}
		return ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			requireUnchanged(snapshot);
			long before = count(snapshot);
			if (keep.isEmpty()) {
				clear();
			} else {
				Selection.setBuffer(new SelectionBuffer.Set(new ChunkedBooleanRegion(keep)));
				Dispatcher.clearActiveSelectionHistory();
			}
			return before - keep.count();
		}, CALL);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Operations on the selection

	/** The operations {@code run_operation} offers. */
	public enum Operation {
		HOLLOW("hollow"), FILL_GAPS("fill_gaps"), FILL_UNREACHABLE("fill_unreachable"), FILL_NEAREST("fill_nearest"), DRAIN("drain"),
		WATERLOG("waterlog"), SIMULATE_GRAVITY("simulate_gravity"), UPDATE_BLOCKS("update_blocks");

		public final String id;

		Operation(String id) {
			this.id = id;
		}

		public static Operation parse(String id) {
			for (Operation operation : values()) {
				if (operation.id.equals(id)) {
					return operation;
				}
			}
			throw new InvalidSpecException("Unknown operation '" + id + "'");
		}

		public boolean needsBlock() {
			return this == FILL_GAPS || this == FILL_UNREACHABLE;
		}
	}

	/** Client thread: calls Axiom's operation on the current selection (which pushes its own history entry). */
	public static Callable<Object> operation(Operation operation, BlockState block, long maxVolume) {
		return () -> {
			SelectionBuffer buffer = Selection.getSelectionBuffer();
			if (buffer.isEmpty()) {
				throw new InvalidSpecException("There is no selection to run the operation on.");
			}
			Box bounds = new Box(buffer.min().getX(), buffer.min().getY(), buffer.min().getZ(), buffer.max().getX(), buffer.max().getY(),
					buffer.max().getZ());
			if (bounds.volume() > maxVolume) {
				throw new InvalidSpecException("The selection's bounding box has " + bounds.volume() + " positions; operations run on the "
						+ "game thread, so at most " + maxVolume + " are allowed (limits.maxReadVolume). Select a smaller area.");
			}
			requireLoaded(bounds);
			switch (operation) {
				case HOLLOW -> HollowOperation.hollow();
				case FILL_GAPS -> HollowOperation.fillGaps(block);
				case FILL_UNREACHABLE -> HollowOperation.fillUnreachable(block);
				case FILL_NEAREST -> FillNearestOperation.fillNearest();
				case DRAIN -> DrainOperation.drain();
				case WATERLOG -> WaterlogOperation.waterlog();
				case SIMULATE_GRAVITY -> SimulateGravityOperation.gravity();
				case UPDATE_BLOCKS -> UpdateBlocksOperation.updateBlocks();
			}
			return null;
		};
	}

	/**
	 * Runs an operation on {@code temporary} (a part to select for the duration of the call) or, when null, on the
	 * user's current selection. The user's selection is restored afterwards.
	 *
	 * <p>Axiom gives an operation's history entry the centre of the selection as its origin, so a delayed entry (one
	 * that waited for block entity data) is only taken as ours when its origin is that centre. drain, waterlog and
	 * update_blocks always push at once, so they do not wait at all when they push nothing.
	 *
	 * @return the change, or null when the operation created no history entry
	 */
	public static AxiomBridge.InternalPush runOperation(Operation operation, BlockState block, Part temporary, long maxVolume) throws Exception {
		Duration wait = switch (operation) {
			case DRAIN, WATERLOG, UPDATE_BLOCKS -> Duration.ZERO;
			default -> Duration.ofSeconds(8);
		};
		BlockPos[] center = new BlockPos[1];
		java.util.function.Predicate<com.moulberry.axiom.world_modification.HistoryEntry<?>> ours =
				entry -> center[0] != null && center[0].equals(entry.origin());
		if (temporary == null) {
			return AxiomBridge.pushInternally(() -> {
				center[0] = Selection.getSelectionBuffer().center();
				return operation(operation, block, maxVolume).call();
			}, wait, ours);
		}
		Snapshot[] saved = new Snapshot[1];
		try {
			return AxiomBridge.pushInternally(() -> {
				if (temporary.isEmpty()) {
					// Without this the operation would run on the user's own selection.
					throw new InvalidSpecException("The target contains no positions, so there is nothing to run " + operation.id + " on.");
				}
				saved[0] = snapshot();
				apply(Mode.SET, temporary, maxVolume);
				center[0] = Selection.getSelectionBuffer().center();
				return operation(operation, block, maxVolume).call();
			}, wait, ours);
		} finally {
			if (saved[0] != null) {
				ClientThread.run(() -> restore(saved[0]), CALL);
			}
		}
	}
}
