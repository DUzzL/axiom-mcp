package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.brush_shapes.CapsuleBrushShape;
import com.moulberry.axiom.brush_shapes.ConeBrushShape;
import com.moulberry.axiom.brush_shapes.CubeBrushShape;
import com.moulberry.axiom.brush_shapes.CylinderBrushShape;
import com.moulberry.axiom.brush_shapes.OctahedronBrushShape;
import com.moulberry.axiom.brush_shapes.SinglePointBrushShape;
import com.moulberry.axiom.brush_shapes.SphereBrushShape;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.funcinterfaces.IntIntIntFloatConsumer;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.mask.MaskManager;
import com.moulberry.axiom.pather.async.AsyncToolPather;
import com.moulberry.axiom.pather.async.AsyncToolPatherMinSDF;
import com.moulberry.axiom.pather.async.AsyncToolPatherUnique;
import com.moulberry.axiom.rasterization.Rasterization3D;
import com.moulberry.axiom.render.ChunkRenderOverrider;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.BlockHelper;
import com.moulberry.axiomclientapi.funcinterfaces.TriIntConsumer;
import io.github.duzzl.axiommcp.integration.mixin.MaskManagerAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SelectionAccessor;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.BrushSpec;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.PositionHash;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Shared terrain integration helpers: Axiom {@link BrushShape} construction, polyline pather sweeping, temporary
 * {@code MaskManager}/{@code Selection} neutralisation, {@code ChunkRenderOverrider} acquire/release, thread-safe
 * section snapshots, and the standard filter-and-commit pipeline through {@link AxiomBridge}.
 */
public final class TerrainCommon {
	static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(30);
	/** Candidates validated per client-thread task in {@link #filterAndCommit}. */
	private static final int FILTER_BATCH = 65_536;
	/** Selection positions tested per client-thread task in {@link #collectTarget}. */
	private static final long SELECTION_POSITIONS_PER_TASK = 262_144L;

	/** Carries a checked exception out of a region iteration callback. */
	private static final class BatchFailure extends RuntimeException {
		final Exception cause;

		BatchFailure(Exception cause) {
			super(cause.getMessage(), cause, false, false);
			this.cause = cause;
		}
	}

	@FunctionalInterface
	private interface IntIntConsumer {
		void accept(int a, int b);
	}
	private static final int SAMPLES = 16;
	private static final int SECTIONS_PER_BATCH = 32;
	private static final int MAX_STROKE_VOXELS = 4_000_000;
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState VOID_AIR = Blocks.VOID_AIR.defaultBlockState();

	private TerrainCommon() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Brush shapes & polyline pathing

	/** Builds Axiom's {@link BrushShape} from a {@link BrushSpec}, optionally expanded by {@code pad} blocks. */
	public static BrushShape toBrushShape(BrushSpec spec, int pad) {
		int r = Math.max(0, spec.radius() + pad);
		int h = Math.max(0, spec.height() + pad);
		if (r == 0 && (!spec.shape().hasHeight() || h == 0)) {
			return new SinglePointBrushShape();
		}
		return switch (spec.shape()) {
			case SPHERE -> SphereBrushShape.create(r);
			case CUBE -> CubeBrushShape.create(r);
			case OCTAHEDRON -> OctahedronBrushShape.create(r);
			case CYLINDER -> CylinderBrushShape.create(r, h);
			case ELLIPSOID -> SphereBrushShape.create(r, h, r);
			case CUBOID -> CubeBrushShape.create(r, h, r);
			case CAPSULE -> CapsuleBrushShape.create(r, h);
			case BICONE -> ConeBrushShape.create(r, h, spec.coneRounding(), spec.coneDirection().code());
		};
	}

	/**
	 * Feeds a polyline of integer points into any {@link AsyncToolPather} using 6-connected steps from
	 * {@link Rasterization3D#ddaSkipFrom}. Steps are handed to the pather as they are produced, in batches of at most
	 * {@value #FEED_BATCH}, and {@link AsyncToolPather#update()} drains the output after every batch, so neither the
	 * pather's 128-slot output queue nor a per-segment step list can grow with the distance between points.
	 */
	public static void feedPolyline(AsyncToolPather pather, List<int[]> points) {
		if (points.isEmpty()) {
			return;
		}
		PolylineFeeder feeder = new PolylineFeeder(pather, points);
		while (feeder.feed(Integer.MAX_VALUE)) {
			// feed everything
		}
	}

	private static final int FEED_BATCH = 32;
	private static final int MAX_SEGMENT_BLOCKS = 8;

	/**
	 * Incremental polyline feeder: each {@link #feed(int)} call hands at most a given number of DDA steps to the pather
	 * and drains it, so a caller can spread one stroke over several short client-thread tasks.
	 */
	public static final class PolylineFeeder {
		private final AsyncToolPather pather;
		private final List<int[]> points;
		private final long[] buffer = new long[FEED_BATCH];
		private int bufferSize;
		private boolean started;
		private int segment = 1;
		private BlockPos prev;
		private long stepsFed;

		private final boolean drain;

		/** A feeder that drains the pather after every batch (call it on the client thread). */
		public PolylineFeeder(AsyncToolPather pather, List<int[]> points) {
			this(pather, points, true);
		}

		/**
		 * @param drain call {@link AsyncToolPather#update()} after every batch; false when the caller drains the
		 *              output itself (off the client thread, see {@link HeadlessPatherDriver})
		 */
		public PolylineFeeder(AsyncToolPather pather, List<int[]> points, boolean drain) {
			this.pather = pather;
			this.points = subdivide(points, MAX_SEGMENT_BLOCKS);
			this.drain = drain;
		}

		/**
		 * Splits segments longer than {@code maxBlocks} (on the longest axis) into pieces, so {@link #feed(int)} can stop
		 * between pieces instead of only between the caller's control points.
		 */
		static List<int[]> subdivide(List<int[]> points, int maxBlocks) {
			List<int[]> out = new ArrayList<>(points.size());
			int[] previous = null;
			for (int[] p : points) {
				if (previous != null) {
					int span = Math.max(Math.abs(p[0] - previous[0]), Math.max(Math.abs(p[1] - previous[1]), Math.abs(p[2] - previous[2])));
					int pieces = (span + maxBlocks - 1) / maxBlocks;
					for (int i = 1; i < pieces; i++) {
						double t = (double) i / pieces;
						out.add(new int[]{
								(int) Math.round(previous[0] + (p[0] - previous[0]) * t),
								(int) Math.round(previous[1] + (p[1] - previous[1]) * t),
								(int) Math.round(previous[2] + (p[2] - previous[2]) * t)});
					}
				}
				out.add(p);
				previous = p;
			}
			return out;
		}

		/** Total DDA steps handed to the pather so far (including the initial position). */
		public long stepsFed() {
			return stepsFed;
		}

		/**
		 * Feeds the next segments, stopping after the segment during which at least {@code maxSteps} steps were fed.
		 *
		 * @return true while more segments remain
		 */
		public boolean feed(int maxSteps) {
			long target = stepsFed + Math.max(1, maxSteps);
			if (!started) {
				started = true;
				int[] first = points.getFirst();
				prev = new BlockPos(first[0], first[1], first[2]);
				pather.acceptInitial(prev.asLong());
				if (drain) {
					pather.update();
				}
				stepsFed++;
			}
			while (segment < points.size() && stepsFed < target) {
				int[] nextPt = points.get(segment++);
				BlockPos next = new BlockPos(nextPt[0], nextPt[1], nextPt[2]);
				if (next.equals(prev)) {
					continue;
				}
				Rasterization3D.ddaSkipFrom(prev, next, (x, y, z) -> {
					buffer[bufferSize++] = BlockPos.asLong(x, y, z);
					stepsFed++;
					if (bufferSize == FEED_BATCH) {
						flush();
					}
				});
				prev = next;
			}
			// Flush only when the buffer is full or at the end of the call: every flush is one entry in the pather's
			// 128-slot output queue, which nobody drains between flushes when drain is false.
			flush();
			if (drain) {
				pather.update();
			}
			return segment < points.size();
		}

		private void flush() {
			if (bufferSize == 0) {
				return;
			}
			pather.accept(java.util.Arrays.copyOf(buffer, bufferSize));
			if (drain) {
				pather.update();
			}
			bufferSize = 0;
		}
	}

	/** Sweeps a brush stroke through {@link AsyncToolPatherUnique}, visiting each unique voxel once. */
	public static void sweepStrokeUnique(TargetSpec.StrokeTarget stroke, int pad, TriIntConsumer consumer) {
		BrushShape shape = toBrushShape(stroke.brush(), pad);
		AsyncToolPatherUnique pather = new AsyncToolPatherUnique(shape, consumer);
		feedPolyline(pather, stroke.points());
	}

	/** Sweeps a brush stroke through {@link AsyncToolPatherMinSDF}, visiting voxels with their minimum SDF. */
	public static void sweepStrokeMinSdf(TargetSpec.StrokeTarget stroke, int pad, IntIntIntFloatConsumer consumer) {
		BrushShape shape = toBrushShape(stroke.brush(), pad);
		AsyncToolPatherMinSDF pather = new AsyncToolPatherMinSDF(shape, consumer);
		feedPolyline(pather, stroke.points());
	}

	/**
	 * Resolves a {@link TargetSpec.StrokeTarget} into a {@link Shape} backed by Axiom's {@link PositionSet}.
	 * Safe to call from any thread (pure geometry).
	 */
	public static Shape resolveStrokeShape(TargetSpec.StrokeTarget stroke) {
		PositionSet positions = new PositionSet();
		int[] minMax = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
				Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		long[] count = {0};
		sweepStrokeUnique(stroke, 0, (x, y, z) -> {
			if (positions.add(x, y, z)) {
				count[0]++;
				if (count[0] > MAX_STROKE_VOXELS) {
					throw new InvalidSpecException("Stroke covers more than " + MAX_STROKE_VOXELS
							+ " voxels; reduce brush radius or split the stroke.");
				}
				if (x < minMax[0]) minMax[0] = x;
				if (y < minMax[1]) minMax[1] = y;
				if (z < minMax[2]) minMax[2] = z;
				if (x > minMax[3]) minMax[3] = x;
				if (y > minMax[4]) minMax[4] = y;
				if (z > minMax[5]) minMax[5] = z;
			}
		});
		Box bounds;
		if (count[0] == 0) {
			int[] p = stroke.points().getFirst();
			bounds = new Box(p[0], p[1], p[2], p[0], p[1], p[2]);
		} else {
			bounds = new Box(minMax[0], minMax[1], minMax[2], minMax[3], minMax[4], minMax[5]);
		}
		String desc = stroke.describe();
		return new Shape() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				return positions.contains(x, y, z);
			}

			@Override
			public String describe() {
				return desc;
			}
		};
	}

	/**
	 * Collected voxel footprint of any {@link TargetSpec}, with optional normalized SDF values in {@code [0, 1]}
	 * (0 at center, 1 at boundary).
	 */
	public record TargetVoxels(PositionSet positions, Long2ObjectOpenHashMap<float[]> sdfChunks,
							   Box bounds, String description, long count) {
		/** Returns normalized SDF in [0, 1] at (x, y, z), or 0 if not stored. */
		public float sdf(int x, int y, int z) {
			if (sdfChunks == null) {
				return 0.0f;
			}
			float[] chunk = sdfChunks.get(BlockPos.asLong(x >> 4, y >> 4, z >> 4));
			if (chunk == null) {
				return 0.0f;
			}
			return chunk[(x & 15) | ((y & 15) << 4) | ((z & 15) << 8)];
		}
	}

	/**
	 * Collects all voxel positions (and optionally normalized SDFs) for any {@link TargetSpec}, enforcing a volume
	 * limit before enumeration. Selection targets are read on the client thread.
	 */
	public static TargetVoxels collectTarget(TargetSpec target, boolean withSdf, long maxVoxels) throws Exception {
		PositionSet positions = new PositionSet();
		Long2ObjectOpenHashMap<float[]> sdfChunks = withSdf ? new Long2ObjectOpenHashMap<>() : null;
		int[] minMax = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
				Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		long[] count = {0};

		if (target instanceof TargetSpec.StrokeTarget stroke) {
			if (withSdf) {
				sweepStrokeMinSdf(stroke, 0, (x, y, z, sdf) -> {
					if (positions.add(x, y, z)) {
						count[0]++;
						if (count[0] > maxVoxels) {
							throw new InvalidSpecException("Target covers more than " + maxVoxels
									+ " voxels; split it into smaller strokes.");
						}
						if (x < minMax[0]) minMax[0] = x;
						if (y < minMax[1]) minMax[1] = y;
						if (z < minMax[2]) minMax[2] = z;
						if (x > minMax[3]) minMax[3] = x;
						if (y > minMax[4]) minMax[4] = y;
						if (z > minMax[5]) minMax[5] = z;
					}
					long key = BlockPos.asLong(x >> 4, y >> 4, z >> 4);
					float[] chunk = sdfChunks.get(key);
					if (chunk == null) {
						chunk = new float[4096];
						java.util.Arrays.fill(chunk, 1.0f);
						sdfChunks.put(key, chunk);
					}
					int idx = (x & 15) | ((y & 15) << 4) | ((z & 15) << 8);
					if (sdf < chunk[idx]) {
						chunk[idx] = sdf;
					}
				});
			} else {
				sweepStrokeUnique(stroke, 0, (x, y, z) -> {
					if (positions.add(x, y, z)) {
						count[0]++;
						if (count[0] > maxVoxels) {
							throw new InvalidSpecException("Target covers more than " + maxVoxels
									+ " voxels; split it into smaller strokes.");
						}
						if (x < minMax[0]) minMax[0] = x;
						if (y < minMax[1]) minMax[1] = y;
						if (z < minMax[2]) minMax[2] = z;
						if (x > minMax[3]) minMax[3] = x;
						if (y > minMax[4]) minMax[4] = y;
						if (z > minMax[5]) minMax[5] = z;
					}
				});
			}
			Box bounds = count[0] == 0
					? stroke.approxBounds()
					: new Box(minMax[0], minMax[1], minMax[2], minMax[3], minMax[4], minMax[5]);
			return new TargetVoxels(positions, sdfChunks, bounds, stroke.describe(), count[0]);
		}

		// Non-stroke target (box, sphere, cylinder, selection)
		Shape shape = EditEngine.resolve(target);
		Box bounds = shape.bounds();
		if (bounds.volume() > maxVoxels * 4L) {
			throw new InvalidSpecException("Target bounding box has " + bounds.volume() + " positions; at most "
					+ (maxVoxels * 4L) + " are allowed per call. Split the target.");
		}
		IntIntConsumer collect = (fromX, toX) -> {
			double cx = (bounds.minX() + bounds.maxX()) * 0.5;
			double cy = (bounds.minY() + bounds.maxY()) * 0.5;
			double cz = (bounds.minZ() + bounds.maxZ()) * 0.5;
			double hx = Math.max(0.5, bounds.sizeX() * 0.5);
			double hy = Math.max(0.5, bounds.sizeY() * 0.5);
			double hz = Math.max(0.5, bounds.sizeZ() * 0.5);
			for (int x = fromX; x <= toX; x++) {
				for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
					for (int y = bounds.minY(); y <= bounds.maxY(); y++) {
						if (!shape.contains(x, y, z)) {
							continue;
						}
						positions.add(x, y, z);
						count[0]++;
						if (count[0] > maxVoxels) {
							throw new InvalidSpecException("Target covers more than " + maxVoxels + " voxels; split it.");
						}
						if (x < minMax[0]) minMax[0] = x;
						if (y < minMax[1]) minMax[1] = y;
						if (z < minMax[2]) minMax[2] = z;
						if (x > minMax[3]) minMax[3] = x;
						if (y > minMax[4]) minMax[4] = y;
						if (z > minMax[5]) minMax[5] = z;
						if (withSdf) {
							float sdf = analyticalSdf(target, x, y, z, cx, cy, cz, hx, hy, hz);
							long key = BlockPos.asLong(x >> 4, y >> 4, z >> 4);
							float[] chunk = sdfChunks.get(key);
							if (chunk == null) {
								chunk = new float[4096];
								sdfChunks.put(key, chunk);
							}
							chunk[(x & 15) | ((y & 15) << 4) | ((z & 15) << 8)] = sdf;
						}
					}
				}
			}
		};
		if (target.kind() == TargetSpec.Kind.SELECTION) {
			// The selection is game state: test it on the client thread, a bounded slab of x per task.
			long perX = Math.max(1L, (long) bounds.sizeY() * bounds.sizeZ());
			int slab = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, SELECTION_POSITIONS_PER_TASK / perX));
			for (int x = bounds.minX(); x <= bounds.maxX(); x += slab) {
				int fromX = x;
				int toX = (int) Math.min(bounds.maxX(), (long) x + slab - 1);
				ClientThread.run(() -> collect.accept(fromX, toX), CLIENT_TIMEOUT);
			}
		} else {
			collect.accept(bounds.minX(), bounds.maxX());
		}
		Box exact = count[0] == 0 ? bounds : new Box(minMax[0], minMax[1], minMax[2], minMax[3], minMax[4], minMax[5]);
		return new TargetVoxels(positions, sdfChunks, exact, shape.describe(), count[0]);
	}

	private static float analyticalSdf(TargetSpec target, int x, int y, int z,
									   double cx, double cy, double cz, double hx, double hy, double hz) {
		if (target instanceof TargetSpec.SphereTarget s) {
			double r = Math.max(0.5, s.radius());
			double dx = x - s.center()[0];
			double dy = y - s.center()[1];
			double dz = z - s.center()[2];
			return (float) Math.min(1.0, Math.sqrt(dx * dx + dy * dy + dz * dz) / r);
		}
		if (target instanceof TargetSpec.CylinderTarget c) {
			double r = Math.max(0.5, c.radius());
			double dx = x - c.center()[0];
			double dz = z - c.center()[2];
			double dr = Math.hypot(dx, dz) / r;
			double dy = Math.abs(y - cy) / hy;
			return (float) Math.min(1.0, Math.max(dr, dy));
		}
		double dx = Math.abs(x - cx) / hx;
		double dy = Math.abs(y - cy) / hy;
		double dz = Math.abs(z - cz) / hz;
		return (float) Math.min(1.0, Math.max(dx, Math.max(dy, dz)));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Mask neutralisation & ChunkRenderOverrider safety

	/**
	 * Client thread only: neutralises Axiom's global {@code MaskManager} and {@code Selection.buffer} (without closing
	 * the user's GPU selection buffers) for the duration of {@code action}, restoring them in {@code finally}.
	 */
	public static <T> T withNeutralMask(Callable<T> action) throws Exception {
		MaskElement prevMask = MaskManagerAccessor.axiommcp$getConfiguredMask();
		boolean prevLua = MaskManager.useLuaScript;
		SelectionBuffer prevSelection = SelectionAccessor.axiommcp$getBuffer();
		MaskManagerAccessor.axiommcp$setConfiguredMask(null);
		MaskManager.useLuaScript = false;
		SelectionAccessor.axiommcp$setBuffer(SelectionBuffer.EMPTY);
		try {
			return action.call();
		} finally {
			MaskManagerAccessor.axiommcp$setConfiguredMask(prevMask);
			MaskManager.useLuaScript = prevLua;
			SelectionAccessor.axiommcp$setBuffer(prevSelection);
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Thread-safe sparse section snapshot (allows heavy terrain cores to run off the client thread)

	/**
	 * Immutable snapshot of 16x16x16 world sections around a terrain edit, captured in bounded client-thread batches
	 * and queried lock-free from a job worker thread.
	 */
	public static final class SectionSnapshot {
		/** Shared read-only contents of every all-air section (never written). */
		private static final BlockState[] ALL_AIR_SECTION = filledWithAir();

		private static BlockState[] filledWithAir() {
			BlockState[] air = new BlockState[4096];
			java.util.Arrays.fill(air, AIR);
			return air;
		}

		private final Long2ObjectOpenHashMap<BlockState[]> sections;
		private final int minY;
		private final int maxY;

		private SectionSnapshot(Long2ObjectOpenHashMap<BlockState[]> sections, int minY, int maxY) {
			this.sections = sections;
			this.minY = minY;
			this.maxY = maxY;
		}

		public int minY() {
			return minY;
		}

		public int maxY() {
			return maxY;
		}

		public BlockState get(int x, int y, int z) {
			if (y < minY || y > maxY) {
				return VOID_AIR;
			}
			BlockState[] sec = sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
			if (sec == null) {
				// Reading past the captured padding is a bug in the caller; fail loudly instead of returning air.
				throw new IllegalStateException("World snapshot read at " + x + "," + y + "," + z
						+ " outside the captured sections");
			}
			return sec[(x & 15) | ((z & 15) << 4) | ((y & 15) << 8)];
		}

		/**
		 * Like {@link #get} but returns null instead of failing for a position in a section that was not captured
		 * (for callers that scan a whole box around a sparse target and ignore cells far from it).
		 */
		public BlockState getIfCaptured(int x, int y, int z) {
			if (y < minY || y > maxY) {
				return VOID_AIR;
			}
			BlockState[] sec = sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
			return sec == null ? null : sec[(x & 15) | ((z & 15) << 4) | ((y & 15) << 8)];
		}

		public boolean hasCollision(int x, int y, int z) {
			return BlockHelper.hasCollision(get(x, y, z));
		}

		public static SectionSnapshot captureAround(PositionSet positions, int pad, JobContext context) throws Exception {
			LongOpenHashSet needed = new LongOpenHashSet();
			int secPad = Math.max(1, (pad + 15) >> 4);
			for (long chunkKey : positions.chunkKeySet()) {
				int cx = BlockPos.getX(chunkKey);
				int cy = BlockPos.getY(chunkKey);
				int cz = BlockPos.getZ(chunkKey);
				for (int dx = -secPad; dx <= secPad; dx++) {
					for (int dy = -secPad; dy <= secPad; dy++) {
						for (int dz = -secPad; dz <= secPad; dz++) {
							needed.add(SectionPos.asLong(cx + dx, cy + dy, cz + dz));
						}
					}
				}
			}
			return captureSections(needed, context);
		}

		public static SectionSnapshot captureBox(Box box, int pad, JobContext context) throws Exception {
			LongOpenHashSet needed = new LongOpenHashSet();
			int minSx = (box.minX() - pad) >> 4;
			int maxSx = (box.maxX() + pad) >> 4;
			int minSy = (box.minY() - pad) >> 4;
			int maxSy = (box.maxY() + pad) >> 4;
			int minSz = (box.minZ() - pad) >> 4;
			int maxSz = (box.maxZ() + pad) >> 4;
			for (int sx = minSx; sx <= maxSx; sx++) {
				for (int sy = minSy; sy <= maxSy; sy++) {
					for (int sz = minSz; sz <= maxSz; sz++) {
						needed.add(SectionPos.asLong(sx, sy, sz));
					}
				}
			}
			return captureSections(needed, context);
		}

		private static SectionSnapshot captureSections(LongOpenHashSet needed, JobContext context) throws Exception {
			int[] boundsY = ClientThread.call(() -> {
				AxiomBridge.requireReadyNow();
				WorldReader r = WorldReader.current();
				return new int[]{r.minY(), r.maxY()};
			}, CLIENT_TIMEOUT);
			int minY = boundsY[0];
			int maxY = boundsY[1];
			int minSy = minY >> 4;
			int maxSy = maxY >> 4;

			LongArrayList valid = new LongArrayList(needed.size());
			LongIterator it = needed.iterator();
			while (it.hasNext()) {
				long key = it.nextLong();
				int sy = SectionPos.y(key);
				if (sy >= minSy && sy <= maxSy) {
					valid.add(key);
				}
			}

			Long2ObjectOpenHashMap<BlockState[]> sections = new Long2ObjectOpenHashMap<>(valid.size());
			int total = valid.size();
			for (int start = 0; start < total; start += SECTIONS_PER_BATCH) {
				if (context != null) {
					context.checkCancelled();
					context.progress(0.2 * start / Math.max(1, total), "Reading world snapshot (" + start + "/" + total + " sections)");
				}
				int end = Math.min(total, start + SECTIONS_PER_BATCH);
				int s0 = start;
				ClientThread.call(() -> {
					AxiomBridge.requireWorldNow();
					WorldReader reader = WorldReader.current();
					long unloaded = 0;
					for (int i = s0; i < end; i++) {
						long key = valid.getLong(i);
						int sx = SectionPos.x(key);
						int sy = SectionPos.y(key);
						int sz = SectionPos.z(key);
						LevelChunk chunk = reader.chunk(sx, sz);
						if (chunk == null) {
							unloaded++;
							continue;
						}
						LevelChunkSection section = chunk.getSection(reader.level().getSectionIndexFromSectionY(sy));
						if (section.hasOnlyAir()) {
							sections.put(key, ALL_AIR_SECTION);
							continue;
						}
						BlockState[] copy = new BlockState[4096];
						{
							for (int y = 0; y < 16; y++) {
								int yOff = y << 8;
								for (int z = 0; z < 16; z++) {
									int zOff = yOff | (z << 4);
									for (int x = 0; x < 16; x++) {
										copy[zOff | x] = section.getBlockState(x, y, z);
									}
								}
							}
						}
						sections.put(key, copy);
					}
					if (unloaded > 0) {
						throw new InvalidSpecException("Part of the target area is in chunks the client has not loaded "
								+ "(outside render distance), so nothing was changed. Move closer or shrink the target.");
					}
					return null;
				}, CLIENT_TIMEOUT);
			}
			return new SectionSnapshot(sections, minY, maxY);
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Standard filter + commit pipeline

	/**
	 * Filters a raw {@link ChunkedBlockRegion} against build height, loaded chunks, {@code keep_existing},
	 * {@code replace_only}, explicit {@code mask}, no-ops, and {@code maxBlocks}, then commits via
	 * {@link AxiomBridge#commit} (or returns dry-run / zero-change report) and merges optional {@code extra} metadata.
	 */
	public static JsonObject filterAndCommit(ChunkedBlockRegion raw, EditEngine.Options options, String description,
											 int maxBlocks, JobContext context, JsonObject extra) throws Exception {
		AxiomBridge.requireReady();
		if (raw == null || raw.isEmpty()) {
			return mergeExtra(emptyResult(0, 0), extra);
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.85, "Validating " + raw.count() + " candidate changes");
		}
		record Filtered(ChunkedBlockRegion region, List<AxiomBridge.Sample> samples,
						long candidates, long outsideHeight, long unloaded, long changed) {
		}
		// Candidates are handed to the client thread in batches, so no single task reads the whole region.
		ChunkedBlockRegion out = new ChunkedBlockRegion();
		List<AxiomBridge.Sample> samples = new ArrayList<>();
		long[] counts = new long[4]; // candidates, unloaded, outsideHeight, changed
		Object[] boundLevel = new Object[1];
		AxiomMasks.Compiled[] compiledMask = new AxiomMasks.Compiled[1];
		long[] positions = new long[FILTER_BATCH];
		BlockState[] states = new BlockState[FILTER_BATCH];
		int[] fill = {0};
		Callable<Void> flush = () -> {
			int n = fill[0];
			fill[0] = 0;
			if (n == 0) {
				return null;
			}
			if (context != null) {
				context.checkCancelled();
			}
			ClientThread.call(() -> {
				AxiomBridge.requireReadyNow();
				WorldReader reader = WorldReader.current();
				if (boundLevel[0] == null) {
					boundLevel[0] = reader.level();
					compiledMask[0] = options.mask() != null ? AxiomMasks.compile(options.mask(), reader.level()) : null;
				} else if (boundLevel[0] != reader.level()) {
					throw new InvalidSpecException("The world changed while the edit was being validated. Nothing was changed.");
				}
				int minY = reader.minY();
				int maxY = reader.maxY();
				for (int k = 0; k < n; k++) {
					long packed = positions[k];
					int x = BlockPos.getX(packed);
					int y = BlockPos.getY(packed);
					int z = BlockPos.getZ(packed);
					BlockState next = states[k];
					states[k] = null;
					counts[0]++;
					if (y < minY || y > maxY) {
						counts[2]++;
						continue;
					}
					BlockState existing = reader.get(x, y, z);
					if (existing == null) {
						counts[1]++;
						continue;
					}
					if (options.keepExisting() && !existing.isAir()) {
						continue;
					}
					if (options.replaceOnly() && existing.isAir()) {
						continue;
					}
					if (compiledMask[0] != null && !compiledMask[0].test(x, y, z)) {
						continue;
					}
					next = options.fill(x, y, z, existing, next);
					if (next == null || next == existing) {
						continue;
					}
					counts[3]++;
					if (counts[3] > maxBlocks) {
						throw new InvalidSpecException("The edit would change more than " + maxBlocks
								+ " blocks (limits.maxBlocksPerEdit). Split it into smaller parts.");
					}
					out.addBlock(x, y, z, next);
					sample(samples, counts[3], x, y, z, existing, next);
				}
				return null;
			}, CLIENT_TIMEOUT);
			return null;
		};
		try {
			raw.forEachEntry((x, y, z, next) -> {
				positions[fill[0]] = BlockPos.asLong(x, y, z);
				states[fill[0]] = next;
				if (++fill[0] == FILTER_BATCH) {
					try {
						flush.call();
					} catch (Exception e) {
						throw new BatchFailure(e);
					}
				}
			});
			flush.call();
		} catch (BatchFailure failure) {
			throw failure.cause;
		}
		Filtered filtered = new Filtered(out, samples, counts[0], counts[2], counts[1], counts[3]);

		if (filtered.unloaded() > 0) {
			throw new InvalidSpecException(filtered.unloaded() + " of the edit positions are in chunks the client has not loaded "
					+ "(outside render distance), so nothing was changed. Move closer or make the target smaller.");
		}
		JsonObject result;
		if (filtered.changed() == 0) {
			result = emptyResult(filtered.candidates(), filtered.outsideHeight());
		} else if (options.dryRun()) {
			result = new JsonObject();
			result.addProperty("dry_run", true);
			result.addProperty("would_change_blocks", filtered.changed());
			result.add("bounds", new Box(
					filtered.region().min().getX(), filtered.region().min().getY(), filtered.region().min().getZ(),
					filtered.region().max().getX(), filtered.region().max().getY(), filtered.region().max().getZ()).toJson());
			result.addProperty("candidate_positions", filtered.candidates());
			if (filtered.outsideHeight() > 0) {
				result.addProperty("outside_build_height", filtered.outsideHeight());
			}
		} else {
			if (context != null) {
				context.progress(0.92, "Committing " + filtered.changed() + " blocks to Axiom");
			}
			result = AxiomBridge.commit(filtered.region(), options.describe(description), options.keepExisting(),
					filtered.samples(), options.updateBlocks()).toJson();
			if (options.updateBlocks()) {
				result.addProperty("block_updates", "requested");
			}
			result.addProperty("candidate_positions", filtered.candidates());
			if (filtered.outsideHeight() > 0) {
				result.addProperty("outside_build_height", filtered.outsideHeight());
			}
		}
		return mergeExtra(result, extra);
	}

	private static JsonObject emptyResult(long candidates, long outsideHeight) {
		JsonObject result = new JsonObject();
		result.addProperty("changed_blocks", 0);
		result.addProperty("note", "Nothing to change: every candidate position already has the requested block or was filtered "
				+ "out by the options. No history entry was created.");
		result.addProperty("candidate_positions", candidates);
		if (outsideHeight > 0) {
			result.addProperty("outside_build_height", outsideHeight);
		}
		return result;
	}

	private static JsonObject mergeExtra(JsonObject result, JsonObject extra) {
		if (extra != null) {
			for (Map.Entry<String, JsonElement> entry : extra.entrySet()) {
				if (!result.has(entry.getKey())) {
					result.add(entry.getKey(), entry.getValue());
				}
			}
		}
		return result;
	}

	private static void sample(List<AxiomBridge.Sample> samples, long seen, int x, int y, int z, BlockState before, BlockState after) {
		AxiomBridge.Sample sample = new AxiomBridge.Sample(x, y, z, before, after);
		if (samples.size() < SAMPLES) {
			samples.add(sample);
			return;
		}
		long slot = Math.floorMod(PositionHash.hash(x, y, z, seen), seen);
		if (slot < SAMPLES) {
			samples.set((int) slot, sample);
		}
	}
}
