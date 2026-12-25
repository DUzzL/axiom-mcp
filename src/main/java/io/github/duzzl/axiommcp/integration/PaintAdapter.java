package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.operations.smooth.SmoothSnow;
import com.google.gson.JsonObject;
import com.moulberry.axiom.block_maps.BlockColourMap;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.noise.NoiseInterface;
import com.moulberry.axiom.noise.WhiteNoise;
import com.moulberry.axiom.operations.AutoshadeShading;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.noise_painter.NoiseState;
import com.moulberry.axiom.utils.BezierOperator;
import com.moulberry.axiom.utils.BlockHelper;
import com.moulberry.axiom.utils.BlockWithFloat;
import io.github.duzzl.axiommcp.integration.paintmixin.AutoshadeOperationAccessor;
import io.github.duzzl.axiommcp.integration.paintmixin.SmoothSnowAccessor;
import io.github.duzzl.axiommcp.paint.GradientMath;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.FillMode;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;

/**
 * Paint operations: repaint existing blocks with a palette, Axiom's noise painter, gradients, Axiom's autoshade
 * and smooth snow. Everything goes through {@link EditEngine} (masks, limits, one history entry).
 */
public final class PaintAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(30);
	/** Autoshade reads a 17x17x17 neighbourhood per surface block, so it works in small client-thread batches. */
	private static final long AUTOSHADE_BATCH = 4_096;

	private PaintAdapter() {
	}

	/** Picks the new block for a position; null leaves it unchanged. Client thread. */
	@FunctionalInterface
	public interface Picker {
		BlockState pick(int x, int y, int z);
	}

	/**
	 * What happens after a block is picked.
	 *
	 * @param surfaceOnly    only blocks with at least one neighbour without collision (visible surface)
	 * @param copyProperties keep the shared properties of the old block (stair facing, log axis ...)
	 * @param typeReplace    switch the old block's material family to the picked block's family
	 */
	public record Finish(boolean surfaceOnly, boolean copyProperties, boolean typeReplace) {
	}

	/** Checks that every block can be a type-replace target; throws a message for the model otherwise. */
	public static void requireFamilies(List<BlockState> blocks) {
		for (BlockState state : blocks) {
			if (AxiomFamilies.forBase(state.getBlock()) == null) {
				throw new InvalidSpecException("'" + Blocks.id(state) + "' is not the base block of a family, so it cannot be a "
						+ "type_replace target. Use a base block such as spruce_planks, stone_bricks, cut_copper.");
			}
		}
	}

	/**
	 * A block function that repaints existing (non-air) blocks with {@code picker}. Collision and type replace use
	 * Axiom's {@code BlockHelper} and {@code FamilyMap}.
	 */
	public static EditEngine.BlockFunction painter(Picker picker, Finish finish) {
		Map<Block, AxiomFamilies.Family> families = new HashMap<>();
		BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
		return (x, y, z, existing, reader) -> {
			if (existing.isAir()) {
				return null;
			}
			if (finish.surfaceOnly() && !isSurface(reader, x, y, z)) {
				return null;
			}
			BlockState next = picker.pick(x, y, z);
			if (next == null) {
				return null;
			}
			if (finish.typeReplace()) {
				AxiomFamilies.Family family = families.computeIfAbsent(next.getBlock(), AxiomFamilies::forBase);
				return family == null ? null : AxiomFamilies.typeReplace(existing, family, mutable.set(x, y, z), reader.level());
			}
			return finish.copyProperties() ? Blocks.copyProperties(existing, next) : next;
		};
	}

	/** True when a neighbour has no collision (air, plants, water ...) or is not loaded. */
	static boolean isSurface(WorldReader reader, int x, int y, int z) {
		return open(reader.get(x + 1, y, z)) || open(reader.get(x - 1, y, z)) || open(reader.get(x, y + 1, z))
				|| open(reader.get(x, y - 1, z)) || open(reader.get(x, y, z + 1)) || open(reader.get(x, y, z - 1));
	}

	private static boolean open(BlockState state) {
		return state == null || !BlockHelper.hasCollision(state);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Noise

	/** Axiom noise painter noise types, in its numbering. */
	public static final List<String> NOISE_TYPES = List.of("simplex", "voronoi_edges", "worley", "metaball", "white", "splatter");

	/**
	 * Settings for Axiom's noise painter.
	 *
	 * @param type          index into {@link #NOISE_TYPES}
	 * @param scale         feature size in blocks per axis (x, y, z); only x is used unless anisotropic
	 * @param threeD        3D noise; false evaluates 2D noise on x/z (columns get one block)
	 * @param seed          noise seed
	 * @param octaves       null for Axiom's default (likewise lacunarity, gain, jitter, worley, metaballRange: only the
	 *                      settings the caller gave are passed, Axiom's {@code loadSettings} supplies the rest)
	 * @param matchShares   true: Axiom's count mode (sampled distribution, so each block covers its share of positions);
	 *                      false: threshold mode (each block covers its share of the noise value range)
	 * @param blocks        blocks in order of increasing noise value
	 * @param shares        relative share per block
	 */
	public record NoiseSpec(int type, int[] scale, boolean anisotropic, boolean threeD, int seed, Integer octaves, Float lacunarity,
							Float gain, Float jitter, float[] worley, Float metaballRange, boolean matchShares,
							List<BlockState> blocks, double[] shares) {
	}

	/**
	 * Builds Axiom's noise and its block thresholds. The NoiseState is created on the client thread (it builds UI
	 * widgets); sampling the distribution (about a million noise samples) runs on the calling worker thread.
	 */
	public static Picker noisePicker(NoiseSpec spec, JobContext context) throws Exception {
		CompoundTag tag = new CompoundTag();
		tag.putBoolean("ThreeDimensional", spec.threeD());
		tag.putBoolean("MaskSurface", false);
		tag.putBoolean("Anisotropic", spec.anisotropic());
		tag.putInt("NoiseScaleX", spec.scale()[0]);
		tag.putInt("NoiseScaleY", spec.scale()[1]);
		tag.putInt("NoiseScaleZ", spec.scale()[2]);
		tag.putInt("NoiseType", spec.type());
		tag.putString("NoiseSeed", Integer.toString(spec.seed()));
		if (spec.octaves() != null) {
			tag.putInt("Octaves", spec.octaves());
		}
		if (spec.lacunarity() != null) {
			tag.putFloat("Lacunarity", spec.lacunarity());
		}
		if (spec.gain() != null) {
			tag.putFloat("Gain", spec.gain());
		}
		if (spec.jitter() != null) {
			tag.putFloat("Jitter", spec.jitter());
		}
		if (spec.worley() != null) {
			tag.putFloat("W1", spec.worley()[0]);
			tag.putFloat("W2", spec.worley()[1]);
			tag.putFloat("W3", spec.worley()[2]);
		}
		if (spec.metaballRange() != null) {
			tag.putFloat("MetaballRange", spec.metaballRange());
		}
		tag.putInt("BlockMode", spec.matchShares() ? 0 : 1);
		NoiseState state = ClientThread.call(() -> {
			// Encoding the blocks needs the block registry; loadSettings parses them back into Axiom's own entries.
			putBlocks(tag, spec.blocks(), spec.shares());
			NoiseState created = new NoiseState();
			created.loadSettings(tag);
			return created;
		}, CLIENT_TIMEOUT);
		if (context != null) {
			context.checkCancelled();
			context.progress(0.05, "Sampling the noise distribution");
		}
		NoiseInterface noise = state.createScaledNoiseInterface();
		state.fullySampleFrequencies();
		List<NoiseState.CalculatedBlockThreshold> thresholds = state.calculateBlockThresholds();
		if (thresholds.isEmpty()) {
			throw new InvalidSpecException("The noise settings produced no block thresholds; give every block a share above 0.");
		}
		int count = thresholds.size();
		float[] limits = new float[count];
		BlockState[] states = new BlockState[count];
		for (int i = 0; i < count; i++) {
			limits[i] = thresholds.get(i).threshold();
			states[i] = thresholds.get(i).blockState().getVanillaState();
		}
		// The thresholds are cumulative upper bounds in increasing order (computed by Axiom); a value belongs to the
		// first entry whose bound is not below it, looked up with binary search.
		return (x, y, z) -> {
			float value = noise.evaluate(x + 0.5, y + 0.5, z + 0.5);
			int index = Arrays.binarySearch(limits, value);
			if (index < 0) {
				index = -index - 1;
			} else {
				while (index > 0 && limits[index - 1] == value) {
					index--;
				}
			}
			return index < count ? states[index] : null;
		};
	}

	/** The thresholds list for {@code NoiseState.loadSettings}, in Axiom's NBT format. Client thread (registry). */
	static void putBlocks(CompoundTag tag, List<BlockState> blocks, double[] shares) {
		double total = 0;
		for (double share : shares) {
			total += share;
		}
		List<BlockWithFloat> entries = new ArrayList<>();
		for (int i = 0; i < blocks.size(); i++) {
			float percent = (float) (100.0 * shares[i] / total);
			entries.add(new BlockWithFloat((CustomBlockState) (Object) blocks.get(i), new float[]{percent}, null));
		}
		tag.put("BlockThresholds", BlockWithFloat.encodeToNbt(entries));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Gradient

	/**
	 * Gradient picker using {@link GradientMath}, Axiom's {@link WhiteNoise} for per-block jitter, and Axiom's
	 * {@link BezierOperator} for Bezier blending weights.
	 */
	public static Picker gradientPicker(GradientMath math, GradientMath.Blend blend, List<BlockState> blocks, double[] weights,
										int seed) {
		int n = blocks.size();
		DoubleUnaryOperator[] basis = new DoubleUnaryOperator[n];
		for (int i = 0; i < n; i++) {
			basis[i] = new BezierOperator(i, n);
		}
		WhiteNoise noise = new WhiteNoise(seed);
		BlockState[] states = blocks.toArray(new BlockState[0]);
		GradientMath.Picker picker = new GradientMath.Picker(blend, weights, basis);
		return (x, y, z) -> {
			double t = math.position(x, y, z);
			if (Double.isNaN(t)) {
				return null;
			}
			double random = blend == GradientMath.Blend.NEAREST ? 0 : noise.evaluate(x + 0.5, y + 0.5, z + 0.5);
			return states[picker.pick(t, random)];
		};
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Autoshade

	/** A point light: position and intensity (0..1, Axiom uses the square root as brightness factor). */
	public record PointLight(double x, double y, double z, double intensity) {
	}

	/**
	 * Autoshade settings.
	 *
	 * @param sunYaw          compass direction of the sun as Minecraft yaw (0 = south), used when there are no point lights
	 * @param sunPitch        elevation of the sun above the horizon in degrees
	 * @param globalIllumination minimum brightness 0..1 (Axiom's GI)
	 * @param customPalette   blocks from dark to light with weights, or null for Axiom's automatic colour matching
	 * @param paletteFlags    Axiom's colour-map filters for the automatic palette
	 */
	public record AutoshadeSpec(boolean sun, boolean ambient, double sunYaw, double sunPitch, List<PointLight> lights,
								float globalIllumination, float dither, List<BlockState> customPalette, double[] customWeights,
								int paletteFlags) {
	}

	/** Names of Axiom's colour-map filters for the automatic autoshade palette and their bits. */
	public static final Map<String, Integer> PALETTE_FILTERS = paletteFilters();
	/** Axiom's default filters in its autoshade window: solid, opaque, full cube, no block entities. */
	public static final int DEFAULT_PALETTE_FLAGS = BlockColourMap.FLAG_SOLID | BlockColourMap.FLAG_OPAQUE
			| BlockColourMap.FLAG_FULL_CUBE | BlockColourMap.FLAG_NO_TILE_ENTITIES;

	private static Map<String, Integer> paletteFilters() {
		Map<String, Integer> filters = new java.util.LinkedHashMap<>();
		filters.put("solid", BlockColourMap.FLAG_SOLID);
		filters.put("opaque", BlockColourMap.FLAG_OPAQUE);
		filters.put("full_cube", BlockColourMap.FLAG_FULL_CUBE);
		filters.put("same_texture", BlockColourMap.FLAG_SAME_TEXTURE);
		filters.put("no_ores", BlockColourMap.FLAG_NO_ORES);
		filters.put("no_glazed_terracotta", BlockColourMap.FLAG_NO_GLAZED_TERRACOTTA);
		filters.put("no_tile_entities", BlockColourMap.FLAG_NO_TILE_ENTITIES);
		return java.util.Collections.unmodifiableMap(filters);
	}

	/**
	 * Shades the visible surface blocks of a shape. The per-block shading is Axiom's own (its private getShadedBlock,
	 * called through a mixin invoker); we only choose the positions and commit the result through our edit engine.
	 */
	public static JsonObject autoshade(Shape shape, AutoshadeSpec spec, EditEngine.Options options, String description, int maxBlocks,
									   JobContext context) throws Exception {
		List<Vec3> vectors = new ArrayList<>();
		if (spec.lights().isEmpty()) {
			// Direction towards the sun: Minecraft's look vector for that yaw, looking up by the elevation angle.
			vectors.add(Vec3.directionFromRotation((float) -spec.sunPitch(), (float) spec.sunYaw()));
		}
		List<AutoshadeShading.PositionWithIntensity> positions = new ArrayList<>();
		for (PointLight light : spec.lights()) {
			positions.add(new AutoshadeShading.PositionWithIntensity(light.x(), light.y(), light.z(), light.intensity()));
		}
		AutoshadeShading shading = new AutoshadeShading(vectors, positions);
		List<BlockWithFloat> palette;
		float paletteTotal = 0;
		if (spec.customPalette() == null) {
			palette = null;
		} else {
			palette = new ArrayList<>();
			for (int i = 0; i < spec.customPalette().size(); i++) {
				float weight = (float) spec.customWeights()[i];
				palette.add(new BlockWithFloat((CustomBlockState) (Object) spec.customPalette().get(i), new float[]{weight}, null));
				paletteTotal += weight;
			}
		}
		float total = paletteTotal;
		BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
		EditEngine.BlockFunction function = (x, y, z, existing, reader) -> {
			if (existing.isAir()) {
				return null;
			}
			return AutoshadeOperationAccessor.axiommcp$getShadedBlock(reader.level(), x, y, z, mutable, spec.sun(), spec.ambient(),
					shading, spec.globalIllumination(), spec.dither(), palette, total, spec.paletteFlags());
		};
		return EditEngine.run(smallBatches(shape, AUTOSHADE_BATCH), function, options, description, maxBlocks, context);
	}

	/** Like {@link EditEngine#shapeSource} but with smaller client-thread batches. */
	static EditEngine.Source smallBatches(Shape shape, long batchVolume) {
		Box bounds = shape.bounds();
		List<Box> parts = bounds.split(batchVolume);
		return new EditEngine.Source() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public int batchCount() {
				return parts.size();
			}

			@Override
			public void visit(int batch, EditEngine.PositionConsumer consumer) {
				Box part = parts.get(batch);
				boolean full = shape.isFullBox();
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int z = part.minZ(); z <= part.maxZ(); z++) {
						for (int y = part.minY(); y <= part.maxY(); y++) {
							if (full || (shape.contains(x, y, z) && FillMode.ALL.covers(shape, x, y, z))) {
								consumer.accept(x, y, z);
							}
						}
					}
				}
			}
		};
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Smooth snow

	/**
	 * Runs Axiom's own smooth snow (its private box variant, through a mixin invoker) and commits the region it would
	 * have pushed through our edit engine.
	 */
	public static JsonObject smoothSnow(Box box, EditEngine.Options options, String description, int maxBlocks, JobContext context)
			throws Exception {
		AxiomBridge.requireReady();
		ChunkedBlockRegion region = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			WorldReader reader = WorldReader.current();
			for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
				for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
					if (reader.chunk(cx, cz) == null) {
						throw new InvalidSpecException("Part of the box is in chunks the client has not loaded (outside the render "
								+ "distance), so nothing was changed. Move the player closer or make the box smaller.");
					}
				}
			}
			SelectionBuffer.AABB aabb = new SelectionBuffer.AABB(new BlockPos(box.minX(), box.minY(), box.minZ()),
					new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
			try {
				return PaintCapture.captureRegion(SmoothSnow.class, "doSmoothSnow",
						() -> SmoothSnowAccessor.axiommcp$smoothSnow(aabb));
			} finally {
				aabb.close();
			}
		}, CLIENT_TIMEOUT);
		if (region == null || region.isEmpty()) {
			JsonObject result = new JsonObject();
			result.addProperty("changed_blocks", 0);
			result.addProperty("note", "No snow to smooth in the box (smooth_snow reshapes existing snow layers). No history entry "
					+ "was created.");
			return result;
		}
		return GeometryAdapter.commitRegion(region, 0, 0, 0, null, options, description, maxBlocks, context);
	}
}
