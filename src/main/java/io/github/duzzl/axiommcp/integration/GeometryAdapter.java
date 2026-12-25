package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.block_maps.HDVoxelMap;
import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.brush_shapes.CubeBrushShape;
import com.moulberry.axiom.brush_shapes.CylinderBrushShape;
import com.moulberry.axiom.brush_shapes.FlatDiskBrushShape;
import com.moulberry.axiom.brush_shapes.OctahedronBrushShape;
import com.moulberry.axiom.brush_shapes.SphereBrushShape;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.pather.async.AsyncToolPatherUnique;
import com.moulberry.axiom.rasterization.DiskRasterization;
import com.moulberry.axiom.rasterization.PlaneRasterization;
import com.moulberry.axiom.rasterization.Rasterization3D;
import com.moulberry.axiom.rasterization.RegularPolygonRasterization;
import com.moulberry.axiom.rasterization.SpiralRasterization;
import com.moulberry.axiom.rasterization.SuperellipseRasterization;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.modify.ModifyRevolve;
import com.moulberry.axiom.tools.modify.ModifyTool;
import com.moulberry.axiom.tools.modify.ModifyTwist;
import com.moulberry.axiom.tools.path.PathTool;
import com.moulberry.axiom.tools.path.PointConfig;
import com.moulberry.axiom.tools.shape.ShapeCalculation;
import com.moulberry.axiom.tools.text.TextDrawing;
import io.github.duzzl.axiommcp.geometry.GroundColumns;
import io.github.duzzl.axiommcp.geometry.PathMath;
import io.github.duzzl.axiommcp.geometry.RotationSpec;
import io.github.duzzl.axiommcp.geometry.ShapeKind;
import io.github.duzzl.axiommcp.geometry.SurfaceMath;
import io.github.duzzl.axiommcp.integration.mixin.ModellingToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.ModifyToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.PathToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SelectionAccessor;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.PolylineLimits;
import io.github.duzzl.axiommcp.world.SafePaths;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.joml.Quaternionf;
import org.joml.Vector3i;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Integration adapter for geometry tools (shapes, paths, surfaces, lines, text, revolve, twist, array).
 * All Axiom geometry classes are accessed only from here.
 */
public final class GeometryAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(60);
	private static final List<String> FONT_EXTENSIONS = List.of(".ttf");
	/** Font files larger than this are refused before they are read. */
	private static final long MAX_FONT_BYTES = 32L << 20;
	private static final int CHUNKS_PER_BATCH = 16; // 16 * 4096 = 65,536 max positions per client batch
	/** Marker block for Axiom's path rasterisers; every marker in the result gets the palette's block. */
	private static final BlockState PATH_MARKER = net.minecraft.world.level.block.Blocks.BEDROCK.defaultBlockState();
	/** Marker block for the stairs-and-slabs path mode (needs a block with stairs and slabs). */
	private static final BlockState PATH_STAIRS_MARKER = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
	/** Placements Axiom's revolve may produce in its one client-thread step. */
	private static final double REVOLVE_MAX_WORK = 1_000_000.0;
	/** Source positions array rotate may read (Axiom's rotate runs in one client-thread step). */
	private static final long MAX_ROTATE_SOURCE_POSITIONS = 200_000;
	/** Source blocks times copies array rotate may produce in that one step. */
	private static final long MAX_ROTATE_WORK = 400_000;

	private GeometryAdapter() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared region helpers

	private record ChunkSlice(int baseX, int baseY, int baseZ, BlockState[] states) {
	}

	/** Wraps a {@link ChunkedBlockRegion} (optionally shifted by an offset) as an {@link EditEngine.Source}. */
	static EditEngine.Source regionSource(ChunkedBlockRegion region, int offsetX, int offsetY, int offsetZ) {
		if (region == null || region.isEmpty()) {
			return emptySource();
		}
		List<ChunkSlice> slices = new ArrayList<>();
		region.forEachChunk((cx, cy, cz, states) -> slices.add(new ChunkSlice(cx * 16 + offsetX, cy * 16 + offsetY, cz * 16 + offsetZ, states)));
		BlockPos min = region.min();
		BlockPos max = region.max();
		Box bounds = new Box(min.getX() + offsetX, min.getY() + offsetY, min.getZ() + offsetZ,
				max.getX() + offsetX, max.getY() + offsetY, max.getZ() + offsetZ);
		int batches = (slices.size() + CHUNKS_PER_BATCH - 1) / CHUNKS_PER_BATCH;
		return new EditEngine.Source() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public int batchCount() {
				return batches;
			}

			@Override
			public void visit(int batch, EditEngine.PositionConsumer consumer) {
				int start = batch * CHUNKS_PER_BATCH;
				int end = Math.min(slices.size(), start + CHUNKS_PER_BATCH);
				for (int i = start; i < end; i++) {
					ChunkSlice slice = slices.get(i);
					BlockState[] states = slice.states();
					int bx = slice.baseX();
					int by = slice.baseY();
					int bz = slice.baseZ();
					int idx = 0;
					for (int z = 0; z < 16; z++) {
						for (int y = 0; y < 16; y++) {
							for (int x = 0; x < 16; x++) {
								if (states[idx++] != null) {
									consumer.accept(bx + x, by + y, bz + z);
								}
							}
						}
					}
				}
			}
		};
	}

	private static EditEngine.Source emptySource() {
		Box zero = new Box(0, 0, 0, 0, 0, 0);
		return new EditEngine.Source() {
			@Override
			public Box bounds() {
				return zero;
			}

			@Override
			public int batchCount() {
				return 0;
			}

			@Override
			public void visit(int batch, EditEngine.PositionConsumer consumer) {
			}
		};
	}

	/**
	 * Commits a rasterized {@link ChunkedBlockRegion} through {@link EditEngine}. If {@code paletteOverride} is
	 * non-null, each occupied position gets its block from the palette instead of the placeholder stored in the region.
	 */
	static JsonObject commitRegion(ChunkedBlockRegion region, int offsetX, int offsetY, int offsetZ,
								   Palette<BlockState> paletteOverride, EditEngine.Options options, String description,
								   int maxBlocks, JobContext context) throws Exception {
		if (region != null && region.count() > maxBlocks * 2L) {
			throw new InvalidSpecException("The geometry produced " + region.count() + " blocks, which exceeds limits.maxBlocksPerEdit ("
					+ maxBlocks + "). Make it smaller or split it into parts.");
		}
		EditEngine.Source source = regionSource(region, offsetX, offsetY, offsetZ);
		EditEngine.BlockFunction fn = paletteOverride != null
				? (x, y, z, existing, reader) -> paletteOverride.pick(x, y, z)
				: (x, y, z, existing, reader) -> region.getBlockStateOrNull(x - offsetX, y - offsetY, z - offsetZ);
		return EditEngine.run(source, fn, options, description, maxBlocks, context);
	}

	/** World positions probed per client-thread task by extend_to_ground (a few milliseconds of block reads). */
	private static final int GROUND_READS_PER_TASK = 32_768;

	/**
	 * extend_to_ground for a rasterised region: the column logic is
	 * {@link GroundColumns} (lowest non-air block of each column, copied straight down over replaceable blocks, at most
	 * {@link GroundColumns#MAX_DEPTH} per column). The world is probed on the client thread in tasks of
	 * {@link #GROUND_READS_PER_TASK} positions with a cancellation check in between; the additions are written into the
	 * region after the scan. With {@code convertTopStairsAndSlabs} a column whose lowest block is a top-half stair or a
	 * top slab and that gets at least one block below it becomes {@code fullForStairs}, as do the added blocks.
	 * The region may grow to at most twice {@code maxBlocks} blocks (the bound {@link #commitRegion} applies).
	 */
	static void extendToGround(ChunkedBlockRegion region, boolean convertTopStairsAndSlabs, BlockState fullForStairs,
							   int maxBlocks, JobContext context) throws Exception {
		if (region == null || region.isEmpty()) {
			return;
		}
		it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap lowest = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
		region.forEachEntry((x, y, z, state) -> {
			if (state != null && !state.isAir()) {
				GroundColumns.offer(lowest, x, y, z);
			}
		});
		GroundColumns columns = new GroundColumns(lowest, Integer.MIN_VALUE, region.count(), maxBlocks * 2L, maxBlocks);
		Level[] pinned = new Level[1];
		boolean done = false;
		while (!done) {
			if (context != null) {
				context.checkCancelled();
				context.progress(Math.min(0.5, 0.5 * columns.progress()), "Finding the ground below " + columns.columns() + " columns");
			}
			done = ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				pinned[0] = WorldReader.pin(pinned[0], reader.level());
				int bottom = reader.minY();
				return columns.scan(new GroundColumns.Ground() {
					@Override
					public boolean isLoaded(int x, int z) {
						return reader.isLoaded(x, z);
					}

					@Override
					public boolean isReplaceable(int x, int y, int z) {
						if (y < bottom) {
							return false;
						}
						BlockState state = reader.get(x, y, z);
						return state != null && state.canBeReplaced();
					}
				}, GROUND_READS_PER_TASK);
			}, CLIENT_TIMEOUT);
		}
		for (int i = 0; i < columns.columns(); i++) {
			int added = columns.depth(i);
			if (added == 0) {
				continue;
			}
			int x = columns.x(i);
			int z = columns.z(i);
			int base = columns.lowest(i);
			BlockState fill = region.getBlockStateOrNull(x, base, z);
			if (convertTopStairsAndSlabs && fullForStairs != null && isTopStairOrSlab(fill)) {
				fill = fullForStairs;
				region.addBlock(x, base, z, fullForStairs);
			}
			for (int y = base - added; y < base; y++) {
				region.addBlock(x, y, z, fill);
			}
		}
	}

	/** A stair with its half at the top, or a top slab. */
	private static boolean isTopStairOrSlab(BlockState state) {
		if (state == null) {
			return false;
		}
		if (state.getBlock() instanceof StairBlock && state.hasProperty(StairBlock.HALF)) {
			return state.getValue(StairBlock.HALF) == Half.TOP;
		}
		if (state.getBlock() instanceof SlabBlock && state.hasProperty(SlabBlock.TYPE)) {
			return state.getValue(SlabBlock.TYPE) == SlabType.TOP;
		}
		return false;
	}

	private static Quaternionf toQuaternion(RotationSpec rotation) {
		return new Quaternionf(rotation.x(), rotation.y(), rotation.z(), rotation.w());
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 1. place_shape

	public record ShapeParams(
			ShapeKind kind,
			int[] center,
			float sizeX, float sizeY, float sizeZ,
			RotationSpec rotation,
			boolean hollow,
			boolean centerEvenDiameters,
			float cutoff,
			int metaballRange,
			boolean pivotFromBase,
			boolean extendToGround,
			float exponent,
			float ringH, float ringV,
			float capHeight,
			float thickness,
			float coneRounding,
			int polygonSides,
			float loops,
			Palette<BlockState> palette
	) {
	}

	public static JsonObject placeShape(ShapeParams params, EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		params.kind().checkLimits(params.sizeX(), params.sizeY(), params.sizeZ(), params.ringH(), params.ringV(),
				params.thickness(), params.hollow(), params.metaballRange(), maxBlocks);
		AxiomBridge.requireReady();
		if (context != null) {
			context.checkCancelled();
			context.progress(0.1, "Rasterizing " + params.kind().id);
		}
		BlockState placeholder = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
		Quaternionf quat = toQuaternion(params.rotation());
		ChunkedBlockRegion region;
		if (params.kind().isPlane()) {
			// Plane rasterizers are pure and take the center directly (ShapeCalculation ignores targetPosition for planes).
			region = rasterizePlane(params, quat, placeholder);
		} else {
			ShapeCalculation calc = new ShapeCalculation();
			calc.shapeCategory = 0;
			calc.shapeType = params.kind().type;
			calc.targetPosition = new BlockPos(params.center()[0], params.center()[1], params.center()[2]);
			calc.centerEvenDiameters = params.centerEvenDiameters();
			calc.hollow = params.hollow();
			calc.metaballRange = params.metaballRange();
			calc.cutoffAmount = params.cutoff();
			calc.pivotFromBase = params.pivotFromBase();
			calc.blockState = placeholder;
			calc.rotationQuaternion = quat;
			calc.sizeX = params.sizeX();
			calc.sizeY = params.sizeY();
			calc.sizeZ = params.sizeZ();
			calc.ringH = params.ringH();
			calc.ringV = params.ringV();
			calc.exponent = params.exponent();
			calc.capHeight = params.capHeight();
			calc.thickness = params.thickness();
			calc.coneRounding = params.coneRounding();
			calc.polygonSides = params.polygonSides();
			calc.loops = params.loops();
			if (params.metaballRange() > 0) {
				// Metaball variants read Minecraft.getInstance().level via TerrainDistanceField.
				region = ClientThread.call(() -> {
					AxiomBridge.requireWorldNow();
					return calc.calculate();
				}, CLIENT_TIMEOUT);
			} else {
				// Pure solid rasterization runs off the client thread.
				region = calc.calculate();
			}
		}
		if (params.extendToGround()) {
			extendToGround(region, false, null, maxBlocks, context);
		}
		String desc = "shape " + params.kind().id
				+ " " + formatDim(params.sizeX()) + "x" + formatDim(params.kind().isPlane() ? 1f : params.sizeY()) + "x" + formatDim(params.sizeZ())
				+ " " + params.palette().describe(Blocks::id);
		return commitRegion(region, 0, 0, 0, params.palette(), options, desc, maxBlocks, context);
	}

	private static ChunkedBlockRegion rasterizePlane(ShapeParams p, Quaternionf quat, BlockState placeholder) {
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		Vector3i center = new Vector3i(p.center()[0], p.center()[1], p.center()[2]);
		switch (p.kind()) {
			case DISK -> DiskRasterization.disk(center, p.sizeX(), p.sizeZ(), p.hollow(), p.centerEvenDiameters(), quat,
					(x, y, z) -> region.addBlock(x, y, z, placeholder));
			case PLANE -> PlaneRasterization.plane(center, p.sizeX(), p.sizeZ(), p.hollow(), p.centerEvenDiameters(), quat,
					(x, y, z) -> region.addBlock(x, y, z, placeholder));
			case POLYGON -> RegularPolygonRasterization.regularPolygon(center, p.sizeX(), p.sizeZ(), p.hollow(), p.centerEvenDiameters(),
					p.polygonSides(), quat, (x, y, z) -> region.addBlock(x, y, z, placeholder));
			case SUPERELLIPSE -> SuperellipseRasterization.superellipse(center, p.sizeX(), p.sizeZ(), p.hollow(), p.centerEvenDiameters(),
					p.exponent(), quat, (x, y, z) -> region.addBlock(x, y, z, placeholder));
			case SPIRAL -> SpiralRasterization.archimedean(center, p.sizeX(), p.sizeZ(), p.centerEvenDiameters(),
					p.loops(), quat, (x, y, z) -> region.addBlock(x, y, z, placeholder));
			default -> throw new IllegalStateException("Not a plane shape: " + p.kind());
		}
		return region;
	}

	private static String formatDim(float v) {
		return v == Math.rint(v) ? Integer.toString((int) v) : Float.toString(v);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 2. draw_path

	public record PathPointSpec(
			int[] pos,
			BlockState blockOverride,
			Float radiusOverride,
			PathMath.Easing easing,
			PathMath.EasingType easingType,
			float rollDegrees
	) {
	}

	public record PathParams(
			List<PathPointSpec> points,
			PathMath.Curve curve,
			PathMath.Profile profile,
			Palette<BlockState> palette,
			float radius,
			float endRadius,
			int depth,
			boolean looped,
			double slackPercent,
			boolean inverted,
			boolean stairsAndSlabs,
			boolean extendToGround,
			long seed
	) {
	}

	/**
	 * Draws a path with Axiom's {@code PathTool}: a fresh {@code PathTool} gets the control points and settings
	 * through its public {@code restore}, its private rasteriser runs once, and its result region is committed through
	 * {@link EditEngine}. The rasterisers place a marker block instead of the user's active block; every marker then
	 * gets the palette's block.
	 */
	public static JsonObject drawPath(PathParams params, EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		int pointCount = params.points().size();
		if (pointCount == 0) {
			throw new InvalidSpecException("points must contain at least 1 control point");
		}
		boolean useStairsAndSlabs = params.stairsAndSlabs() && params.profile() != PathMath.Profile.CLIPBOARD;
		Palette<HDVoxelMap.HDVoxelBaseBlocks> hdPalette = null;
		if (useStairsAndSlabs) {
			if (params.palette() == null) {
				throw new InvalidSpecException("stairs_and_slabs requires a palette block with matching stairs and slabs (e.g. stone_bricks, oak_planks).");
			}
			hdPalette = params.palette().map(state -> {
				HDVoxelMap.HDVoxelBaseBlocks associated = HDVoxelMap.getAssociatedBlocks(state.getBlock());
				if (associated == null) {
					throw new InvalidSpecException("Block '" + Blocks.id(state) + "' has no matching stair and slab family for stairs_and_slabs. "
							+ "Use a full block with stairs and slabs (e.g. stone, stone_bricks, cobblestone, oak_planks, spruce_planks, sandstone) "
							+ "or set stairs_and_slabs: false.");
				}
				return associated;
			});
		}

		long clipboardBlocks = 0;
		if (params.profile() == PathMath.Profile.CLIPBOARD) {
			if (pointCount < 2) {
				throw new InvalidSpecException("profile \"clipboard\" needs at least 2 control points.");
			}
			clipboardBlocks = ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				if (Clipboard.INSTANCE.isEmpty()) {
					throw new InvalidSpecException("The Axiom clipboard is empty; profile \"clipboard\" sweeps the clipboard as a cross-section. "
							+ "Copy a cross-section to the clipboard first, or choose profile \"round\", \"flat\", or \"spike\".");
				}
				ClipboardObject obj = Clipboard.INSTANCE.getClipboard();
				if (obj == null || obj.blockRegion() == null || obj.blockRegion().isEmpty()) {
					throw new InvalidSpecException("The Axiom clipboard contains no blocks.");
				}
				return (long) obj.blockRegion().count();
			}, CLIENT_TIMEOUT);
		}

		// Pre-rasterization volume estimate, refused before Axiom allocates anything.
		int radius = Math.round(params.radius());
		int endRadius = Math.round(params.endRadius());
		int maxRadius = Math.max(radius, params.profile() == PathMath.Profile.SPIKE ? endRadius : 0);
		List<int[]> rawPositions = new ArrayList<>(pointCount);
		for (PathPointSpec pt : params.points()) {
			rawPositions.add(pt.pos());
			if (pt.radiusOverride() != null && params.profile() != PathMath.Profile.SPIKE) {
				maxRadius = Math.max(maxRadius, Math.round(pt.radiusOverride()));
			}
		}
		PolylineLimits.check(rawPositions, "points");
		boolean effectiveLoop = pointCount >= 3 && params.looped();
		long estimated = PathMath.estimateBlocks(rawPositions, params.curve(), params.profile(), effectiveLoop,
				params.slackPercent(), maxRadius, params.depth(), (int) Math.min(Integer.MAX_VALUE, clipboardBlocks), useStairsAndSlabs);
		if (estimated > maxBlocks * 3L) {
			throw new InvalidSpecException("Estimated path volume (~" + estimated + " blocks) exceeds limits.maxBlocksPerEdit ("
					+ maxBlocks + "). Reduce radius, shorten the path, or split it into segments.");
		}

		BlockState marker = useStairsAndSlabs ? PATH_STAIRS_MARKER : PATH_MARKER;
		List<BlockPos> positions = new ArrayList<>(pointCount);
		List<PointConfig> configs = new ArrayList<>(pointCount);
		for (PathPointSpec pt : params.points()) {
			positions.add(new BlockPos(pt.pos()[0], pt.pos()[1], pt.pos()[2]));
			BlockState block = pt.blockOverride() != null ? pt.blockOverride() : marker;
			int pointRadius = pt.radiusOverride() != null ? Math.round(pt.radiusOverride()) : radius;
			configs.add(new PointConfig(pt.blockOverride() != null, pt.radiusOverride() != null,
					(CustomBlockState) (Object) block, pointRadius, pt.easing().ordinal(), pt.easingType().ordinal(),
					pt.rollDegrees()));
		}
		int shape = switch (params.profile()) {
			case ROUND -> 0;
			case FLAT -> 1;
			case CLIPBOARD -> 2;
			case SPIKE -> 3;
		};
		int slack = (int) Math.round(params.slackPercent());

		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Rasterizing " + params.curve().id + " path with Axiom's path tool");
		}
		AxiomHeadless.Session session = new AxiomHeadless.Session("draw_path");
		session.activeBlock = marker;
		ChunkedBlockRegion raw = ClientThread.call(() -> AxiomHeadless.run(session, () -> {
			AxiomBridge.requireWorldNow();
			PathTool tool = new PathTool();
			if (!(tool instanceof PathToolAccessor accessor)) {
				throw AxiomHeadless.unavailable("draw_path", "path tool accessor missing");
			}
			try {
				tool.restore(positions, configs, params.curve().ordinal(), params.looped(), useStairsAndSlabs, shape,
						radius, endRadius, params.depth(), params.inverted(), slack, false, false);
				accessor.axiommcp$recalculate();
				ChunkedBlockRegion out = new ChunkedBlockRegion();
				accessor.axiommcp$chunkedBlockRegion().forEachEntry(out::addBlock);
				return out;
			} finally {
				tool.reset();
			}
		}), CLIENT_TIMEOUT);
		boolean usesMarker = params.profile() != PathMath.Profile.CLIPBOARD
				&& params.points().stream().anyMatch(pt -> pt.blockOverride() == null);
		if (usesMarker && !raw.isEmpty()) {
			session.requireHits(useStairsAndSlabs ? "path.downsize.activeBlock" : "path.activeBlock");
		}

		// Give every marker the palette's block (stairs and slabs: the palette family's matching part).
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		Palette<BlockState> palette = params.palette();
		Palette<HDVoxelMap.HDVoxelBaseBlocks> targetHd = hdPalette;
		raw.forEachEntry((x, y, z, state) -> {
			BlockState out = state;
			if (useStairsAndSlabs) {
				Block block = state.getBlock();
				HDVoxelMap.HDVoxelBaseBlocks target = targetHd.pick(x, y, z);
				if (block == net.minecraft.world.level.block.Blocks.STONE_STAIRS) {
					out = Blocks.copyProperties(state, target.stair().defaultBlockState());
				} else if (block == net.minecraft.world.level.block.Blocks.STONE_SLAB) {
					out = Blocks.copyProperties(state, target.slab().defaultBlockState());
				} else if (state == PATH_STAIRS_MARKER) {
					out = target.full().defaultBlockState();
				}
			} else if (state == PATH_MARKER && palette != null) {
				out = palette.pick(x, y, z);
			}
			region.addBlock(x, y, z, out);
		});

		if (params.extendToGround()) {
			BlockState fullForStairs = useStairsAndSlabs && hdPalette != null
					? hdPalette.entries().getFirst().block().full().defaultBlockState()
					: null;
			extendToGround(region, useStairsAndSlabs, fullForStairs, maxBlocks, context);
		}

		String desc = "path " + params.curve().id + " " + params.profile().id + " (" + pointCount + " pts)"
				+ (params.palette() != null ? " " + params.palette().describe(Blocks::id) : "");
		return commitRegion(region, 0, 0, 0, null, options, desc, maxBlocks, context);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// draw_surface

	public record SurfaceParams(
			SurfaceMath.Mode mode,
			List<List<int[]>> grid,
			List<int[]> points,
			int thickness,
			boolean extendToGround,
			Palette<BlockState> palette,
			EditEngine.Options options,
			String description
	) {
	}

	public static JsonObject drawSurface(SurfaceParams params, int maxBlocks, JobContext context) throws Exception {
		if (params.thickness() < 1 || params.thickness() > SurfaceMath.MAX_THICKNESS) {
			throw new InvalidSpecException("thickness must be between 1 and " + SurfaceMath.MAX_THICKNESS);
		}
		if (params.palette() == null || params.palette().entries().isEmpty()) {
			throw new InvalidSpecException("block or palette is required for draw_surface");
		}

		long estimated;
		if (params.mode().requiresGrid) {
			if (params.grid() == null) {
				throw new InvalidSpecException("grid is required for surface mode '" + params.mode().id + "'");
			}
			SurfaceMath.validateGrid(params.grid());
			PolylineLimits.checkSpan(params.grid().stream().flatMap(List::stream).toList(), "grid");
			estimated = SurfaceMath.estimateGridBlocks(params.grid(), params.thickness());
		} else {
			if (params.points() == null) {
				throw new InvalidSpecException("points is required for surface mode '" + params.mode().id + "'");
			}
			if (params.thickness() > 1) {
				throw new InvalidSpecException("thickness above 1 works only for the grid modes flat, catmull_rom and bezier "
						+ "(Axiom's modelling tool draws hull, smart_surface and triangle modes one block thick).");
			}
			Box bounds = SurfaceMath.validatePoints(params.points());
			PolylineLimits.checkSpan(params.points(), "points");
			estimated = SurfaceMath.estimatePointsBlocks(params.points(), params.mode(), bounds, params.thickness());
		}

		if (estimated > maxBlocks * 2L) {
			throw new InvalidSpecException("Surface '" + params.mode().id + "' is estimated at ~" + estimated
					+ " blocks, which exceeds limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Reduce the span, lower thickness, or split the surface into patches.");
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Rasterizing " + params.mode().id + " surface");
		}

		// Axiom's modelling tool rasterises the surface (its pure static calculate step; no game state is read, so it
		// runs on the job thread). Mode indices follow the tool: flat, catmull_rom, bezier, hull, smart surface,
		// triangle strip, triangle fan, which is the order of SurfaceMath.Mode.
		BlockState placeholder = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
		List<List<BlockPos>> positions = new ArrayList<>();
		if (params.mode().requiresGrid) {
			for (List<int[]> row : params.grid()) {
				List<BlockPos> posRow = new ArrayList<>(row.size());
				for (int[] p : row) {
					posRow.add(new BlockPos(p[0], p[1], p[2]));
				}
				positions.add(posRow);
			}
		} else {
			positions.add(List.of(toBlockPosArray(params.points())));
		}
		// Axiom's modelling tool calculates the surface.
		ChunkedBlockRegion calculated;
		try {
			calculated = ModellingToolAccessor.axiommcp$calculate(params.mode().ordinal(), positions, placeholder, false,
					params.thickness());
		} catch (AssertionError | IncompatibleClassChangeError e) {
			throw AxiomHeadless.unavailable("draw_surface", "modelling tool invoker missing");
		}
		ChunkedBlockRegion region = calculated != null ? calculated : new ChunkedBlockRegion();

		if (params.extendToGround()) {
			extendToGround(region, false, null, maxBlocks, context);
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.5, "Applying " + params.mode().id + " surface");
		}
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "draw_surface (" + params.mode().id + ")";
		return commitRegion(region, 0, 0, 0, params.palette(), params.options(), desc, maxBlocks, context);
	}

	private static BlockPos[] toBlockPosArray(List<int[]> points) {
		BlockPos[] arr = new BlockPos[points.size()];
		for (int i = 0; i < points.size(); i++) {
			int[] p = points.get(i);
			arr[i] = new BlockPos(p[0], p[1], p[2]);
		}
		return arr;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// draw_line

	public enum LineMode {
		BRESENHAM("bresenham"),
		DDA("dda"),
		TRIANGLES("triangles"),
		TRIANGLE_STRIP("triangle_strip"),
		TRIANGLE_FAN("triangle_fan");

		public final String id;

		LineMode(String id) {
			this.id = id;
		}

		public static LineMode parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return BRESENHAM;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (LineMode m : values()) {
				if (m.id.equals(key)) {
					return m;
				}
			}
			throw new InvalidSpecException("Unknown line mode '" + raw
					+ "'. Valid: bresenham, dda, triangles, triangle_strip, triangle_fan.");
		}
	}

	public enum LineBrushShape {
		SPHERE("sphere"),
		CUBE("cube"),
		CYLINDER("cylinder"),
		OCTAHEDRON("octahedron"),
		DISK("disk");

		public final String id;

		LineBrushShape(String id) {
			this.id = id;
		}

		public static LineBrushShape parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return SPHERE;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (LineBrushShape s : values()) {
				if (s.id.equals(key)) {
					return s;
				}
			}
			throw new InvalidSpecException("Unknown brush_shape '" + raw
					+ "'. Valid: sphere, cube, cylinder, octahedron, disk.");
		}
	}

	public record LineParams(
			List<int[]> points,
			LineMode mode,
			boolean closed,
			LineBrushShape brushShape,
			int radius,
			int height,
			Palette<BlockState> palette,
			EditEngine.Options options,
			String description
	) {
	}

	public static JsonObject drawLine(LineParams params, int maxBlocks, JobContext context) throws Exception {
		List<int[]> pts = params.points();
		if (pts == null || pts.size() < 2) {
			throw new InvalidSpecException("points must contain at least 2 positions");
		}
		if (pts.size() > 1024) {
			throw new InvalidSpecException("points cannot exceed 1024 positions");
		}
		if (params.radius() < 0 || params.radius() > 32) {
			throw new InvalidSpecException("radius must be between 0 and 32");
		}
		if (params.height() < 0 || params.height() > 32) {
			throw new InvalidSpecException("height must be between 0 and 32");
		}
		if (params.palette() == null || params.palette().entries().isEmpty()) {
			throw new InvalidSpecException("block or palette is required for draw_line");
		}
		if (params.mode() == LineMode.TRIANGLES) {
			if (pts.size() < 3 || pts.size() % 3 != 0) {
				throw new InvalidSpecException("mode 'triangles' requires a multiple of 3 points (at least 3)");
			}
		} else if ((params.mode() == LineMode.TRIANGLE_STRIP || params.mode() == LineMode.TRIANGLE_FAN) && pts.size() < 3) {
			throw new InvalidSpecException("mode '" + params.mode().id + "' requires at least 3 points");
		}

		// Everything below is checked before rasterizing: the rasterisers run to the end and keep every block in memory.
		PolylineLimits.checkSpan(pts, "points");
		SurfaceMath.checkSections(lineSections(pts, params.mode(), params.closed()), "The line geometry");
		long estimated = estimateLineBlocks(pts, params.mode(), params.closed(), params.brushShape(), params.radius(), params.height());
		if (estimated > maxBlocks * 2L) {
			throw new InvalidSpecException("Line geometry is estimated at ~" + estimated
					+ " blocks, which exceeds limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Reduce radius or split into shorter segments.");
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Rasterizing " + params.mode().id);
		}

		BlockState placeholder = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		BlockPos[] arr = toBlockPosArray(pts);

		if (params.radius() == 0) {
			switch (params.mode()) {
				case BRESENHAM -> {
					int segs = params.closed() && arr.length > 2 ? arr.length : arr.length - 1;
					for (int i = 0; i < segs; i++) {
						BlockPos a = arr[i];
						BlockPos b = arr[(i + 1) % arr.length];
						Rasterization3D.bresenham(a, b, (x, y, z) -> region.addBlock(x, y, z, placeholder));
					}
				}
				case DDA -> {
					int segs = params.closed() && arr.length > 2 ? arr.length : arr.length - 1;
					for (int i = 0; i < segs; i++) {
						BlockPos a = arr[i];
						BlockPos b = arr[(i + 1) % arr.length];
						Rasterization3D.dda(a, b, (x, y, z) -> region.addBlock(x, y, z, placeholder));
					}
				}
				case TRIANGLES -> {
					for (int i = 0; i + 2 < arr.length; i += 3) {
						Rasterization3D.triangle(arr[i], arr[i + 1], arr[i + 2], (x, y, z) -> region.addBlock(x, y, z, placeholder));
					}
				}
				case TRIANGLE_STRIP -> {
					for (int i = 0; i + 2 < arr.length; i++) {
						Rasterization3D.triangle(arr[i], arr[i + 1], arr[i + 2], (x, y, z) -> region.addBlock(x, y, z, placeholder));
					}
				}
				case TRIANGLE_FAN -> {
					for (int i = 1; i + 1 < arr.length; i++) {
						Rasterization3D.triangle(arr[0], arr[i], arr[i + 1], (x, y, z) -> region.addBlock(x, y, z, placeholder));
					}
				}
			}
		} else {
			BrushShape shape = createBrushShape(params.brushShape(), params.radius(), params.height());
			if (params.mode() == LineMode.DDA) {
				rasterizeDdaWithPather(arr, params.closed(), shape, region, placeholder, maxBlocks);
			} else {
				PositionSet skeleton = new PositionSet();
				switch (params.mode()) {
					case BRESENHAM -> {
						int segs = params.closed() && arr.length > 2 ? arr.length : arr.length - 1;
						for (int i = 0; i < segs; i++) {
							Rasterization3D.bresenham(arr[i], arr[(i + 1) % arr.length], skeleton::add);
						}
					}
					case TRIANGLES -> {
						for (int i = 0; i + 2 < arr.length; i += 3) {
							Rasterization3D.triangle(arr[i], arr[i + 1], arr[i + 2], skeleton::add);
						}
					}
					case TRIANGLE_STRIP -> {
						for (int i = 0; i + 2 < arr.length; i++) {
							Rasterization3D.triangle(arr[i], arr[i + 1], arr[i + 2], skeleton::add);
						}
					}
					case TRIANGLE_FAN -> {
						for (int i = 1; i + 1 < arr.length; i++) {
							Rasterization3D.triangle(arr[0], arr[i], arr[i + 1], skeleton::add);
						}
					}
					default -> throw new IllegalStateException();
				}
				stampBrushOnPositions(skeleton, shape, region, placeholder, maxBlocks);
			}
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.5, "Applying " + params.mode().id);
		}
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "draw_line (" + params.mode().id + ")";
		return commitRegion(region, 0, 0, 0, params.palette(), params.options(), desc, maxBlocks, context);
	}

	private static BrushShape createBrushShape(LineBrushShape kind, int radius, int height) {
		return switch (kind) {
			case SPHERE -> SphereBrushShape.create(radius);
			case CUBE -> CubeBrushShape.create(radius);
			case CYLINDER -> CylinderBrushShape.create(radius, height);
			case OCTAHEDRON -> OctahedronBrushShape.create(radius);
			case DISK -> FlatDiskBrushShape.create(radius);
		};
	}

	private static void rasterizeDdaWithPather(BlockPos[] arr, boolean closed, BrushShape shape,
											   ChunkedBlockRegion region, BlockState block, int maxBlocks) {
		long cap = Math.max((long) maxBlocks * 2L, 4_000_000L);
		AsyncToolPatherUnique pather = new AsyncToolPatherUnique(shape, (x, y, z) -> {
			region.addBlock(x, y, z, block);
			if (region.count() > cap) {
				throw new InvalidSpecException("Line geometry exceeds limits.maxBlocksPerEdit (" + maxBlocks
						+ "). Reduce radius or shorten the path.");
			}
		});
		pather.acceptInitial(arr[0].asLong());
		pather.update();

		LongArrayList batch = new LongArrayList(64);
		int segs = closed && arr.length > 2 ? arr.length : arr.length - 1;
		BlockPos current = arr[0];
		for (int i = 0; i < segs; i++) {
			BlockPos target = arr[(i + 1) % arr.length];
			if (current.equals(target)) {
				continue;
			}
			Rasterization3D.ddaSkipFrom(current, target, (x, y, z) -> {
				batch.add(BlockPos.asLong(x, y, z));
				if (batch.size() >= 64) {
					pather.accept(batch.toLongArray());
					pather.update();
					batch.clear();
				}
			});
			if (!batch.isEmpty()) {
				pather.accept(batch.toLongArray());
				pather.update();
				batch.clear();
			}
			current = target;
		}
		pather.update();
	}

	private static void stampBrushOnPositions(PositionSet skeleton, BrushShape shape, ChunkedBlockRegion region,
											  BlockState block, int maxBlocks) {
		com.moulberry.axiom.utils.Box bb = shape.boundingBox();
		int minX = bb.pos1().getX(), minY = bb.pos1().getY(), minZ = bb.pos1().getZ();
		int maxX = bb.pos2().getX(), maxY = bb.pos2().getY(), maxZ = bb.pos2().getZ();
		List<Integer> offs = new ArrayList<>();
		for (int ox = minX; ox <= maxX; ox++) {
			for (int oy = minY; oy <= maxY; oy++) {
				for (int oz = minZ; oz <= maxZ; oz++) {
					if (shape.isInsideShape(ox, oy, oz)) {
						offs.add(ox);
						offs.add(oy);
						offs.add(oz);
					}
				}
			}
		}
		int[] offsetArr = new int[offs.size()];
		for (int i = 0; i < offs.size(); i++) {
			offsetArr[i] = offs.get(i);
		}
		long cap = Math.max((long) maxBlocks * 2L, 4_000_000L);
		skeleton.forEach((x, y, z) -> {
			for (int i = 0; i < offsetArr.length; i += 3) {
				region.addBlock(x + offsetArr[i], y + offsetArr[i + 1], z + offsetArr[i + 2], block);
			}
			if (region.count() > cap) {
				throw new InvalidSpecException("Line geometry exceeds limits.maxBlocksPerEdit (" + maxBlocks
						+ "). Reduce radius or split the geometry.");
			}
		});
	}

	/** Rough number of 16x16x16 sections the thin geometry touches (a brush adds blocks, which the block limit covers). */
	static double lineSections(List<int[]> pts, LineMode mode, boolean closed) {
		double[] sections = {0.0};
		if (mode == LineMode.BRESENHAM || mode == LineMode.DDA) {
			forEachSegment(pts, closed, (a, b) -> sections[0] += SurfaceMath.lineSections(PolylineLimits.distance(a, b)));
		} else {
			forEachTriangle(pts, mode, (a, b, c) -> sections[0] += SurfaceMath.triangleSections(a, b, c));
		}
		return sections[0];
	}

	private interface SegmentConsumer {
		void accept(int[] a, int[] b);
	}

	private interface TriangleConsumer {
		void accept(int[] a, int[] b, int[] c);
	}

	private static void forEachSegment(List<int[]> pts, boolean closed, SegmentConsumer consumer) {
		int segments = closed && pts.size() > 2 ? pts.size() : pts.size() - 1;
		for (int i = 0; i < segments; i++) {
			consumer.accept(pts.get(i), pts.get((i + 1) % pts.size()));
		}
	}

	private static void forEachTriangle(List<int[]> pts, LineMode mode, TriangleConsumer consumer) {
		switch (mode) {
			case TRIANGLES -> {
				for (int i = 0; i + 2 < pts.size(); i += 3) {
					consumer.accept(pts.get(i), pts.get(i + 1), pts.get(i + 2));
				}
			}
			case TRIANGLE_STRIP -> {
				for (int i = 0; i + 2 < pts.size(); i++) {
					consumer.accept(pts.get(i), pts.get(i + 1), pts.get(i + 2));
				}
			}
			case TRIANGLE_FAN -> {
				for (int i = 1; i + 1 < pts.size(); i++) {
					consumer.accept(pts.getFirst(), pts.get(i), pts.get(i + 1));
				}
			}
			default -> throw new IllegalStateException();
		}
	}

	static long estimateLineBlocks(List<int[]> pts, LineMode mode, boolean closed,
										   LineBrushShape brush, int radius, int height) {
		double crossSection = switch (brush) {
			case CUBE -> Math.pow(2.0 * radius + 1.0, 2);
			case DISK -> (2.0 * radius + 1.0);
			case CYLINDER -> Math.PI * (radius + 0.5) * (height + 0.5);
			case SPHERE, OCTAHEDRON -> Math.PI * (radius + 0.5) * (radius + 0.5);
		};
		if (radius == 0) {
			crossSection = 1.0;
		}
		if (mode == LineMode.BRESENHAM || mode == LineMode.DDA) {
			double[] len = {0.0};
			forEachSegment(pts, closed, (a, b) -> len[0] += PolylineLimits.distance(a, b));
			double est = Math.max(1.0, len[0]) * crossSection;
			return est > Long.MAX_VALUE / 2.0 ? Long.MAX_VALUE : (long) Math.ceil(est);
		}
		double[] blocks = {0.0};
		forEachTriangle(pts, mode, (a, b, c) -> blocks[0] += SurfaceMath.triangleBlocks(a, b, c));
		double area = blocks[0];
		double thicknessFactor = radius == 0 ? 1.0 : (2.0 * radius + 1.0);
		double est = Math.max(1.0, area) * thicknessFactor;
		return est > Long.MAX_VALUE / 2.0 ? Long.MAX_VALUE : (long) Math.ceil(est);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// draw_text

	public enum TextDirection {
		EAST("east", 0),
		SOUTH("south", 1),
		WEST("west", 2),
		NORTH("north", 3);

		public final String id;
		public final int axiomIndex;

		TextDirection(String id, int axiomIndex) {
			this.id = id;
			this.axiomIndex = axiomIndex;
		}

		public static TextDirection parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return EAST;
			}
			return switch (raw.trim().toLowerCase(Locale.ROOT)) {
				case "east", "+x" -> EAST;
				case "south", "+z" -> SOUTH;
				case "west", "-x" -> WEST;
				case "north", "-z" -> NORTH;
				default -> throw new InvalidSpecException("Unknown direction '" + raw
						+ "'. Valid: east (+x), south (+z), west (-x), north (-z).");
			};
		}
	}

	public record TextParams(
			int[] origin,
			String text,
			TextDirection direction,
			float size,
			boolean fancy,
			String font,
			Palette<BlockState> palette,
			EditEngine.Options options,
			String description
	) {
	}

	public static JsonObject drawText(TextParams params, int maxBlocks, JobContext context) throws Exception {
		String text = params.text();
		if (text == null || text.isBlank()) {
			throw new InvalidSpecException("text must not be empty");
		}
		if (text.length() > 256) {
			throw new InvalidSpecException("text cannot exceed 256 characters");
		}
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c < 0x20 || c == 0x7F) {
				throw new InvalidSpecException("text must be a single line without control characters");
			}
		}
		if (params.palette() == null || params.palette().entries().isEmpty()) {
			throw new InvalidSpecException("palette is required for draw_text");
		}
		float minSize = params.fancy() ? 4f : 8f;
		float maxSize = params.fancy() ? 128f : 256f;
		if (!Float.isFinite(params.size()) || params.size() < minSize || params.size() > maxSize) {
			throw new InvalidSpecException("size must be between " + (int) minSize + " and " + (int) maxSize
					+ (params.fancy() ? " blocks when fancy is true" : " blocks"));
		}

		Path fontPath = null;
		if (params.font() != null && !params.font().isBlank()) {
			Path fontsDir = FabricLoader.getInstance().getGameDir().resolve("axiommcp").resolve("fonts");
			fontPath = SafePaths.resolveExisting(fontsDir, params.font(), FONT_EXTENSIONS, MAX_FONT_BYTES).path();
		}

		long estimated = Math.max(1L, (long) Math.ceil(text.length() * (double) params.size() * (double) params.size() * 0.6));
		if (estimated > maxBlocks * 2L) {
			throw new InvalidSpecException("Text is estimated at ~" + estimated
					+ " blocks, which exceeds limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Use a smaller size or shorter string.");
		}

		// Resolve HDVoxelMap families up front for fancy mode
		Palette<HDVoxelMap.HDVoxelBaseBlocks> hdPalette = null;
		if (params.fancy()) {
			List<Palette.Entry<HDVoxelMap.HDVoxelBaseBlocks>> hdEntries = new ArrayList<>();
			for (Palette.Entry<BlockState> entry : params.palette().entries()) {
				HDVoxelMap.HDVoxelBaseBlocks family = HDVoxelMap.getAssociatedBlocks(entry.block().getBlock());
				if (family == null) {
					throw new InvalidSpecException("fancy mode requires blocks with matching stair and slab variants "
							+ "(for example stone_bricks, oak_planks, cobblestone); '" + entry.block().getBlock().getName().getString()
							+ "' has no stair/slab family in Axiom's HDVoxelMap.");
				}
				hdEntries.add(new Palette.Entry<>(family, entry.weight()));
			}
			hdPalette = new Palette<>(hdEntries, params.palette().seed());
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Rasterizing text");
		}

		// TextDrawing.loadFont(null) reads Minecraft's resource manager, so run on client thread.
		Path resolvedFont = fontPath;
		Palette<HDVoxelMap.HDVoxelBaseBlocks> resolvedHd = hdPalette;
		ChunkedBlockRegion region = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			ChunkedBlockRegion out = new ChunkedBlockRegion();
			try {
				if (params.fancy()) {
					HDVoxelMap.HDVoxelBaseBlocks primary = resolvedHd.entries().getFirst().block();
					TextDrawing.drawFancy(out, resolvedFont, primary, text, params.direction().axiomIndex, params.size() * 2f);
					if (resolvedHd.entries().size() > 1) {
						ChunkedBlockRegion remapped = new ChunkedBlockRegion();
						Block pFull = primary.full();
						Block pStair = primary.stair();
						Block pSlab = primary.slab();
						int ox = params.origin()[0], oy = params.origin()[1], oz = params.origin()[2];
						out.forEachEntry((x, y, z, state) -> {
							HDVoxelMap.HDVoxelBaseBlocks target = resolvedHd.pick(x + ox, y + oy, z + oz);
							Block block = state.getBlock();
							BlockState mapped;
							if (block == pStair) {
								mapped = Blocks.copyProperties(state, target.stair().defaultBlockState());
							} else if (block == pSlab) {
								mapped = Blocks.copyProperties(state, target.slab().defaultBlockState());
							} else if (block == pFull) {
								mapped = target.full().defaultBlockState();
							} else {
								mapped = state;
							}
							remapped.addBlock(x, y, z, mapped);
						});
						return remapped;
					}
				} else {
					BlockState placeholder = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
					TextDrawing.drawSimple(out, resolvedFont, placeholder, text, params.direction().axiomIndex, params.size());
				}
			} catch (InvalidSpecException e) {
				throw e;
			} catch (Throwable t) {
				throw new InvalidSpecException("Failed to rasterize text"
						+ (resolvedFont != null ? " with font '" + params.font() + "'" : "")
						+ ": " + io.github.duzzl.mcpcore.jobs.Job.errorText(t));
			}
			return out;
		}, CLIENT_TIMEOUT);

		if (context != null) {
			context.checkCancelled();
			context.progress(0.5, "Applying text");
		}
		String label = text.length() > 24 ? text.substring(0, 24) + "..." : text;
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "draw_text \"" + label + "\"";
		return commitRegion(region, params.origin()[0], params.origin()[1], params.origin()[2],
				params.fancy() ? null : params.palette(), params.options(), desc, maxBlocks, context);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared TargetSpec -> SelectionBuffer helpers (client thread only)

	private record ResolvedBuffer(SelectionBuffer buffer, Box bounds, boolean isLiveSelection) {
	}

	/** Resolves a {@link TargetSpec} to an Axiom {@link SelectionBuffer} on the client thread. */
	private static ResolvedBuffer resolveTargetBuffer(TargetSpec target, int maxBlocks) {
		WorldReader reader = WorldReader.current();
		if (target instanceof TargetSpec.SelectionTarget) {
			SelectionBuffer live = Selection.getSelectionBuffer();
			if (live == null || live.isEmpty() || live.min() == null || live.max() == null) {
				throw new InvalidSpecException("Axiom has no active selection. Pass a box/sphere/cylinder target or select an area first.");
			}
			if (live.size() > maxBlocks) {
				throw new InvalidSpecException("Selection has " + live.size() + " positions, exceeding limits.maxBlocksPerEdit (" + maxBlocks + ").");
			}
			BlockPos min = live.min();
			BlockPos max = live.max();
			Box bounds = new Box(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
			requireLoadedBox(reader, bounds);
			return new ResolvedBuffer(live, bounds, true);
		}
		if (target instanceof TargetSpec.BoxTarget bt) {
			Box box = bt.box();
			if (box.volume() > maxBlocks) {
				throw new InvalidSpecException("Target box has " + box.volume() + " blocks, exceeding limits.maxBlocksPerEdit (" + maxBlocks + ").");
			}
			requireLoadedBox(reader, box);
			SelectionBuffer aabb = new SelectionBuffer.AABB(
					new BlockPos(box.minX(), box.minY(), box.minZ()),
					new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
			return new ResolvedBuffer(aabb, box, false);
		}
		Shape shape = target.resolve(() -> {
			throw new IllegalStateException();
		});
		Box bounds = shape.bounds();
		if (bounds.volume() > (long) maxBlocks * 2L) {
			throw new InvalidSpecException("Target " + shape.describe() + " exceeds limits.maxBlocksPerEdit (" + maxBlocks + ").");
		}
		requireLoadedBox(reader, bounds);
		PositionSet set = new PositionSet();
		long count = 0;
		for (int x = bounds.minX(); x <= bounds.maxX(); x++) {
			for (int y = bounds.minY(); y <= bounds.maxY(); y++) {
				for (int z = bounds.minZ(); z <= bounds.maxZ(); z++) {
					if (shape.contains(x, y, z)) {
						set.add(x, y, z);
						if (++count > maxBlocks) {
							throw new InvalidSpecException("Target " + shape.describe() + " exceeds limits.maxBlocksPerEdit (" + maxBlocks + ").");
						}
					}
				}
			}
		}
		if (set.isEmpty()) {
			throw new InvalidSpecException("Target " + shape.describe() + " contains no positions.");
		}
		return new ResolvedBuffer(new SelectionBuffer.Set(new ChunkedBooleanRegion(set)), bounds, false);
	}

	private static void requireLoadedBox(WorldReader reader, Box box) {
		int minCx = box.minX() >> 4, maxCx = box.maxX() >> 4;
		int minCz = box.minZ() >> 4, maxCz = box.maxZ() >> 4;
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				if (reader.chunk(cx, cz) == null) {
					throw new InvalidSpecException("Source region touches unloaded chunk (" + cx + ", " + cz
							+ "). Move closer or shrink the target.");
				}
			}
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// revolve

	public record RevolveParams(
			TargetSpec target,
			int[] pivot,
			int axis, // 0=x, 1=y, 2=z
			double angleDegrees,
			int[] translation,
			EditEngine.Options options,
			String description
	) {
	}

	public static JsonObject revolve(RevolveParams params, int maxBlocks, JobContext context) throws Exception {
		if (!Double.isFinite(params.angleDegrees()) || Math.abs(params.angleDegrees()) < 1e-6 || Math.abs(params.angleDegrees()) > 3600.0) {
			throw new InvalidSpecException("angle must be a non-zero number between -3600 and 3600 degrees");
		}
		if (params.axis() < 0 || params.axis() > 2) {
			throw new InvalidSpecException("axis must be x, y, or z");
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Revolving source region");
		}

		BlockPos pivotPos = new BlockPos(params.pivot()[0], params.pivot()[1], params.pivot()[2]);
		BlockPos transPos = params.translation() != null
				? new BlockPos(params.translation()[0], params.translation()[1], params.translation()[2])
				: BlockPos.ZERO;
		double angleRadians = Math.toRadians(params.angleDegrees());

		ChunkedBlockRegion out = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			Level level = Minecraft.getInstance().level;
			ResolvedBuffer resolved = resolveTargetBuffer(params.target(), maxBlocks);
			try {
				// Pre-estimate revolved volume from non-air source blocks and max radius to pivot
				long[] nonAir = new long[]{0};
				double[] maxR = new double[]{0.0};
				BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
				resolved.buffer().forEach((x, y, z) -> {
					if (!level.getBlockState(mp.set(x, y, z)).isAir()) {
						nonAir[0]++;
						double d1 = switch (params.axis()) {
							case 0 -> y - pivotPos.getY();
							case 1 -> x - pivotPos.getX();
							default -> x - pivotPos.getX();
						};
						double d2 = switch (params.axis()) {
							case 0 -> z - pivotPos.getZ();
							case 1 -> z - pivotPos.getZ();
							default -> y - pivotPos.getY();
						};
						double r = Math.hypot(d1, d2);
						if (r > maxR[0]) {
							maxR[0] = r;
						}
					}
				});
				if (nonAir[0] == 0) {
					return new ChunkedBlockRegion();
				}
				double arcFactor = Math.max(1.0, Math.abs(angleRadians) * Math.max(1.0, maxR[0]));
				double upperBound = nonAir[0] * arcFactor;
				// Axiom's revolve runs in one game-thread step, so its work is capped below the edit limit too.
				double workCap = Math.min(maxBlocks * 4.0, REVOLVE_MAX_WORK);
				if (upperBound > workCap) {
					throw new InvalidSpecException("Revolving " + nonAir[0] + " blocks at radius ~" + Math.round(maxR[0])
							+ " by " + params.angleDegrees() + " deg could produce up to ~" + (long) upperBound
							+ " blocks; at most " + (long) workCap + " are allowed per call (it runs on the game thread). "
							+ "Move the pivot closer, reduce angle, or thin the profile.");
				}
				return ModifyRevolve.revolve(level, resolved.buffer(), pivotPos, angleRadians, params.axis(), transPos, (x, y, z) -> true);
			} finally {
				if (!resolved.isLiveSelection()) {
					resolved.buffer().close();
				}
			}
		}, CLIENT_TIMEOUT);

		if (context != null) {
			context.checkCancelled();
			context.progress(0.5, "Applying revolved blocks");
		}
		String axisName = params.axis() == 0 ? "x" : (params.axis() == 1 ? "y" : "z");
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "revolve " + (int) Math.round(params.angleDegrees()) + "deg around " + axisName;
		return commitRegion(out, 0, 0, 0, null, params.options(), desc, maxBlocks, context);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// twist

	public record TwistParams(
			TargetSpec target,
			float angleDegrees,
			float axisX,
			float axisY,
			float axisZ,
			EditEngine.Options options,
			String description
	) {
	}

	public static JsonObject twist(TwistParams params, int maxBlocks, JobContext context) throws Exception {
		if (!Float.isFinite(params.angleDegrees()) || Math.abs(params.angleDegrees()) > 3600f) {
			throw new InvalidSpecException("angle must be between -3600 and 3600 degrees");
		}
		double len = Math.sqrt((double) params.axisX() * params.axisX()
				+ (double) params.axisY() * params.axisY()
				+ (double) params.axisZ() * params.axisZ());
		if (!Double.isFinite(len) || len < 1e-6) {
			throw new InvalidSpecException("axis vector must be non-zero");
		}
		float ax = (float) (params.axisX() / len);
		float ay = (float) (params.axisY() / len);
		float az = (float) (params.axisZ() / len);

		if (context != null) {
			context.checkCancelled();
			context.progress(0.15, "Twisting region");
		}

		ChunkedBlockRegion out = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			ResolvedBuffer resolved = resolveTargetBuffer(params.target(), maxBlocks);
			// Pre-check worst-case rotated bounding volume so ModifyTwist cannot OOM
			Box b = resolved.bounds();
			double diag = Math.sqrt((double) b.sizeX() * b.sizeX() + (double) b.sizeY() * b.sizeY() + (double) b.sizeZ() * b.sizeZ());
			long worstVol = (long) Math.ceil(diag * diag * Math.max(b.sizeX(), Math.max(b.sizeY(), b.sizeZ())));
			if (worstVol > Math.max((long) maxBlocks * 6L, 2_000_000L)) {
				if (!resolved.isLiveSelection()) {
					resolved.buffer().close();
				}
				throw new InvalidSpecException("Target region (" + b.sizeX() + "x" + b.sizeY() + "x" + b.sizeZ()
						+ ") is too large for twist within limits.maxBlocksPerEdit (" + maxBlocks + ").");
			}
			if (resolved.isLiveSelection()) {
				return ModifyTwist.twist(params.angleDegrees(), ax, ay, az, (x, y, z) -> true);
			}
			// Swap the target in for the user's selection without closing or copying either buffer.
			SelectionBuffer previous = SelectionAccessor.axiommcp$getBuffer();
			SelectionAccessor.axiommcp$setBuffer(resolved.buffer());
			try {
				return ModifyTwist.twist(params.angleDegrees(), ax, ay, az, (x, y, z) -> true);
			} finally {
				SelectionAccessor.axiommcp$setBuffer(previous);
				resolved.buffer().close();
			}
		}, CLIENT_TIMEOUT);

		if (out == null) {
			throw new InvalidSpecException("Region has zero extent along the twist axis; make the target at least 2 blocks long along that axis.");
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.5, "Applying twisted blocks");
		}
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "twist " + Math.round(params.angleDegrees()) + "deg";
		return commitRegion(out, 0, 0, 0, null, params.options(), desc, maxBlocks, context);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// array

	public enum ArrayMode {
		TRANSLATE("translate"),
		ROTATE("rotate");

		public final String id;

		ArrayMode(String id) {
			this.id = id;
		}

		public static ArrayMode parse(String raw) {
			if (raw == null || raw.isBlank()) {
				throw new InvalidSpecException("mode is required (translate or rotate)");
			}
			return switch (raw.trim().toLowerCase(Locale.ROOT)) {
				case "translate" -> TRANSLATE;
				case "rotate" -> ROTATE;
				default -> throw new InvalidSpecException("Unknown array mode '" + raw + "'. Valid: translate, rotate.");
			};
		}
	}

	public record ArrayParams(
			TargetSpec target,
			ArrayMode mode,
			int count,
			int[] step,
			boolean relative,
			boolean includeAir,
			int[] pivot,
			boolean hasCustomRotation,
			float yawDeg,
			float pitchDeg,
			float rollDeg,
			int[] translation,
			EditEngine.Options options,
			String description
	) {
	}

	private record ArraySnapshot(ChunkedBlockRegion source, Box bounds, int offsetX, int offsetY, int offsetZ) {
	}

	public static JsonObject array(ArrayParams params, int maxBlocks, JobContext context) throws Exception {
		if (params.count() < 1 || params.count() > 256) {
			throw new InvalidSpecException("count must be between 1 and 256");
		}
		if (params.mode() == ArrayMode.TRANSLATE && params.step() == null) {
			throw new InvalidSpecException("step [dx, dy, dz] is required for array mode 'translate'");
		}
		if (params.mode() == ArrayMode.ROTATE && params.pivot() == null) {
			throw new InvalidSpecException("pivot [x, y, z] is required for array mode 'rotate'");
		}
		if (params.mode() == ArrayMode.ROTATE) {
			return arrayRotate(params, maxBlocks, context);
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.1, "Reading source region");
		}

		// Snapshot source blocks on client thread
		ArraySnapshot snap = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			Level level = Minecraft.getInstance().level;
			ResolvedBuffer resolved = resolveTargetBuffer(params.target(), maxBlocks);
			try {
				Box b = resolved.bounds();
				ChunkedBlockRegion src = new ChunkedBlockRegion();
				BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
				resolved.buffer().forEach((x, y, z) -> {
					BlockState state = level.getBlockState(mp.set(x, y, z));
					if (params.includeAir() || !state.isAir()) {
						src.addBlock(x, y, z, state);
					}
				});
				return new ArraySnapshot(src, b, 0, 0, 0);
			} finally {
				if (!resolved.isLiveSelection()) {
					resolved.buffer().close();
				}
			}
		}, CLIENT_TIMEOUT);

		if (snap.source().isEmpty()) {
			return commitRegion(new ChunkedBlockRegion(), 0, 0, 0, null, params.options(),
					"array " + params.mode().id + " (empty source)", maxBlocks, context);
		}

		long estimatedOut = (long) snap.source().count() * params.count();
		if (estimatedOut > maxBlocks * 2L) {
			throw new InvalidSpecException("Array would place ~" + estimatedOut
					+ " blocks (" + snap.source().count() + " source blocks x " + params.count()
					+ " copies), exceeding limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Reduce count or shrink the source region.");
		}

		// Step per copy, in long so a large relative step cannot overflow; the farthest copy must stay in range.
		long dx = params.step()[0];
		long dy = params.step()[1];
		long dz = params.step()[2];
		if (params.relative()) {
			dx *= snap.bounds().sizeX();
			dy *= snap.bounds().sizeY();
			dz *= snap.bounds().sizeZ();
		}
		long reach = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) * params.count();
		if (reach > 30_000_000L) {
			throw new InvalidSpecException("The array would reach " + reach + " blocks from the source, outside the world. "
					+ "Use a smaller step or count.");
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.25, "Generating " + params.count() + " array copies");
		}
		ChunkedBlockRegion out = new ChunkedBlockRegion();
		for (int i = 1; i <= params.count(); i++) {
			if (context != null) {
				context.checkCancelled();
			}
			int sx = (int) (dx * i);
			int sy = (int) (dy * i);
			int sz = (int) (dz * i);
			snap.source().forEachEntry((x, y, z, state) -> out.addBlock(x + sx, y + sy, z + sz, state));
		}

		if (context != null) {
			context.checkCancelled();
			context.progress(0.6, "Applying array");
		}
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "array " + params.mode().id + " x" + params.count();
		return commitRegion(out, 0, 0, 0, null, params.options(), desc, maxBlocks, context);
	}

	/**
	 * Array rotate runs Axiom's modify tool step ({@code rightClickArrayRotate}):
	 * the target is put in place of the user's selection (swapped without closing either buffer), the pivot is the
	 * scripted ray-cast result, and the tool's history push is captured and committed through {@link EditEngine}.
	 * Axiom reads, rotates and pushes in one client-thread step, so the source and the work are limited first.
	 */
	private static JsonObject arrayRotate(ArrayParams params, int maxBlocks, JobContext context) throws Exception {
		if (context != null) {
			context.checkCancelled();
			context.progress(0.1, "Rotating " + params.count() + " copies with Axiom's modify tool");
		}
		int[] pivot = params.pivot();
		AxiomHeadless.Session session = new AxiomHeadless.Session("array");
		session.raycastAt(pivot[0], pivot[1], pivot[2]);
		ChunkedBlockRegion out = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			Level level = Minecraft.getInstance().level;
			// Resolve before the session: the session swaps the user's selection out, and a selection target needs it.
			ResolvedBuffer resolved = resolveTargetBuffer(params.target(), maxBlocks);
			try {
				if (resolved.buffer().size() > MAX_ROTATE_SOURCE_POSITIONS) {
					throw new InvalidSpecException("Array rotate reads at most " + MAX_ROTATE_SOURCE_POSITIONS
							+ " source positions; the target has " + resolved.buffer().size() + ". Use a smaller source.");
				}
				long[] nonAir = {0};
				BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
				resolved.buffer().forEach((x, y, z) -> {
					if (!level.getBlockState(mp.set(x, y, z)).isAir()) {
						nonAir[0]++;
					}
				});
				if (nonAir[0] == 0) {
					return new ChunkedBlockRegion();
				}
				if (nonAir[0] * params.count() > MAX_ROTATE_WORK) {
					throw new InvalidSpecException("Array rotate of " + nonAir[0] + " source blocks x " + params.count()
							+ " copies is too much work for one step (at most " + MAX_ROTATE_WORK
							+ "). Reduce count or shrink the source.");
				}
				return AxiomHeadless.run(session, () -> {
					ModifyTool tool = new ModifyTool();
					if (!(tool instanceof ModifyToolAccessor acc)) {
						throw AxiomHeadless.unavailable("array", "modify tool accessor missing");
					}
					acc.axiommcp$rotationCount()[0] = params.count();
					acc.axiommcp$rotationType()[0] = params.hasCustomRotation() ? 1 : 0;
					acc.axiommcp$rotationX()[0] = params.pitchDeg();
					acc.axiommcp$rotationY()[0] = params.yawDeg();
					acc.axiommcp$rotationZ()[0] = params.rollDeg();
					int[] t = params.translation();
					acc.axiommcp$setArrayRotateAddTranslation(t != null);
					acc.axiommcp$arrayRotateTranslationX()[0] = t != null ? t[0] : 0;
					acc.axiommcp$arrayRotateTranslationY()[0] = t != null ? t[1] : 0;
					acc.axiommcp$arrayRotateTranslationZ()[0] = t != null ? t[2] : 0;
					SelectionBuffer previous = SelectionAccessor.axiommcp$getBuffer();
					SelectionAccessor.axiommcp$setBuffer(resolved.buffer());
					try {
						tool.rightClickArrayRotate();
					} finally {
						SelectionAccessor.axiommcp$setBuffer(previous);
					}
					session.requireHits("array_rotate.raycast");
					if (session.wasHit("push")) {
						// Axiom clears the selection before its push; the hook keeps the user's selection.
						session.requireHits("selection.clear");
					}
					return session.capturedRegion();
				});
			} finally {
				if (!resolved.isLiveSelection()) {
					resolved.buffer().close();
				}
			}
		}, CLIENT_TIMEOUT);

		if (context != null) {
			context.checkCancelled();
			context.progress(0.6, "Applying array");
		}
		String desc = params.description() != null && !params.description().isBlank()
				? params.description()
				: "array " + params.mode().id + " x" + params.count();
		return commitRegion(out, 0, 0, 0, null, params.options(), desc, maxBlocks, context);
	}
}
