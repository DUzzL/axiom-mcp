package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.UserAction;
import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.collections.Position2FloatMap;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.pather.ToolPatherPoint;
import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.pather.async.AsyncToolPather;
import com.moulberry.axiom.rasterization.Rasterization3D;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.HeightmapApplier;
import com.moulberry.axiom.tools.ImageHeightmapProvider;
import com.moulberry.axiom.tools.Tool;
import com.moulberry.axiom.tools.blend.BlendTool;
import com.moulberry.axiom.tools.distort.DistortTool;
import com.moulberry.axiom.tools.elevation.ElevationTool;
import com.moulberry.axiom.tools.extrude.ExtrudeExpandTask;
import com.moulberry.axiom.tools.extrude.ExtrudeShrinkTask;
import com.moulberry.axiom.tools.floodfill.FloodfillTask;
import com.moulberry.axiom.tools.floodfill.FloodfillWaterTask;
import com.moulberry.axiom.tools.fluidball.FluidBall;
import com.moulberry.axiom.tools.magic_select.MagicSelectionTask;
import com.moulberry.axiom.tools.rock.RockTool;
import com.moulberry.axiom.tools.roughen.RoughenTool;
import com.moulberry.axiom.tools.sculpt_draw.SculptDrawTool;
import com.moulberry.axiom.tools.shatter.ShatterTool;
import com.moulberry.axiom.tools.slope.SlopeTool;
import com.moulberry.axiom.tools.smooth.SmoothTool;
import com.moulberry.axiom.utils.BlockHelper;
import com.moulberry.axiomclientapi.funcinterfaces.TriIntConsumer;
import io.github.duzzl.axiommcp.integration.mixin.AsyncToolPathProviderAccessor;
import io.github.duzzl.axiommcp.integration.mixin.BlendToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.DistortToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.ElevationToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.RockToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.RoughenToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SculptDrawToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.ShatterToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SlopeToolAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SmoothToolAccessor;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.BrushSpec;
import io.github.duzzl.axiommcp.world.ChunkRange;
import io.github.duzzl.axiommcp.world.EnclosureField;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.axiommcp.world.TerrainMath;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Headless terrain tools.
 *
 * <p>Sculpt, smooth, roughen, distort, elevation, slope, rock, blend and shatter call Axiom's tool classes through
 * {@link AxiomHeadless}: a fresh tool instance is configured with its public {@code loadSettings}, started with its
 * right-click handler, fed the model's stroke (or a single dab of a {@link RegionBrush} for region targets) through
 * {@link HeadlessPatherDriver}, and its result region is read back and committed through
 * {@link TerrainCommon#filterAndCommit} with the requested options. Weld and melt evaluate enclosure via
 * {@link EnclosureField}; floodfill calls Axiom's {@code FloodfillTask}; extrude and fluid ball call Axiom's task
 * classes directly.
 */
public final class TerrainAdapter {
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState WATER = Blocks.WATER.defaultBlockState();
	private static final BlockState STONE = Blocks.STONE.defaultBlockState();
	/** Sentinel "active block" for tools that place the active block; every placed sentinel is mapped to the palette. */
	private static final BlockState SENTINEL = Blocks.STONE.defaultBlockState();
	private static final long SLICE_NANOS = 20_000_000L;
	/** Positions a seed stroke of {@code fluid_ball} may cover. */
	private static final long MAX_FLUID_SEEDS = 500_000;

	private TerrainAdapter() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared driving of Axiom's pather tools

	/** A target prepared for an Axiom brush tool: dab positions, the brush, and the brush grown by some blocks. */
	private record Prepared(List<int[]> points, BrushShape brush, IntFunction<BrushShape> grown, Box bounds,
							String description) {
	}

	/**
	 * Stroke targets keep their points and get the matching Axiom brush shape. Region targets (box, sphere, cylinder,
	 * selection) become one dab of a {@link RegionBrush} that covers exactly the target's positions.
	 */
	private static Prepared prepare(TargetSpec target, boolean withSdf, long maxVoxels) throws Exception {
		if (target instanceof TargetSpec.StrokeTarget stroke) {
			BrushSpec spec = stroke.brush();
			return new Prepared(stroke.points(), TerrainCommon.toBrushShape(spec, 0),
					extra -> TerrainCommon.toBrushShape(spec, extra), stroke.approxBounds(), stroke.describe());
		}
		TerrainCommon.TargetVoxels voxels = TerrainCommon.collectTarget(target, withSdf, maxVoxels);
		if (voxels.count() == 0) {
			throw new InvalidSpecException("The target contains no positions.");
		}
		return new Prepared(List.<int[]>of(RegionBrush.anchor(voxels)), RegionBrush.of(voxels),
				extra -> RegionBrush.grown(voxels, extra), voxels.bounds(), voxels.description());
	}

	private static AxiomHeadless.Session session(String tool, Prepared prepared) {
		AxiomHeadless.Session session = new AxiomHeadless.Session(tool);
		session.brush = prepared.brush();
		session.expandedBrush = prepared.grown();
		int[] first = prepared.points().getFirst();
		session.raycastAt(first[0], first[1], first[2]);
		return session;
	}

	/** Largest smooth brush radius and height (one dab runs in single game-thread steps). */
	private static final int SMOOTH_MAX_RADIUS = 32;
	/** Largest region smoothed as one dab, about the volume of a radius-32 sphere. */
	private static final long SMOOTH_MAX_REGION_POSITIONS = 150_000L;

	/** Positions a brush sweep may produce before the call is refused (memory and time bound). */
	private static long positionCap(int maxBlocks) {
		return Math.max(maxBlocks * 2L, 500_000L);
	}

	/**
	 * Refuses targets that reach into chunks the client has not loaded (Axiom would read them as empty).
	 *
	 * @param pad blocks around {@code bounds} that the tool also reads (0 = the written bounds only)
	 */
	private static void requireLoaded(Box bounds, int pad) throws Exception {
		ChunkRange range = ChunkRange.of(bounds, pad);
		ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			WorldReader reader = WorldReader.current();
			for (int cx = range.minChunkX(); cx <= range.maxChunkX(); cx++) {
				for (int cz = range.minChunkZ(); cz <= range.maxChunkZ(); cz++) {
					if (reader.chunk(cx, cz) == null) {
						throw new InvalidSpecException(range.unloadedMessage(cx, cz));
					}
				}
			}
			return null;
		}, TerrainCommon.CLIENT_TIMEOUT);
	}

	/**
	 * After Axiom's tool has read the world: refuses (before anything is committed) when the brush grown by the
	 * margin the tool itself asked for ({@code BrushWidget.createBrushShapeWithAdditional(extra)}, recorded by the
	 * session) reaches unloaded chunks. Tools that never ask for a grown brush read only their brush.
	 */
	private static void requireLoadedAxiomMargin(Box bounds, AxiomHeadless.Session session) throws Exception {
		if (session.maxBrushExtra() > 0) {
			requireLoaded(bounds, session.maxBrushExtra());
		}
	}

	/** What a tool needs after its pather has been driven: read (or produce) the result, inside the session. */
	@FunctionalInterface
	private interface Finish<T> {
		ChunkedBlockRegion apply(T tool) throws Exception;
	}

	/**
	 * Runs one stroke of an Axiom pather tool: create and configure the tool and start its stroke (client thread),
	 * drive its pather with the prepared points (job thread plus short client slices), then let {@code finish} read
	 * the result. The tool is always reset at the end. Returns null when the tool declined to start a stroke (for
	 * example when its settings make it a no-op).
	 */
	private static <T extends Tool> ChunkedBlockRegion runPatherTool(String name, Supplier<T> factory, CompoundTag settings,
																	 Prepared prepared, AxiomHeadless.Session session,
																	 Function<T, AsyncToolPathProvider> providerOf,
																	 java.util.function.Consumer<T> afterSlice,
																	 Finish<T> finish, long maxPositions,
																	 JobContext context) throws Exception {
		List<T> holder = new ArrayList<>(1);
		try {
			AsyncToolPather pather = ClientThread.call(() -> AxiomHeadless.run(session, () -> {
				AxiomBridge.requireWorldNow();
				T tool = factory.get();
				holder.add(tool);
				tool.loadSettings(settings);
				tool.callAction(UserAction.RIGHT_MOUSE, null);
				AsyncToolPathProvider provider = providerOf.apply(tool);
				if (provider == null) {
					return null;
				}
				// Stop Axiom's own feeding task (it has no input); we feed the pather ourselves.
				provider.close();
				if (!(provider instanceof AsyncToolPathProviderAccessor accessor)) {
					throw AxiomHeadless.unavailable(name, "path provider accessor missing");
				}
				return accessor.axiommcp$pather();
			}), TerrainCommon.CLIENT_TIMEOUT);
			if (pather == null) {
				return null;
			}
			T tool = holder.getFirst();
			HeadlessPatherDriver driver = new HeadlessPatherDriver(pather);
			driver.drive(prepared.points(), session, maxPositions, context, 0.1, 0.75, name,
					afterSlice == null ? null : () -> afterSlice.accept(tool));
			if (context != null) {
				context.checkCancelled();
				context.progress(0.8, "Finishing " + name + " (" + driver.positions() + " positions)");
			}
			ChunkedBlockRegion result = ClientThread.call(() -> AxiomHeadless.run(session, () -> finish.apply(tool)),
					TerrainCommon.CLIENT_TIMEOUT);
			requireLoadedAxiomMargin(prepared.bounds(), session);
			return result;
		} finally {
			if (!holder.isEmpty()) {
				resetQuietly(name, holder.getFirst());
			}
		}
	}

	private static void resetQuietly(String name, Tool tool) {
		try {
			ClientThread.call(() -> AxiomHeadless.run(new AxiomHeadless.Session(name), () -> {
				tool.reset();
				return null;
			}), TerrainCommon.CLIENT_TIMEOUT);
		} catch (Exception e) {
			io.github.duzzl.axiommcp.AxiomMcpClient.LOGGER.warn("Resetting the headless {} tool failed", name, e);
		}
	}

	private static ChunkedBlockRegion copy(ChunkedBlockRegion region) {
		ChunkedBlockRegion out = new ChunkedBlockRegion();
		if (region != null) {
			region.forEachEntry(out::addBlock);
		}
		return out;
	}

	private static ChunkedBlockRegion fill(ChunkedBooleanRegion positions, Palette<BlockState> palette) {
		ChunkedBlockRegion out = new ChunkedBlockRegion();
		if (positions != null) {
			positions.forEach((x, y, z) -> out.addBlock(x, y, z, palette != null ? palette.pick(x, y, z) : AIR));
		}
		return out;
	}

	/** Replaces every placed {@link #SENTINEL} with the palette's block (no-op when there is no palette). */
	private static ChunkedBlockRegion remapPlaced(ChunkedBlockRegion region, Palette<BlockState> palette) {
		if (palette == null) {
			return region;
		}
		ChunkedBlockRegion out = new ChunkedBlockRegion();
		region.forEachEntry((x, y, z, state) -> out.addBlock(x, y, z, state == SENTINEL ? palette.pick(x, y, z) : state));
		return out;
	}

	private static <A> A accessor(Object tool, Class<A> type, String name) {
		if (!type.isInstance(tool)) {
			throw AxiomHeadless.unavailable(name, type.getSimpleName() + " missing");
		}
		return type.cast(tool);
	}

	/** DDA steps along a polyline (6-connected, starting with the first point), from Axiom's rasteriser. */
	private static List<int[]> ddaSteps(List<int[]> points, long maxSteps) {
		List<int[]> out = new ArrayList<>();
		int[] first = points.getFirst();
		out.add(first.clone());
		BlockPos prev = new BlockPos(first[0], first[1], first[2]);
		for (int i = 1; i < points.size(); i++) {
			int[] p = points.get(i);
			BlockPos next = new BlockPos(p[0], p[1], p[2]);
			if (next.equals(prev)) {
				continue;
			}
			Rasterization3D.ddaSkipFrom(prev, next, (x, y, z) -> {
				out.add(new int[]{x, y, z});
				if (out.size() > maxSteps) {
					throw new InvalidSpecException("The stroke has more than " + maxSteps + " steps; shorten it or split "
							+ "it into several calls.");
				}
			});
			prev = next;
		}
		return out;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 1. sculpt (Axiom's SculptDrawTool, one dab per stroke step)

	/** Feeds scripted dab positions to the sculpt tool in place of its ray-cast pather. */
	private static final class ScriptedPointPather extends ToolPatherPoint {
		private final List<int[]> pending = new ArrayList<>();

		@Override
		public void update(TriIntConsumer consumer) {
			for (int[] p : pending) {
				consumer.accept(p[0], p[1], p[2]);
			}
			pending.clear();
		}
	}

	public static JsonObject sculpt(TargetSpec target, boolean subtract, double strength, boolean lockY, boolean denoise,
									Palette<BlockState> overridePalette, EditEngine.Options options, int maxBlocks,
									JobContext context) throws Exception {
		AxiomBridge.requireReady();
		if (!(target instanceof TargetSpec.StrokeTarget stroke)) {
			throw new InvalidSpecException("sculpt works along a stroke: pass target {\"kind\":\"stroke\",\"points\":[...],"
					+ "\"brush\":{\"shape\":\"sphere\",\"radius\":r}}. Region targets are not supported.");
		}
		BrushSpec brush = stroke.brush();
		if (brush.shape() != BrushSpec.ShapeKind.SPHERE) {
			throw new InvalidSpecException("sculpt uses a sphere brush only (Axiom's sculpt tool has no other shapes); "
					+ "got '" + brush.shape().name().toLowerCase(Locale.ROOT) + "'.");
		}
		int radius = Math.max(1, Math.min(32, brush.radius()));
		long dabVolume = (long) Math.ceil(4.2 * (radius + 1.0) * (radius + 1.0) * (radius + 1.0));
		long cap = positionCap(maxBlocks);
		List<int[]> dabs = ddaSteps(stroke.points(), Math.max(1, cap / dabVolume));
		// approxBounds already includes the brush radius; 4 more blocks cover the neighbours sculpt reads at the brush edge.
		requireLoaded(stroke.approxBounds(), 4);

		CompoundTag tag = new CompoundTag();
		tag.putInt("BrushRadius", radius);
		tag.putFloat("Strength", (float) strength);
		tag.putBoolean("Invert", subtract);
		tag.putBoolean("MaskY", lockY);
		tag.putBoolean("Denoise", denoise);

		AxiomHeadless.Session session = new AxiomHeadless.Session("sculpt");
		session.mouseDown = true;
		ScriptedPointPather pather = new ScriptedPointPather();
		SculptDrawTool tool = ClientThread.call(() -> AxiomHeadless.run(session, () -> {
			AxiomBridge.requireWorldNow();
			SculptDrawTool t = new SculptDrawTool();
			t.loadSettings(tag);
			t.callAction(UserAction.RIGHT_MOUSE, null);
			accessor(t, SculptDrawToolAccessor.class, "sculpt").axiommcp$setToolPather(pather);
			return t;
		}), TerrainCommon.CLIENT_TIMEOUT);
		try {
			int[] next = {0};
			while (next[0] < dabs.size()) {
				if (context != null) {
					context.checkCancelled();
					context.progress(0.1 + 0.7 * next[0] / dabs.size(), "Sculpting (" + next[0] + "/" + dabs.size() + " dabs)");
				}
				ClientThread.call(() -> AxiomHeadless.run(session, () -> {
					AxiomBridge.requireWorldNow();
					long deadline = System.nanoTime() + SLICE_NANOS;
					do {
						pather.pending.add(dabs.get(next[0]++));
						tool.render(null);
					} while (next[0] < dabs.size() && System.nanoTime() < deadline);
					return null;
				}), TerrainCommon.CLIENT_TIMEOUT);
			}
			session.requireHits("sculpt.cancelUsing", "sculpt.isMouseDown");
			ChunkedBlockRegion region = ClientThread.call(() -> AxiomHeadless.run(session, () -> {
				SculptDrawToolAccessor acc = accessor(tool, SculptDrawToolAccessor.class, "sculpt");
				if (subtract) {
					return fill(acc.axiommcp$removeRegion(), null);
				}
				ChunkedBlockRegion added = copy(acc.axiommcp$blockRegion());
				if (overridePalette == null) {
					return added;
				}
				ChunkedBlockRegion out = new ChunkedBlockRegion();
				added.forEachEntry((x, y, z, s) -> out.addBlock(x, y, z, s.isAir() ? s : overridePalette.pick(x, y, z)));
				return out;
			}), TerrainCommon.CLIENT_TIMEOUT);
			String desc = "sculpt " + (subtract ? "subtract" : "add") + " r=" + radius + " " + stroke.describe();
			JsonObject extra = new JsonObject();
			extra.addProperty("dabs", dabs.size());
			return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, extra);
		} finally {
			resetQuietly("sculpt", tool);
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 2. smooth (Axiom's SmoothTool)

	public static JsonObject smooth(TargetSpec target, float strength, int modeCode, float blockRatio, boolean fixEdges,
									int iterations, EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		// Axiom's smooth tool does the work of one dab in single game-thread steps: keep a dab bounded
		// (a radius-50 dab measured about 220 ms per step, radius 32 about 75 ms).
		if (target instanceof TargetSpec.StrokeTarget stroke
				&& (stroke.brush().radius() > SMOOTH_MAX_RADIUS || stroke.brush().height() > SMOOTH_MAX_RADIUS)) {
			throw new InvalidSpecException("smooth brushes are limited to radius and height " + SMOOTH_MAX_RADIUS
					+ "; use a stroke of several smaller dabs for a larger area.");
		}
		Prepared prepared = prepare(target, true,
				target instanceof TargetSpec.StrokeTarget ? positionCap(maxBlocks) : SMOOTH_MAX_REGION_POSITIONS);
		// The brush itself first; the margin Axiom's smooth tool reads around it (its blur kernel) is checked after the
		// tool has asked for its grown brush, before anything is committed (see requireLoadedAxiomMargin).
		requireLoaded(prepared.bounds(), 0);
		CompoundTag tag = new CompoundTag();
		tag.putFloat("SmoothStrength", strength);
		tag.putFloat("BlockRatio", blockRatio);
		tag.putInt("MeltStableGrowMode", modeCode);
		tag.putBoolean("FixEdges", fixEdges);
		String desc = "smooth s=" + trim(strength) + " " + prepared.description();

		int passes = options.dryRun() ? 1 : iterations;
		JsonObject last = null;
		long changed = 0;
		int committed = 0;
		int readMargin = 0;
		for (int pass = 0; pass < passes; pass++) {
			AxiomHeadless.Session passSession = session("smooth", prepared);
			ChunkedBlockRegion region = runPatherTool("smooth", SmoothTool::new, tag, prepared, passSession,
					t -> accessor(t, SmoothToolAccessor.class, "smooth").axiommcp$pathProvider(),
					t -> accessor(t, SmoothToolAccessor.class, "smooth").axiommcp$updateFromNewSortedPositions(),
					t -> {
						SmoothToolAccessor acc = accessor(t, SmoothToolAccessor.class, "smooth");
						acc.axiommcp$updateFromNewSortedPositions();
						return copy(acc.axiommcp$getBlockRegion());
					}, positionCap(maxBlocks), context);
			if (region == null) {
				throw new InvalidSpecException("strength " + trim(strength) + " is too small for Axiom's smooth tool to "
						+ "change anything; use a larger strength.");
			}
			readMargin = Math.max(readMargin, passSession.maxBrushExtra());
			JsonObject result = TerrainCommon.filterAndCommit(region, options,
					passes > 1 ? desc + " (pass " + (pass + 1) + "/" + passes + ")" : desc, maxBlocks, context, null);
			long passChanged = result.has("changed_blocks") ? result.get("changed_blocks").getAsLong() : 0;
			if (last != null && passChanged == 0) {
				break; // the surface is stable: further passes change nothing
			}
			last = result;
			changed += passChanged;
			if (passChanged > 0) {
				committed++;
			}
		}
		if (passes > 1) {
			last.addProperty("changed_blocks", changed);
			last.addProperty("passes_run", committed);
			last.addProperty("history_entries", committed);
			last.addProperty("note", "Each smoothing pass is its own history entry: undo with steps=" + committed
					+ " to revert all of them. bounds and history_index describe the last pass.");
		}
		if (options.dryRun() && iterations > 1) {
			last.addProperty("note", "dry_run previews the first of " + iterations + " passes only.");
		}
		// Blocks around the brush that Axiom's smooth tool read (its blur kernel); they must be in loaded chunks.
		last.addProperty("read_margin_blocks", Math.max(0, readMargin));
		return last;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 3. roughen (Axiom's RoughenTool)

	public static JsonObject roughen(TargetSpec target, double ratio, int minFaces, boolean add, boolean remove,
									 EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		if (!add && !remove) {
			throw new InvalidSpecException("At least one of add_blocks and remove_blocks must be true.");
		}
		Prepared prepared = prepare(target, false, positionCap(maxBlocks));
		requireLoaded(prepared.bounds(), 2);
		CompoundTag tag = new CompoundTag();
		tag.putInt("MinFaces", minFaces);
		tag.putFloat("Ratio", (float) ratio);
		tag.putBoolean("AddBlocks", add);
		tag.putBoolean("RemoveBlocks", remove);
		AxiomHeadless.Session session = session("roughen", prepared);
		ChunkedBlockRegion region = runPatherTool("roughen", RoughenTool::new, tag, prepared, session,
				t -> accessor(t, RoughenToolAccessor.class, "roughen").axiommcp$pathProvider(), null,
				t -> {
					session.mouseDown = false;
					t.render(null);
					session.requireHits("roughen.cancelUsing", "roughen.isMouseDown");
					return session.capturedRegion();
				}, positionCap(maxBlocks), context);
		String desc = "roughen r=" + trim(ratio) + " " + prepared.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 4. distort (Axiom's DistortTool)

	public static JsonObject distort(TargetSpec target, int scale, double strengthX, double strengthY, double strengthZ,
									 int iterations, boolean smoothEdges, int seed, EditEngine.Options options,
									 int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		Prepared prepared = prepare(target, smoothEdges, positionCap(maxBlocks));
		double maxStrength = Math.max(strengthX, Math.max(strengthY, strengthZ));
		requireLoaded(prepared.bounds(), (int) Math.min(64, Math.ceil(maxStrength * 2) + 4));
		CompoundTag tag = new CompoundTag();
		tag.putInt("DistortionScale", scale);
		boolean separate = strengthX != strengthY || strengthY != strengthZ;
		tag.putBoolean("SeparateAxis", separate);
		if (separate) {
			tag.putFloat("DistanceX", (float) strengthX);
			tag.putFloat("DistanceY", (float) strengthY);
			tag.putFloat("DistanceZ", (float) strengthZ);
		} else {
			tag.putFloat("Distance", (float) strengthX);
		}
		tag.putInt("Iterations", iterations);
		tag.putInt("Seed", seed);
		tag.putBoolean("SmoothEdges", smoothEdges);
		ChunkedBlockRegion region = runPatherTool("distort", DistortTool::new, tag, prepared, session("distort", prepared),
				t -> accessor(t, DistortToolAccessor.class, "distort").axiommcp$pathProvider(), null,
				t -> copy(accessor(t, DistortToolAccessor.class, "distort").axiommcp$blockRegion()),
				positionCap(maxBlocks), context);
		String desc = "distort s=" + trim(maxStrength) + " scale=" + scale + " " + prepared.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 5. elevation (Axiom's ElevationTool, apply-once mode)

	/** Elevation modes, in the order of Axiom's elevation tool. */
	public enum ElevationMode {
		RAISE, LOWER, FLATTEN, FLATTEN_UP, FLATTEN_DOWN;

		public static ElevationMode parse(String raw) {
			if (raw == null) {
				return RAISE;
			}
			return switch (raw.trim().toLowerCase(Locale.ROOT)) {
				case "raise" -> RAISE;
				case "lower" -> LOWER;
				case "flatten" -> FLATTEN;
				case "flatten_up" -> FLATTEN_UP;
				case "flatten_down" -> FLATTEN_DOWN;
				default -> throw new InvalidSpecException("Unknown elevation mode '" + raw
						+ "'; expected raise, lower, flatten, flatten_up or flatten_down.");
			};
		}
	}

	public static JsonObject elevation(List<int[]> points, ElevationMode mode, int radius, int amount, Integer targetY,
									   int yLimit, TerrainMath.Falloff falloff, float smoothing, String heightmapName,
									   double rotationDegrees, EditEngine.Options options, int maxBlocks,
									   JobContext context) throws Exception {
		AxiomBridge.requireReady();
		BufferedImage heightmap = heightmapName != null ? loadBundledHeightmap(heightmapName) : null;
		List<int[]> steps = TerrainMath.stepHorizontalPolyline(points, Math.max(1.0, radius * 0.5));
		requireLoaded(boundsOf(points), radius + 2);
		int[] first = points.getFirst();
		CompoundTag tag = new CompoundTag();
		tag.putInt("FalloffType", falloff.axiomIndex());
		tag.putInt("BrushRadius", radius);
		tag.putInt("Height", yLimit);
		tag.putInt("Mode", mode.ordinal());
		tag.putFloat("Smoothing", smoothing);
		tag.putInt("ApplyMode", 1);
		tag.putInt("Rate", amount);

		AxiomHeadless.Session session = new AxiomHeadless.Session("elevation");
		session.raycastAt(first[0], targetY != null ? targetY : first[1], first[2]);
		session.angle = Math.toRadians(rotationDegrees);
		ElevationTool tool = new ElevationTool();
		try {
			ClientThread.call(() -> AxiomHeadless.run(session, () -> {
				AxiomBridge.requireWorldNow();
				tool.loadSettings(tag);
				tool.callAction(UserAction.RIGHT_MOUSE, null);
				if (heightmap != null) {
					accessor(tool, ElevationToolAccessor.class, "elevation").axiommcp$setHeightmapImage(heightmap);
				}
				return null;
			}), TerrainCommon.CLIENT_TIMEOUT);
			session.requireHits("elevation.raycast");
			HeightmapApplier applier = applyHeightmapSteps("elevation", session, steps, context, (level, p) ->
					accessor(tool, ElevationToolAccessor.class, "elevation").axiommcp$apply(level, radius, yLimit, null,
							p[0], p[1], p[2]),
					() -> accessor(tool, ElevationToolAccessor.class, "elevation").axiommcp$heightmapApplier());
			ChunkedBlockRegion region = ClientThread.call(() -> copy(applier.blockRegion), TerrainCommon.CLIENT_TIMEOUT);
			// The stamp angle comes from our redirect (Axiom would use the player's position).
			session.requireHits("elevation.angle");
			String desc = "elevation " + mode.name().toLowerCase(Locale.ROOT) + " r=" + radius
					+ (heightmapName != null ? " " + heightmapName : "");
			return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
		} finally {
			resetQuietly("elevation", tool);
		}
	}

	private interface Dab {
		void apply(ClientLevel level, int[] position);
	}

	/**
	 * Applies a heightmap tool's dab at every step in short client slices, updating the tool's heightmap applier after
	 * each slice (as the tool does after each frame). Returns the applier.
	 */
	private static HeightmapApplier applyHeightmapSteps(String name, AxiomHeadless.Session session, List<int[]> steps,
														JobContext context, Dab dab,
														Supplier<HeightmapApplier> applier) throws Exception {
		int[] next = {0};
		while (next[0] < steps.size()) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.1 + 0.7 * next[0] / steps.size(), "Applying " + name + " (" + next[0] + "/"
						+ steps.size() + " dabs)");
			}
			ClientThread.call(() -> AxiomHeadless.run(session, () -> {
				AxiomBridge.requireWorldNow();
				ClientLevel level = Minecraft.getInstance().level;
				long deadline = System.nanoTime() + SLICE_NANOS;
				do {
					dab.apply(level, steps.get(next[0]++));
				} while (next[0] < steps.size() && System.nanoTime() < deadline);
				applier.get().update();
				return null;
			}), TerrainCommon.CLIENT_TIMEOUT);
		}
		return ClientThread.call(applier::get, TerrainCommon.CLIENT_TIMEOUT);
	}

	private static Box boundsOf(List<int[]> points) {
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		for (int[] p : points) {
			minX = Math.min(minX, p[0]);
			minY = Math.min(minY, p[1]);
			minZ = Math.min(minZ, p[2]);
			maxX = Math.max(maxX, p[0]);
			maxY = Math.max(maxY, p[1]);
			maxZ = Math.max(maxZ, p[2]);
		}
		return new Box(minX, minY, minZ, maxX, maxY, maxZ);
	}

	/** Reads one of the heightmap images bundled in the Axiom jar (the elevation tool converts it itself). */
	private static BufferedImage loadBundledHeightmap(String rawName) {
		String resourcePath = TerrainMath.resolveBundledHeightmap(rawName);
		try (InputStream in = ImageHeightmapProvider.class.getResourceAsStream(resourcePath)) {
			if (in == null) {
				throw new InvalidSpecException("Bundled Axiom heightmap resource not found: " + resourcePath);
			}
			BufferedImage image = ImageIO.read(in);
			if (image == null) {
				throw new InvalidSpecException("Could not decode bundled heightmap image: " + resourcePath);
			}
			return image;
		} catch (IOException e) {
			throw new InvalidSpecException("Failed reading bundled heightmap '" + rawName + "': " + io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 6. slope (Axiom's SlopeTool)

	public static JsonObject slope(int[] from, int[] to, List<int[]> customPoints, boolean cone, int raiseLowerMode,
								   int radius, int yLimit, TerrainMath.Falloff falloff, float smoothing,
								   EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		int effectiveRadius = radius;
		List<int[]> strokePoints;
		if (customPoints != null && !customPoints.isEmpty()) {
			strokePoints = customPoints;
		} else if (cone) {
			// A cone around `from` without a stroke: one dab wide enough to reach `to`.
			int span = (int) Math.ceil(Math.hypot(to[0] - from[0], to[2] - from[2]));
			effectiveRadius = Math.min(32, Math.max(radius, span));
			strokePoints = List.of(from);
		} else {
			strokePoints = List.of(from, to);
		}
		List<int[]> steps = ddaSteps(strokePoints, 100_000);
		List<int[]> all = new ArrayList<>(strokePoints);
		all.add(from);
		all.add(to);
		requireLoaded(boundsOf(all), effectiveRadius + 2);
		CompoundTag tag = new CompoundTag();
		tag.putInt("FalloffType", falloff.axiomIndex());
		tag.putInt("BrushRadius", effectiveRadius);
		tag.putInt("Height", yLimit);
		tag.putFloat("Smoothing", smoothing);
		tag.putInt("RaiseLowerMode", raiseLowerMode);
		tag.putInt("Shape", cone ? 1 : 0);

		AxiomHeadless.Session session = new AxiomHeadless.Session("slope");
		SlopeTool tool = new SlopeTool();
		int finalRadius = effectiveRadius;
		try {
			ClientThread.call(() -> AxiomHeadless.run(session, () -> {
				AxiomBridge.requireWorldNow();
				tool.loadSettings(tag);
				// Two clicks, as in the tool: first the anchor, then the second point that sets the slope.
				session.raycastAt(from[0], from[1], from[2]);
				tool.callAction(UserAction.RIGHT_MOUSE, null);
				session.raycastAt(to[0], to[1], to[2]);
				tool.callAction(UserAction.RIGHT_MOUSE, null);
				return null;
			}), TerrainCommon.CLIENT_TIMEOUT);
			session.requireHits("slope.raycast");
			HeightmapApplier applier = applyHeightmapSteps("slope", session, steps, context, (level, p) ->
					accessor(tool, SlopeToolAccessor.class, "slope").axiommcp$apply(level, finalRadius, yLimit,
							p[0], p[1], p[2]),
					() -> accessor(tool, SlopeToolAccessor.class, "slope").axiommcp$heightmapApplier());
			ChunkedBlockRegion region = ClientThread.call(() -> copy(applier.blockRegion), TerrainCommon.CLIENT_TIMEOUT);
			String desc = "slope " + (cone ? "cone" : "plane") + " r=" + effectiveRadius;
			return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
		} finally {
			resetQuietly("slope", tool);
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 7. rock (Axiom's RockTool)

	public static JsonObject rock(TargetSpec target, Palette<BlockState> palette, int noiseRadius, float noisiness,
								  float smoothing, float meld, boolean replaceSolid, boolean extendToGround,
								  long seed, EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		Prepared prepared = prepare(target, true, positionCap(maxBlocks));
		requireLoaded(prepared.bounds(), 8);
		CompoundTag tag = new CompoundTag();
		tag.putInt("NoiseRadius", noiseRadius);
		tag.putFloat("Noisiness", noisiness);
		tag.putFloat("SmoothingStddev", smoothing);
		tag.putString("NoiseSeed", Long.toString(seed));
		tag.putFloat("SolidBlockInfluence", meld);
		tag.putBoolean("ReplaceSolidBlocks", replaceSolid);
		AxiomHeadless.Session session = session("rock", prepared);
		session.activeBlock = SENTINEL;
		ChunkedBlockRegion region = runPatherTool("rock", RockTool::new, tag, prepared, session,
				t -> {
					accessor(t, RockToolAccessor.class, "rock").axiommcp$setExtendToGround(extendToGround);
					return accessor(t, RockToolAccessor.class, "rock").axiommcp$pathProvider();
				}, null,
				t -> {
					session.mouseDown = false;
					t.render(null);
					session.requireHits("rock.cancelUsing", "rock.isMouseDown", "rock.activeBlock");
					return remapPlaced(session.capturedRegion(), palette);
				}, positionCap(maxBlocks), context);
		String desc = "rock noise=" + noiseRadius + " " + prepared.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 10. blend (Axiom's BlendTool, spread or warp)

	public static JsonObject blend(TargetSpec target, boolean warpMode, int distance, float spreadPower, int scale,
								   boolean surfaceOnly, boolean falloff, int seed, EditEngine.Options options,
								   int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		Prepared prepared = prepare(target, true, positionCap(maxBlocks));
		requireLoaded(prepared.bounds(), distance + 4);
		CompoundTag tag = new CompoundTag();
		tag.putBoolean("MaskSurface", surfaceOnly);
		tag.putInt("Mode", warpMode ? 1 : 0);
		tag.putInt("Distance", distance);
		tag.putFloat("SpreadPower", spreadPower);
		tag.putBoolean("Falloff", falloff);
		tag.putInt("Scale", scale);
		AxiomHeadless.Session session = session("blend", prepared);
		ChunkedBlockRegion region = runPatherTool("blend", BlendTool::new, tag, prepared, session,
				t -> {
					BlendToolAccessor acc = accessor(t, BlendToolAccessor.class, "blend");
					acc.axiommcp$seed()[0] = seed;
					return acc.axiommcp$pathProvider();
				}, null,
				t -> {
					BlendToolAccessor acc = accessor(t, BlendToolAccessor.class, "blend");
					if (warpMode) {
						acc.axiommcp$applyWarp();
					} else {
						acc.axiommcp$applySpread();
					}
					session.requireHits();
					return session.capturedRegion();
				}, positionCap(maxBlocks), context);
		String desc = "blend " + (warpMode ? "warp" : "spread") + " d=" + distance + " " + prepared.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 11. shatter (Axiom's ShatterTool, carve mode; replace mode fills the carved positions with the palette)

	public static JsonObject shatter(TargetSpec target, boolean replaceMode, Palette<BlockState> palette, int scale,
									 int width, int axis, long seed, EditEngine.Options options, int maxBlocks,
									 JobContext context) throws Exception {
		AxiomBridge.requireReady();
		Prepared prepared = prepare(target, false, positionCap(maxBlocks));
		requireLoaded(prepared.bounds(), 2);
		CompoundTag tag = new CompoundTag();
		tag.putInt("ShatterScale", scale);
		tag.putInt("ShatterWidth", width);
		tag.putBoolean("UseActiveBlock", false);
		tag.putInt("Axis", axis);
		tag.putString("NoiseSeed", Long.toString(seed));
		ChunkedBlockRegion region = runPatherTool("shatter", ShatterTool::new, tag, prepared, session("shatter", prepared),
				t -> accessor(t, ShatterToolAccessor.class, "shatter").axiommcp$pathProvider(), null,
				t -> fill(accessor(t, ShatterToolAccessor.class, "shatter").axiommcp$removeRegion(),
						replaceMode ? palette : null),
				positionCap(maxBlocks), context);
		String desc = "shatter " + (replaceMode ? "replace" : "carve") + " w=" + width + " s=" + scale + " "
				+ prepared.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}


	// ---------------------------------------------------------------------------------------------------------------
	// 8. weld & 9. melt (decision logic in world/EnclosureField)

	/** Side of the cubic tiles a large target is processed in (grid side = tile + 2 x strength). */
	private static final int ENCLOSURE_TILE = 48;

	/**
	 * Fills concave seams in the target: a non-solid position is filled when the share of solid blocks around it
	 * exceeds {@link EnclosureField#requiredShare}{@code (threshold)} at some cube radius {@code 1..strength}. With
	 * {@code replaceSolid} and a palette, solid target positions that meet the same rule are repainted with the palette
	 * too. Without a palette each filled position copies the nearest solid block (stone if none) and solid blocks never
	 * change (their nearest solid block would be themselves).
	 */
	public static JsonObject weld(TargetSpec target, Palette<BlockState> palette, int strength, double threshold,
								  boolean replaceSolid, EditEngine.Options options, int maxBlocks,
								  JobContext context) throws Exception {
		AxiomBridge.requireReady();
		TerrainCommon.TargetVoxels voxels = collectEnclosureTarget(target, maxBlocks);
		TerrainCommon.SectionSnapshot snapshot = TerrainCommon.SectionSnapshot.captureAround(voxels.positions(),
				strength + 3, context);
		boolean repaintSolid = replaceSolid && palette != null;
		LongOpenHashSet filled = selectEnclosure(EnclosureField.Mode.WELD, repaintSolid, voxels, snapshot, strength,
				threshold, "Welding", context);
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		LongIterator it = filled.iterator();
		while (it.hasNext()) {
			long key = it.nextLong();
			int x = BlockPos.getX(key);
			int y = BlockPos.getY(key);
			int z = BlockPos.getZ(key);
			region.addBlock(x, y, z, palette != null ? palette.pick(x, y, z) : nearestSolid(snapshot, x, y, z));
		}
		String desc = "weld s=" + strength + " t=" + trim(threshold) + " " + voxels.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	/**
	 * Erodes convex features in the target: a solid position becomes air when the share of non-solid blocks around it
	 * exceeds {@link EnclosureField#requiredShare}{@code (threshold)} at some cube radius {@code 1..strength}.
	 */
	public static JsonObject melt(TargetSpec target, int strength, double threshold, EditEngine.Options options,
								  int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		TerrainCommon.TargetVoxels voxels = collectEnclosureTarget(target, maxBlocks);
		TerrainCommon.SectionSnapshot snapshot = TerrainCommon.SectionSnapshot.captureAround(voxels.positions(),
				strength, context);
		LongOpenHashSet removed = selectEnclosure(EnclosureField.Mode.MELT, false, voxels, snapshot, strength,
				threshold, "Melting", context);
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		LongIterator it = removed.iterator();
		while (it.hasNext()) {
			long key = it.nextLong();
			region.addBlock(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key), AIR);
		}
		String desc = "melt s=" + strength + " t=" + trim(threshold) + " " + voxels.description();
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	private static TerrainCommon.TargetVoxels collectEnclosureTarget(TargetSpec target, int maxBlocks)
			throws Exception {
		TerrainCommon.TargetVoxels voxels = TerrainCommon.collectTarget(target, false, positionCap(maxBlocks));
		if (voxels.count() == 0) {
			throw new InvalidSpecException("The target contains no positions.");
		}
		return voxels;
	}

	/**
	 * Runs {@link EnclosureField#select} over the target in cubic tiles (so a long, thin stroke never needs one huge
	 * grid), each tile with a margin of {@code strength} blocks read from the snapshot. Returns the selected positions
	 * as {@link BlockPos#asLong} keys.
	 */
	private static LongOpenHashSet selectEnclosure(EnclosureField.Mode mode, boolean weldSolid,
												   TerrainCommon.TargetVoxels voxels,
												   TerrainCommon.SectionSnapshot snapshot, int strength,
												   double threshold, String verb, JobContext context) {
		Long2ObjectOpenHashMap<LongArrayList> tiles = new Long2ObjectOpenHashMap<>();
		voxels.positions().forEach((x, y, z) -> tiles.computeIfAbsent(
				BlockPos.asLong(Math.floorDiv(x, ENCLOSURE_TILE), Math.floorDiv(y, ENCLOSURE_TILE),
						Math.floorDiv(z, ENCLOSURE_TILE)), k -> new LongArrayList()).add(BlockPos.asLong(x, y, z)));
		double share = EnclosureField.requiredShare(threshold);
		Runnable checkpoint = context == null ? null : context::checkCancelled;
		Reference2BooleanOpenHashMap<BlockState> collision = new Reference2BooleanOpenHashMap<>();
		LongOpenHashSet selected = new LongOpenHashSet();
		int done = 0;
		for (LongArrayList tile : tiles.values()) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.2 + 0.6 * done / tiles.size(), verb + " (" + done + "/" + tiles.size() + " tiles)");
			}
			done++;
			int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
			int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
			for (int i = 0; i < tile.size(); i++) {
				long key = tile.getLong(i);
				minX = Math.min(minX, BlockPos.getX(key));
				minY = Math.min(minY, BlockPos.getY(key));
				minZ = Math.min(minZ, BlockPos.getZ(key));
				maxX = Math.max(maxX, BlockPos.getX(key));
				maxY = Math.max(maxY, BlockPos.getY(key));
				maxZ = Math.max(maxZ, BlockPos.getZ(key));
			}
			int ox = minX - strength;
			int oy = minY - strength;
			int oz = minZ - strength;
			int sx = maxX - minX + 1 + 2 * strength;
			int sy = maxY - minY + 1 + 2 * strength;
			int sz = maxZ - minZ + 1 + 2 * strength;
			boolean[] solid = new boolean[sx * sy * sz];
			for (int x = 0; x < sx; x++) {
				if (checkpoint != null) {
					checkpoint.run();
				}
				for (int y = 0; y < sy; y++) {
					int row = (x * sy + y) * sz;
					for (int z = 0; z < sz; z++) {
						int wy = oy + y;
						BlockState state = snapshot.getIfCaptured(ox + x, wy, oz + z);
						boolean solidHere;
						if (wy < snapshot.minY()) {
							// Below the world floor counts as solid ground, so terrain near the bottom of the world
							// (e.g. a superflat floor) does not look exposed to melt.
							solidHere = true;
						} else if (state == null) {
							// Not captured: farther than strength from every target position, so it never
							// influences a decision.
							solidHere = false;
						} else if (collision.containsKey(state)) {
							solidHere = collision.getBoolean(state);
						} else {
							solidHere = BlockHelper.hasCollision(state);
							collision.put(state, solidHere);
						}
						solid[row + z] = solidHere;
					}
				}
			}
			boolean[] candidates = new boolean[solid.length];
			for (int i = 0; i < tile.size(); i++) {
				long key = tile.getLong(i);
				candidates[((BlockPos.getX(key) - ox) * sy + BlockPos.getY(key) - oy) * sz + BlockPos.getZ(key) - oz] = true;
			}
			boolean[] chosen = EnclosureField.select(solid, sx, sy, sz, candidates, mode, weldSolid, strength, share,
					checkpoint);
			for (int i = 0; i < tile.size(); i++) {
				long key = tile.getLong(i);
				if (chosen[((BlockPos.getX(key) - ox) * sy + BlockPos.getY(key) - oy) * sz + BlockPos.getZ(key) - oz]) {
					selected.add(key);
				}
			}
		}
		return selected;
	}

	/**
	 * The nearest block with a collision shape around a position (original world only), searched in cube shells of
	 * radius 1 to 3; within a shell the smallest Euclidean distance wins, ties go to the lower block. Stone if none.
	 */
	private static BlockState nearestSolid(TerrainCommon.SectionSnapshot snapshot, int x, int y, int z) {
		for (int r = 1; r <= 3; r++) {
			BlockState best = null;
			int bestDistance = Integer.MAX_VALUE;
			for (int dy = -r; dy <= r; dy++) {
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (Math.abs(dx) != r && Math.abs(dy) != r && Math.abs(dz) != r) {
							continue;
						}
						int distance = dx * dx + dy * dy + dz * dz;
						if (distance < bestDistance && snapshot.hasCollision(x + dx, y + dy, z + dz)) {
							best = snapshot.get(x + dx, y + dy, z + dz);
							bestDistance = distance;
						}
					}
				}
			}
			if (best != null) {
				return best;
			}
		}
		return STONE;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 12. extrude (ExtrudeExpandTask / ExtrudeShrinkTask with neutralised MaskManager)

	public static JsonObject extrude(int[] start, Direction direction, int count, boolean shrink, boolean displace,
									 int compareMode, boolean corners, int limit, EditEngine.Options options,
									 int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		BlockPos startPos = new BlockPos(start[0], start[1], start[2]);
		if (context != null) {
			context.progress(0.25, (shrink ? "Shrinking" : "Extruding") + " face from " + startPos.toShortString());
		}
		ChunkedBlockRegion region = ClientThread.call(() -> TerrainCommon.withNeutralMask(() -> {
			AxiomBridge.requireReadyNow();
			WorldReader reader = WorldReader.current();
			BlockState startState = reader.get(start[0], start[1], start[2]);
			if (startState == null) {
				throw new InvalidSpecException("Start position [" + start[0] + ", " + start[1] + ", " + start[2]
						+ "] is in an unloaded chunk. Move closer.");
			}
			if (startState.isAir()) {
				throw new InvalidSpecException("Start position [" + start[0] + ", " + start[1] + ", " + start[2]
						+ "] is air; extrude must start on a non-air face block.");
			}
			ClientLevel level = reader.level();
			ChunkedBlockRegion out = new ChunkedBlockRegion();
			if (shrink) {
				ExtrudeShrinkTask task = new ExtrudeShrinkTask(level, startPos, direction, compareMode, true, displace, count, corners);
				task.perform(limit);
				if (task.chunkedBlockRegion != null) {
					task.chunkedBlockRegion.forEachEntry(out::addBlock);
				}
			} else {
				ExtrudeExpandTask task = new ExtrudeExpandTask(level, startPos, direction, compareMode, displace, count, corners);
				task.perform(limit);
				if (task.expandBlocks != null) {
					task.expandBlocks.forEachEntry(out::addBlock);
				}
			}
			return out;
		}), TerrainCommon.CLIENT_TIMEOUT);

		String desc = "extrude " + (shrink ? "shrink " : "expand ") + direction.getName() + " x" + count;
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, null);
	}

	// ---------------------------------------------------------------------------------------------------------------

	// ---------------------------------------------------------------------------------------------------------------
	// 13. floodfill (Axiom's FloodfillTask / FloodfillWaterTask; leak report derived from the same fill)

	/** Floodfill task that can tell whether positions are still waiting (the fill stopped at its limit). */
	private static final class ProbedFloodfill extends FloodfillTask {
		ProbedFloodfill(PositionSet set, ClientLevel level, BlockPos origin, int flags) {
			super(set, level, origin, flags);
		}

		boolean hasPending() {
			return !toCheck.isEmpty();
		}
	}

	private static final class ProbedWaterFloodfill extends FloodfillWaterTask {
		ProbedWaterFloodfill(PositionSet set, ClientLevel level, BlockPos origin, int flags) {
			super(set, level, origin, flags);
		}

		boolean hasPending() {
			return !toCheck.isEmpty();
		}
	}

	/** Positions Axiom's fill may visit per client task. */
	private static final int FILL_BATCH = 20_000;

	public static JsonObject floodfill(int[] start, Palette<BlockState> palette, boolean water, boolean up, boolean down,
									   boolean horizontal, boolean corners, int limit, boolean detectLeaks,
									   EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		BlockPos origin = new BlockPos(start[0], start[1], start[2]);
		int flags = 0;
		if (up) flags |= MagicSelectionTask.PROPAGATION_FLAG_UP;
		if (down) flags |= MagicSelectionTask.PROPAGATION_FLAG_DOWN;
		if (horizontal) flags |= MagicSelectionTask.PROPAGATION_FLAG_HORIZONTAL;
		if (corners) flags |= MagicSelectionTask.PROPAGATION_FLAG_CORNERS;
		if (!up && !down && !horizontal) {
			throw new InvalidSpecException("At least one propagation direction (up, down, or horizontal) must be true.");
		}
		final int propagationFlags = flags;

		// Run Axiom's fill in batches; it neutralises nothing itself, so each batch runs with the mask neutralised.
		PositionSet filled = new PositionSet();
		Object[] taskHolder = new Object[1];
		ClientThread.call(() -> TerrainCommon.withNeutralMask(() -> {
			AxiomBridge.requireReadyNow();
			WorldReader reader = WorldReader.current();
			BlockState originState = reader.get(start[0], start[1], start[2]);
			if (originState == null) {
				throw new InvalidSpecException("Start position [" + start[0] + ", " + start[1] + ", " + start[2]
						+ "] is in an unloaded chunk. Move closer.");
			}
			ClientLevel level = reader.level();
			taskHolder[0] = water
					? new ProbedWaterFloodfill(filled, level, origin, propagationFlags)
					: new ProbedFloodfill(filled, level, origin, propagationFlags);
			return null;
		}), TerrainCommon.CLIENT_TIMEOUT);
		FloodfillTask task = (FloodfillTask) taskHolder[0];
		boolean[] pending = {true};
		int[] reached = {0};
		while (pending[0]) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.1 + 0.5 * reached[0] / limit, "Floodfilling (" + reached[0] + " positions)");
			}
			int before = reached[0];
			ClientThread.call(() -> TerrainCommon.withNeutralMask(() -> {
				AxiomBridge.requireWorldNow();
				task.fill(Math.min(limit, before + FILL_BATCH));
				reached[0] = task.fillCount.value;
				pending[0] = task instanceof ProbedFloodfill p ? p.hasPending() : ((ProbedWaterFloodfill) task).hasPending();
				return null;
			}), TerrainCommon.CLIENT_TIMEOUT);
			if (reached[0] == before) {
				break; // the fill stops just short of its limit; positions still waiting mean the limit was reached
			}
		}
		if (reached[0] == 0) {
			throw new InvalidSpecException("Nothing can be filled from [" + start[0] + ", " + start[1] + ", " + start[2]
					+ "]: the start position is a solid block or already " + (water ? "water" : "filled")
					+ ". Start the fill in the empty space to fill.");
		}
		boolean limitReached = pending[0];

		List<int[]> offsets = buildPropagationOffsets(up, down, horizontal, corners);
		if (detectLeaks) {
			if (context != null) {
				context.progress(0.65, "Checking the fill for leaks");
			}
			JsonObject leak = leakReport(origin, filled, offsets, limitReached, reached[0], limit);
			if (leak != null) {
				return leak;
			}
		}

		boolean[] atUnloaded = {false};
		ChunkedBlockRegion region = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			WorldReader reader = WorldReader.current();
			ChunkedBlockRegion out = new ChunkedBlockRegion();
			filled.forEach((x, y, z) -> {
				BlockState existing = reader.get(x, y, z);
				if (existing == null) {
					return;
				}
				// Only positions at a chunk border can have a neighbour in another chunk.
				if (horizontal && !atUnloaded[0]
						&& (((x & 15) == 0 && !reader.isLoaded(x - 1, z)) || ((x & 15) == 15 && !reader.isLoaded(x + 1, z))
						|| ((z & 15) == 0 && !reader.isLoaded(x, z - 1)) || ((z & 15) == 15 && !reader.isLoaded(x, z + 1)))) {
					atUnloaded[0] = true;
				}
				if (water) {
					if (existing.getFluidState().is(Fluids.WATER) && existing.getFluidState().isSource()) {
						return;
					}
					if (existing.hasProperty(BlockStateProperties.WATERLOGGED)) {
						out.addBlock(x, y, z, existing.setValue(BlockStateProperties.WATERLOGGED, true));
					} else {
						out.addBlock(x, y, z, WATER);
					}
				} else {
					out.addBlock(x, y, z, palette.pick(x, y, z));
				}
			});
			return out;
		}, TerrainCommon.CLIENT_TIMEOUT);

		JsonObject extra = new JsonObject();
		extra.addProperty("filled_positions", reached[0]);
		extra.addProperty("limit_reached", limitReached);
		if (detectLeaks) {
			extra.addProperty("leaked", false);
		}
		if (limitReached) {
			extra.addProperty("warning", "The fill stopped at limit=" + limit + " positions before the space was full; "
					+ "the result is partial. Raise limit, or use detect_leaks=true to find the opening.");
		} else if (atUnloaded[0]) {
			// detect_leaks=true refuses this case; without it the fill must not look complete.
			extra.addProperty("reached_unloaded_chunks", true);
			extra.addProperty("warning", "The fill reached chunks the client has not loaded and stopped there like at a wall, so the "
					+ "space is not completely filled. Move closer to its edge and fill again, or use detect_leaks=true to find the opening.");
		}
		if (water && palette != null) {
			extra.addProperty("palette_ignored", "water=true always fills with water; the palette was not used.");
		}
		String desc = "floodfill " + (water ? "water" : palette.describe(io.github.duzzl.axiommcp.integration.Blocks::id));
		return TerrainCommon.filterAndCommit(region, options, desc, maxBlocks, context, extra);
	}

	/**
	 * Judges the fill Axiom computed: it leaked when it stopped at the limit or when a filled position borders the
	 * build height or an unloaded chunk (both of which Axiom treats as walls). The leak path is computed by
	 * breadth-first search inside the filled positions, from the start to the leak.
	 */
	private static JsonObject leakReport(BlockPos origin, PositionSet filled, List<int[]> offsets, boolean limitReached,
										 int filledCount, int limit) throws Exception {
		return ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			WorldReader reader = WorldReader.current();
			int minY = reader.minY();
			int maxY = reader.maxY();
			long originKey = origin.asLong();
			Long2LongOpenHashMap parent = new Long2LongOpenHashMap();
			parent.defaultReturnValue(Long.MIN_VALUE);
			LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
			if (filled.contains(origin.getX(), origin.getY(), origin.getZ())) {
				parent.put(originKey, originKey);
				queue.enqueue(originKey);
			}
			long leakEnd = Long.MIN_VALUE;
			long last = originKey;
			String reason = null;
			while (!queue.isEmpty() && leakEnd == Long.MIN_VALUE) {
				long cur = queue.dequeueLong();
				last = cur;
				int cx = BlockPos.getX(cur), cy = BlockPos.getY(cur), cz = BlockPos.getZ(cur);
				for (int[] d : offsets) {
					int nx = cx + d[0], ny = cy + d[1], nz = cz + d[2];
					long nKey = BlockPos.asLong(nx, ny, nz);
					if (parent.containsKey(nKey)) {
						continue;
					}
					if (filled.contains(nx, ny, nz)) {
						parent.put(nKey, cur);
						queue.enqueue(nKey);
					} else if (ny < minY || ny > maxY) {
						parent.put(nKey, cur);
						leakEnd = nKey;
						reason = "the fill reaches the build height limit";
						break;
					} else if (reader.get(nx, ny, nz) == null) {
						parent.put(nKey, cur);
						leakEnd = nKey;
						reason = "the fill reaches chunks the client has not loaded";
						break;
					}
				}
			}
			if (leakEnd == Long.MIN_VALUE) {
				if (!limitReached) {
					return null;
				}
				leakEnd = last;
				reason = "the fill stopped at limit=" + limit + " positions (the space is open or larger than the limit)";
			}

			LongArrayList rev = new LongArrayList();
			long node = leakEnd;
			while (node != Long.MIN_VALUE) {
				rev.add(node);
				long p = parent.get(node);
				if (p == node) {
					break;
				}
				node = p;
			}
			JsonArray path = new JsonArray();
			int pathLen = rev.size();
			int maxReturned = 256;
			int stride = Math.max(1, (pathLen + maxReturned - 1) / maxReturned);
			for (int i = pathLen - 1; i >= 0; i -= stride) {
				long k = rev.getLong(i);
				path.add(Box.point(BlockPos.getX(k), BlockPos.getY(k), BlockPos.getZ(k)));
			}
			if ((pathLen - 1) % stride != 0) {
				long k = rev.getLong(0);
				path.add(Box.point(BlockPos.getX(k), BlockPos.getY(k), BlockPos.getZ(k)));
			}
			JsonObject report = new JsonObject();
			report.addProperty("leaked", true);
			report.addProperty("limit_reached", limitReached);
			report.addProperty("changed_blocks", 0);
			report.addProperty("filled_positions", filledCount);
			report.addProperty("leak_path_length", pathLen);
			report.add("leak_path", path);
			report.addProperty("note", "Floodfill aborted because " + reason + ". Close the gap near the end of leak_path "
					+ "(or raise limit) and retry. No blocks were changed.");
			return report;
		}, TerrainCommon.CLIENT_TIMEOUT);
	}

	private static List<int[]> buildPropagationOffsets(boolean up, boolean down, boolean horizontal, boolean corners) {
		List<int[]> list = new ArrayList<>();
		if (up) list.add(new int[]{0, 1, 0});
		if (down) list.add(new int[]{0, -1, 0});
		if (horizontal) {
			list.add(new int[]{1, 0, 0});
			list.add(new int[]{-1, 0, 0});
			list.add(new int[]{0, 0, 1});
			list.add(new int[]{0, 0, -1});
		}
		if (corners) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
						if (manhattan <= 1) continue;
						if (dy > 0 && !up) continue;
						if (dy < 0 && !down) continue;
						if ((dx != 0 || dz != 0) && !horizontal) continue;
						list.add(new int[]{dx, dy, dz});
					}
				}
			}
		}
		return list;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// 14. fluid_ball (FluidBall via Mixin FluidBallDriver + FluidBallCapture, time-sliced on client thread)

	/** Simulation slice with a max_blocks cap: short, so the fluid grows little past the cap between two counts. */
	private static final long FLUID_CAPPED_SLICE_MILLIS = 2L;

	public static JsonObject fluidBall(List<int[]> points, BrushSpec brush, int fluidType, int quality, int flowLength,
									   long maxTimeMs, boolean removeWithoutSource, boolean fillEdges,
									   boolean infiniteSources, boolean requireSupport, int maxFluidBlocks,
									   EditEngine.Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		TargetSpec.StrokeTarget stroke = new TargetSpec.StrokeTarget(points, brush);
		PositionSet rawSeeds = new PositionSet();
		long[] seedTotal = {0};
		TerrainCommon.sweepStrokeUnique(stroke, 0, (x, y, z) -> {
			if (rawSeeds.add(x, y, z) && ++seedTotal[0] > MAX_FLUID_SEEDS) {
				throw new InvalidSpecException("The fluid stroke covers more than " + MAX_FLUID_SEEDS + " positions; use a "
						+ "smaller brush or a shorter stroke.");
			}
		});

		FluidBall tool = new FluidBall();
		FluidBallDriver driver = (FluidBallDriver) tool;

		boolean started = ClientThread.call(() -> {
			AxiomBridge.requireReadyNow();
			WorldReader reader = WorldReader.current();
			driver.axiommcp$configure(fluidType, quality, flowLength, removeWithoutSource, fillEdges, infiniteSources, requireSupport);
			ChunkedBooleanRegion seedRegion = driver.axiommcp$seedRegion();
			long[] seedCount = {0};
			rawSeeds.forEach((x, y, z) -> {
				BlockState s = reader.get(x, y, z);
				if (s == null) {
					throw new InvalidSpecException("Fluid seed position [" + x + ", " + y + ", " + z
							+ "] is in an unloaded chunk. Move closer.");
				}
				if (s.canBeReplaced() || (fluidType == 0 && s.hasProperty(BlockStateProperties.WATERLOGGED))) {
					seedRegion.add(x, y, z);
					seedCount[0]++;
				}
			});
			if (seedCount[0] == 0) {
				return false;
			}
			driver.axiommcp$startSimulation();
			return true;
		}, TerrainCommon.CLIENT_TIMEOUT);

		if (!started) {
			return TerrainCommon.filterAndCommit(new ChunkedBlockRegion(), options, "fluid_ball", maxBlocks, context, null);
		}

		// Step in short slices (<= 40ms) on the client thread so Minecraft stays responsive
		long startNanos = System.nanoTime();
		long deadlineNanos = startNanos + maxTimeMs * 1_000_000L;
		ChunkedBlockRegion captured = null;
		int finalIterations = 0;
		boolean timedOut = false;
		// max_blocks: once the simulated fluid holds more cells than this, finish the simulation the way Axiom's own
		// time limit does (forceFinish), so the result stays a settled flow of about that size.
		boolean overCap = false;
		long fluidCells = 0;

		try {
			while (true) {
				if (context != null) {
					context.checkCancelled();
					long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
					context.progress(Math.min(0.8, 0.1 + 0.7 * elapsedMs / Math.max(1, maxTimeMs)),
							"Simulating fluid (" + finalIterations + " iterations)");
				}
				boolean forceFinish = overCap || System.nanoTime() >= deadlineNanos;
				if (forceFinish && !overCap) {
					timedOut = true;
				}
				record StepOutcome(boolean finished, int iterations, ChunkedBlockRegion region, long cells) {
				}
				// The session is a second capture: if FluidBall's own redirect did not apply, its push still lands in
				// the session instead of going to the world unfiltered.
				AxiomHeadless.Session guard = new AxiomHeadless.Session("fluid_ball");
				StepOutcome outcome = ClientThread.call(() -> AxiomHeadless.run(guard, () -> {
					AxiomBridge.requireWorldNow();
					FluidBallCapture.begin();
					try {
						boolean done = driver.axiommcp$stepSimulation(maxFluidBlocks > 0 ? FLUID_CAPPED_SLICE_MILLIS : 40L, forceFinish);
						int iters = driver.axiommcp$simulationIterations();
						ChunkedBlockRegion r = FluidBallCapture.end();
						if (guard.wasHit("push")) {
							throw AxiomHeadless.unavailable("fluid_ball", "FluidBall push capture missing");
						}
						long cells = !done && maxFluidBlocks > 0 ? driver.axiommcp$fluidCells() : -1;
						return new StepOutcome(done, iters, r, cells);
					} catch (Throwable t) {
						FluidBallCapture.end();
						throw t;
					}
				}), TerrainCommon.CLIENT_TIMEOUT);

				finalIterations = outcome.iterations();
				if (outcome.finished()) {
					captured = outcome.region();
					break;
				}
				if (outcome.cells() >= 0) {
					fluidCells = outcome.cells();
					if (fluidCells > maxFluidBlocks) {
						overCap = true;
					}
				}
				Thread.sleep(5);
			}
		} finally {
			ClientThread.run(tool::reset, TerrainCommon.CLIENT_TIMEOUT);
		}

		String fluidName = switch (fluidType) {
			case 1 -> "lava";
			case 2 -> "snow";
			default -> "water";
		};
		JsonObject extra = new JsonObject();
		extra.addProperty("fluid", fluidName);
		extra.addProperty("simulation_iterations", finalIterations);
		if (timedOut) {
			extra.addProperty("stopped_at_time_limit_ms", maxTimeMs);
		}
		if (overCap) {
			extra.addProperty("stopped_at_max_blocks", maxFluidBlocks);
			extra.addProperty("simulated_fluid_cells", fluidCells);
		}
		String desc = "fluid_ball " + fluidName + " (" + points.size() + (points.size() == 1 ? " pt)" : " pts)");
		return TerrainCommon.filterAndCommit(captured, options, desc, maxBlocks, context, extra);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared helpers

	private static String trim(double value) {
		if (value == Math.rint(value)) {
			return Long.toString((long) value);
		}
		return String.format(Locale.ROOT, "%.2f", value);
	}
}
