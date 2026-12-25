package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.BiomeAdapter;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.PaintAdapter;
import io.github.duzzl.axiommcp.paint.GradientMath;
import io.github.duzzl.axiommcp.paint.PointsStroke;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.FillMode;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.JobReply;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Paint tools: paint, paint_noise, paint_gradient, autoshade, smooth_snow, set_biome, paint_biome.
 */
public final class PaintTools {
	private static final String COMMON = GeometryTools.COMMON;
	private static final String REPAINT = " Only existing (non-air) blocks are repainted; air stays air.";
	static final int MAX_POINT_LIGHTS = 16;

	private PaintTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerPaint(registry, jobs, config);
		registerPaintNoise(registry, jobs, config);
		registerPaintGradient(registry, jobs, config);
		registerAutoshade(registry, jobs, config);
		registerSmoothSnow(registry, jobs, config);
		registerSetBiome(registry, jobs, config);
		registerPaintBiome(registry, jobs, config);
	}

	// ---------------------------------------------------------------------------------------------------------------

	private static Schema finishProperties(Schema schema) {
		return schema
				.property("surface_only", Schema.bool().defaultValue(false)
						.description("Only repaint visible surface blocks (at least one neighbour without collision, e.g. air or "
								+ "plants); hidden blocks inside stay. Default false."))
				.property("copy_properties", Schema.bool().defaultValue(false)
						.description("Keep the properties the new block shares with the old one (stair facing, slab type, log axis, "
								+ "waterlogged ...). Default false."))
				.property("type_replace", Schema.bool().defaultValue(false)
						.description("Swap the material family instead: each palette block must be a family base block (e.g. "
								+ "\"spruce_planks\"); stairs stay stairs, slabs stay slabs (Axiom's type replace). Default false."));
	}

	private static PaintAdapter.Finish readFinish(JsonObject args, List<BlockState> blocks) {
		boolean typeReplace = EditSchemas.bool(args, "type_replace", false);
		if (typeReplace) {
			PaintAdapter.requireFamilies(blocks);
		}
		return new PaintAdapter.Finish(EditSchemas.bool(args, "surface_only", false), EditSchemas.bool(args, "copy_properties", false),
				typeReplace);
	}

	private static List<BlockState> states(Palette<BlockState> palette) {
		List<BlockState> list = new ArrayList<>();
		palette.entries().forEach(entry -> list.add(entry.block()));
		return list;
	}

	private static double[] weights(Palette<BlockState> palette) {
		return palette.entries().stream().mapToDouble(Palette.Entry::weight).toArray();
	}

	private static int seed32(JsonObject args) {
		long seed = EditSchemas.seed(args);
		return (int) (seed ^ (seed >>> 32));
	}

	// ---------------------------------------------------------------------------------------------------------------

	private static void registerPaint(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(finishProperties(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("palette", EditSchemas.palette("Block(s) to paint with."))
				.property("seed", EditSchemas.seedProperty())))
				.required("target", "palette");
		registry.tool(new Tool("paint", "Paint",
				"Repaints the existing blocks of a target with a palette, keeping the shape (Axiom's painter). Example: weather the "
						+ "surface of a wall {\"target\":{\"box\":{...}},\"palette\":[{\"block\":\"stone_bricks\",\"weight\":3},"
						+ "{\"block\":\"cracked_stone_bricks\",\"weight\":1}],\"surface_only\":true}. Use replace to change only "
						+ "some block types." + REPAINT + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					PaintAdapter.Finish finish = readFinish(args, states(palette));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = EditTools.shape(target, config);
					String note = "paint " + palette.describe(Blocks::id) + " in " + shape.describe();
					return EditTools.submit(jobs, "paint", note, args, context -> EditEngine.run(EditEngine.shapeSource(shape, FillMode.ALL),
							PaintAdapter.painter(palette::pick, finish), options, note, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerPaintNoise(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema scale = Schema.pointOrArray(Schema.integer().minimum(1).maximum(256), Schema.integer().minimum(1).maximum(256));
		Schema schema = EditSchemas.editOptions(finishProperties(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("palette", EditSchemas.palette("Blocks in order of increasing noise value; weight = share."))
				.property("noise", Schema.string().enumValues(PaintAdapter.NOISE_TYPES.toArray(String[]::new)).defaultValue("simplex")
						.description("Noise type: simplex (smooth blobs), voronoi_edges (cell borders, cracks), worley (cells), "
								+ "metaball (round blobs), white (per-block random), splatter (spots). Default simplex."))
				.property("scale", Schema.integer().minimum(1).maximum(256).defaultValue(8)
						.description("Feature size in blocks (1..256, default 8). Ignored by white noise."))
				.property("scale_xyz", scale.description("Different feature sizes per axis [x, y, z] (anisotropic), e.g. "
						+ "[16, 2, 16] for flat layers. Overrides scale."))
				.property("octaves", Schema.integer().minimum(1).maximum(8)
						.description("Layers of finer detail added on top (fractal noise, 1..8). Omitted: Axiom's noise painter default."))
				.property("lacunarity", Schema.number().minimum(1).maximum(4)
						.description("Size ratio between octaves. Omitted: Axiom's default."))
				.property("gain", Schema.number().minimum(0).maximum(1)
						.description("Strength ratio between octaves. Omitted: Axiom's default."))
				.property("jitter", Schema.number().minimum(0).maximum(1)
						.description("Cell randomness for voronoi_edges, worley, metaball and splatter (0 = grid, 1 = random). "
								+ "Omitted: Axiom's default."))
				.property("metaball_range", Schema.number().minimum(0.1).maximum(4)
						.description("Blob size for metaball noise. Omitted: Axiom's default."))
				.property("worley_factors", Schema.array(Schema.number().minimum(-4).maximum(4)).minItems(3).maxItems(3)
						.description("Worley mix of the distances to the 1st, 2nd and 3rd closest cell point. Omitted: Axiom's default."))
				.property("two_d", Schema.bool().defaultValue(false)
						.description("2D noise on x/z: every column gets the same block at all heights. Default false (3D)."))
				.property("mode", Schema.string().enumValues("shares", "thresholds").defaultValue("shares")
						.description("shares (default): the noise distribution is sampled first, so each block covers its share of "
								+ "the positions. thresholds: each block covers its share of the noise value range (uneven results, "
								+ "like Axiom's threshold mode)."))
				.property("seed", EditSchemas.seedProperty())))
				.required("target", "palette");
		registry.tool(new Tool("paint_noise", "Paint noise",
				"Repaints the blocks of a target with Axiom's noise painter: natural-looking patches of several blocks. Example: "
						+ "rocky ground {\"target\":{\"box\":{...}},\"palette\":[{\"block\":\"stone\",\"weight\":5},{\"block\":"
						+ "\"andesite\",\"weight\":3},{\"block\":\"cobblestone\",\"weight\":2}],\"scale\":6,\"surface_only\":true}."
						+ REPAINT + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), 0);
					List<BlockState> blocks = states(palette);
					PaintAdapter.Finish finish = readFinish(args, blocks);
					String noiseName = args.has("noise") ? args.get("noise").getAsString().toLowerCase(Locale.ROOT) : "simplex";
					int type = PaintAdapter.NOISE_TYPES.indexOf(noiseName);
					if (type < 0) {
						throw new ToolException("noise must be one of " + String.join(", ", PaintAdapter.NOISE_TYPES));
					}
					int[] scales;
					boolean anisotropic = args.has("scale_xyz");
					if (anisotropic) {
						scales = TargetSpec.point(args.get("scale_xyz"), "scale_xyz");
						for (int value : scales) {
							if (value < 1 || value > 256) {
								throw new ToolException("scale_xyz values must be between 1 and 256");
							}
						}
					} else {
						int value = EditSchemas.integer(args, "scale", 8);
						scales = new int[]{value, value, value};
					}
					// Only the settings the caller gave go to Axiom; its loadSettings keeps its own defaults for the rest.
					float[] worley = null;
					if (given(args, "worley_factors")) {
						JsonArray array = args.getAsJsonArray("worley_factors");
						worley = new float[3];
						for (int i = 0; i < 3; i++) {
							worley[i] = array.get(i).getAsFloat();
						}
					}
					boolean thresholds = args.has("mode") && args.get("mode").getAsString().equalsIgnoreCase("thresholds");
					// Axiom's 2D mode reads the noise scale for the z axis from its "y" scale.
					int[] axiomScale = EditSchemas.bool(args, "two_d", false) ? new int[]{scales[0], scales[2], scales[2]} : scales;
					var spec = new PaintAdapter.NoiseSpec(type, axiomScale, anisotropic, !EditSchemas.bool(args, "two_d", false), seed32(args),
							given(args, "octaves") ? Integer.valueOf(EditSchemas.integer(args, "octaves", 1)) : null,
							optionalFloat(args, "lacunarity"), optionalFloat(args, "gain"), optionalFloat(args, "jitter"), worley,
							optionalFloat(args, "metaball_range"), !thresholds,
							blocks, weights(palette));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = EditTools.shape(target, config);
					String note = "paint " + noiseName + " noise " + palette.describe(Blocks::id) + " in " + shape.describe();
					return EditTools.submit(jobs, "paint_noise", note, args, context -> {
						PaintAdapter.Picker picker = PaintAdapter.noisePicker(spec, context);
						return EditEngine.run(EditEngine.shapeSource(shape, FillMode.ALL), PaintAdapter.painter(picker, finish), options, note,
								config.limits.maxBlocksPerEdit, context);
					});
				}));
	}

	private static void registerPaintGradient(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(finishProperties(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("from", EditSchemas.point("Block where the gradient starts (first palette block)."))
				.property("to", EditSchemas.point("Block where it ends (last palette block)."))
				.property("palette", EditSchemas.palette("Blocks in gradient order from 'from' to 'to'; with dither nearest the weights "
						+ "set the band widths."))
				.property("shape", Schema.string().enumValues("plane", "sphere").defaultValue("plane")
						.description("plane (default): bands perpendicular to the from-to line. sphere: rings around 'from' with "
								+ "radius |to - from|."))
				.property("dither", Schema.string().enumValues("nearest", "linear", "bezier").defaultValue("linear")
						.description("How neighbouring blocks meet: nearest = hard bands sized by the weights; linear (default) = the "
								+ "palette blocks sit at evenly spaced points from 'from' (first block) to 'to' (last block), and between two "
								+ "neighbouring points those two blocks are mixed randomly per block, the later one's share rising linearly "
								+ "from 0 to 100 %; bezier = soft, wide blends of several blocks. linear and bezier ignore weights."))
				.property("clamp", Schema.bool().defaultValue(true)
						.description("true (default): blocks before 'from' or beyond 'to' get the first/last block. false: they are "
								+ "left unchanged."))
				.property("seed", EditSchemas.seedProperty())))
				.required("target", "from", "to", "palette");
		registry.tool(new Tool("paint_gradient", "Paint gradient",
				"Repaints the blocks of a target with a gradient through an ordered palette (Axiom's gradient painter). Example: a "
						+ "tower fading from dark to light bottom to top {\"target\":{...},\"from\":[0,64,0],\"to\":[0,90,0],"
						+ "\"palette\":[{\"block\":\"deepslate_bricks\"},{\"block\":\"stone_bricks\"},{\"block\":\"andesite\"},"
						+ "{\"block\":\"diorite\"}],\"dither\":\"linear\"}."
						+ REPAINT + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), 0);
					List<BlockState> blocks = states(palette);
					PaintAdapter.Finish finish = readFinish(args, blocks);
					int[] from = TargetSpec.point(args.get("from"), "from");
					int[] to = TargetSpec.point(args.get("to"), "to");
					boolean sphere = args.has("shape") && args.get("shape").getAsString().equalsIgnoreCase("sphere");
					GradientMath math;
					GradientMath.Blend blend;
					try {
						math = new GradientMath(center(from), center(to), sphere, EditSchemas.bool(args, "clamp", true));
						blend = GradientMath.Blend.parse(args.has("dither") ? args.get("dither").getAsString() : "linear");
					} catch (IllegalArgumentException e) {
						throw new ToolException(e.getMessage());
					}
					PaintAdapter.Picker picker = PaintAdapter.gradientPicker(math, blend, blocks, weights(palette), seed32(args));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = EditTools.shape(target, config);
					String note = "gradient " + palette.describe(Blocks::id) + " in " + shape.describe();
					return EditTools.submit(jobs, "paint_gradient", note, args, context -> EditEngine.run(
							EditEngine.shapeSource(shape, FillMode.ALL), PaintAdapter.painter(picker, finish), options, note,
							config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerAutoshade(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema light = Schema.object()
				.property("position", EditSchemas.point("Light position [x, y, z]."))
				.property("intensity", Schema.number().minimum(0).maximum(1).defaultValue(1).description("0..1, default 1."))
				.required("position");
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("sun_shading", Schema.bool().defaultValue(true)
						.description("Shade by the direction a surface faces relative to the light. Default true."))
				.property("sun_yaw", Schema.number().minimum(-360).maximum(360).defaultValue(45)
						.description("Compass direction of the sun in Minecraft yaw degrees: 0 = south (+Z), 90 = west (-X), 180 = "
								+ "north, -90 = east. Default 45 (south-west)."))
				.property("sun_pitch", Schema.number().minimum(-90).maximum(90).defaultValue(45)
						.description("Height of the sun above the horizon in degrees (90 = straight above). Default 45."))
				.property("point_lights", Schema.array(light).minItems(1).maxItems(MAX_POINT_LIGHTS)
						.description("Light from points instead of the sun direction, e.g. a lantern. Optional."))
				.property("ambient_occlusion", Schema.bool().defaultValue(true)
						.description("Darken enclosed areas (corners, overhangs, crevices). Default true."))
				.property("global_illumination", Schema.number().minimum(0).maximum(1)
						.description("Minimum brightness 0..1 (Axiom's GI). Default 0.5 with the auto palette, 0 with a custom palette."))
				.property("dither", Schema.number().minimum(0).maximum(1).defaultValue(0.1)
						.description("Blue-noise dithering between shades, 0..1. Default 0.1."))
				.property("palette", Schema.stringOrArray(Schema.object()
								.property("block", Schema.string().maxLength(256))
								.property("weight", Schema.number().minimum(0).maximum(1_000_000))
								.required("block").alsoType("string").maxLength(256)).maxLength(256).minItems(1).maxItems(64)
						.description("\"auto\" (default): each block is replaced by the block of similar colour with the right "
								+ "lightness (Axiom's colour map). Or a custom list from darkest to lightest, e.g. [\"deepslate\", "
								+ "\"cobblestone\", \"stone\"] or weighted [{\"block\":\"deepslate\"},{\"block\":\"cobblestone\"},"
								+ "{\"block\":\"stone\",\"weight\":2}] (weight = share of the brightness range, default 1)."))
				.property("palette_filters", Schema.array(Schema.string().enumValues(PaintAdapter.PALETTE_FILTERS.keySet().toArray(String[]::new)))
						.maxItems(PaintAdapter.PALETTE_FILTERS.size())
						.description("Which blocks the auto palette may choose: solid, opaque, full_cube, same_texture (only blocks "
								+ "of the same texture set), no_ores, no_glazed_terracotta, no_tile_entities. Default [solid, opaque, "
								+ "full_cube, no_tile_entities].")))
				.required("target");
		registry.tool(new Tool("autoshade", "Autoshade",
				"Shades the visible surface of the blocks in a target like lighting: faces towards the sun get lighter blocks, "
						+ "faces away and enclosed corners darker ones (Axiom's autoshade). Works best on builds and terrain made of "
						+ "blocks with similar colours, e.g. a stone castle. Interior blocks are not changed." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					boolean sun = EditSchemas.bool(args, "sun_shading", true);
					boolean ambient = EditSchemas.bool(args, "ambient_occlusion", true);
					if (!sun && !ambient) {
						throw new ToolException("Enable sun_shading or ambient_occlusion (or both).");
					}
					List<PaintAdapter.PointLight> lights = new ArrayList<>();
					if (args.has("point_lights")) {
						for (JsonElement element : args.getAsJsonArray("point_lights")) {
							JsonObject object = element.getAsJsonObject();
							int[] position = TargetSpec.point(object.get("position"), "point_lights.position");
							double intensity = object.has("intensity") ? object.get("intensity").getAsDouble() : 1;
							lights.add(new PaintAdapter.PointLight(position[0] + 0.5, position[1] + 0.5, position[2] + 0.5, intensity));
						}
					}
					List<BlockState> custom = null;
					double[] customWeights = null;
					String paletteText = "auto";
					JsonElement paletteArg = args.get("palette");
					if (paletteArg != null && !(paletteArg.isJsonPrimitive() && paletteArg.getAsString().equalsIgnoreCase("auto"))) {
						Palette<BlockState> palette = Blocks.resolvePalette(paletteArg, 0);
						custom = states(palette);
						customWeights = weights(palette);
						paletteText = palette.describe(Blocks::id);
					}
					float gi = (float) number(args, "global_illumination", custom == null ? 0.5 : 0);
					int flags = PaintAdapter.DEFAULT_PALETTE_FLAGS;
					if (args.has("palette_filters")) {
						flags = 0;
						for (JsonElement element : args.getAsJsonArray("palette_filters")) {
							Integer bit = PaintAdapter.PALETTE_FILTERS.get(element.getAsString().toLowerCase(Locale.ROOT));
							if (bit == null) {
								throw new ToolException("Unknown palette filter '" + element.getAsString() + "'.");
							}
							flags |= bit;
						}
					}
					var spec = new PaintAdapter.AutoshadeSpec(sun, ambient, number(args, "sun_yaw", 45),
							number(args, "sun_pitch", 45), lights, gi, (float) number(args, "dither", 0.1),
							custom, customWeights, flags);
					EditEngine.Options options = EditSchemas.readOptions(args, false);
					Shape shape = EditTools.shape(target, config);
					String note = "autoshade (" + paletteText + ") " + shape.describe();
					return EditTools.submit(jobs, "autoshade", note, args, context -> PaintAdapter.autoshade(shape, spec, options, note,
							config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerSmoothSnow(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, "The bounding box of the target is used; it must contain the "
						+ "snow and the ground below it, at most limits.maxReadVolume (" + config.limits.maxReadVolume + ") blocks.")))
				.required("target");
		registry.tool(new Tool("smooth_snow", "Smooth snow",
				"Reshapes the existing snow layers in a box into smooth drifts that follow the terrain (Axiom's smooth snow). Place "
						+ "snow first (e.g. fill with snow on the surface), then smooth it." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Shape shape = EditTools.shape(target, config);
					var box = shape.bounds();
					if (box.volume() > config.limits.maxReadVolume) {
						throw new ToolException("The box has " + box.volume() + " blocks; at most " + config.limits.maxReadVolume
								+ " (limits.maxReadVolume). Split it.");
					}
					EditEngine.Options options = EditSchemas.readOptions(args, false);
					String note = "smooth snow " + shape.describe();
					return EditTools.submit(jobs, "smooth_snow", note, args, context -> PaintAdapter.smoothSnow(box, options, note,
							config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static Schema biomeOptions(Schema schema) {
		return schema
				.property("biome", Schema.string().maxLength(128)
						.description("Biome id, e.g. \"cherry_grove\", \"minecraft:snowy_plains\", \"mangrove_swamp\"."))
				.property("full_height", Schema.bool().defaultValue(false)
						.description("Change the whole height of every column the target touches (bedrock to build limit). Default "
								+ "false: only the target's own positions."))
				.property("dry_run", Schema.bool().defaultValue(false)
						.description("Report how many positions would change, without changing the world."))
				.property("description", EditSchemas.descriptionProperty())
				.property("wait_seconds", JobReply.waitProperty());
	}

	private static final String BIOME_COMMON = " Biomes are stored per block (each block position has its own biome). The "
			+ "change is one entry in Axiom's undo history (description starts with \"AI: \"); undo restores the old biomes. "
			+ "Grass, leaves, water and sky colours, weather and mob spawning follow the biome. Singleplayer only.";

	private static void registerSetBiome(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = biomeOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null)))
				.required("target", "biome");
		registry.tool(new Tool("set_biome", "Set biome",
				"Sets the biome of a target, e.g. turn a valley into a cherry grove {\"target\":{\"box\":{...}},\"biome\":"
						+ "\"cherry_grove\",\"full_height\":true}." + BIOME_COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Shape shape = EditTools.shape(target, config);
					return submitBiome(jobs, config, args, shape, "set_biome");
				}));
	}

	private static void registerPaintBiome(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = biomeOptions(Schema.object()
				.property("points", Schema.array(EditSchemas.point("Point [x, y, z].")).minItems(1).maxItems(PointsStroke.MAX_POINTS)
						.description("Brush path: one point for a single dab, or a polyline the brush is swept along."))
				.property("radius", Schema.number().minimum(0).maximum(PointsStroke.MAX_RADIUS).defaultValue(4)
						.description("Brush radius in blocks (default 4).")))
				.required("points", "biome");
		registry.tool(new Tool("paint_biome", "Paint biome",
				"Paints a biome with a round brush along a path of points (Axiom's biome painter), e.g. a strip of mushroom fields "
						+ "along a river {\"points\":[[0,64,0],[20,64,5],[40,63,0]],\"radius\":6,\"biome\":\"mushroom_fields\","
						+ "\"full_height\":true}." + BIOME_COMMON,
				schema.build(), false,
				args -> {
					List<int[]> points = new ArrayList<>();
					for (JsonElement element : args.getAsJsonArray("points")) {
						points.add(TargetSpec.point(element, "points"));
					}
					Shape shape = new PointsStroke(points, number(args, "radius", 4));
					return submitBiome(jobs, config, args, shape, "paint_biome");
				}));
	}

	private static io.github.duzzl.mcpcore.tools.ToolResult submitBiome(JobManager jobs, AxiomMcpConfig config, JsonObject args,
																			  Shape shape, String type) throws ToolException {
		String biome = args.get("biome").getAsString();
		boolean fullHeight = EditSchemas.bool(args, "full_height", false);
		boolean dryRun = EditSchemas.bool(args, "dry_run", false);
		// Axiom applies the whole change in one push on the client thread, so it gets the read limit like the other
		// single-shot Axiom helpers, not 4 x maxBlocksPerEdit.
		long maxPositions = Math.min((long) config.limits.maxBlocksPerEdit * 4L, config.limits.maxReadVolume);
		String note = "biome " + biome + " in " + shape.describe() + (fullHeight ? " (full height)" : "");
		String label = EditSchemas.label(args);
		return EditTools.submit(jobs, type, note, args, context -> BiomeAdapter.setBiome(shape, biome, fullHeight, dryRun, maxPositions,
				label != null ? label : note, context));
	}

	private static double[] center(int[] point) {
		return new double[]{point[0] + 0.5, point[1] + 0.5, point[2] + 0.5};
	}

	private static boolean given(JsonObject args, String name) {
		return args.has(name) && !args.get(name).isJsonNull();
	}

	/** The value of an optional number argument, or null when the caller did not give it. */
	private static Float optionalFloat(JsonObject args, String name) {
		return given(args, name) ? (float) number(args, name, 0) : null;
	}

	static double number(JsonObject args, String name, double fallback) {
		JsonElement value = args.get(name);
		if (value == null || value.isJsonNull()) {
			return fallback;
		}
		double number = value.getAsDouble();
		if (!Double.isFinite(number)) {
			throw new InvalidSpecException(name + " must be a finite number");
		}
		return number;
	}
}
