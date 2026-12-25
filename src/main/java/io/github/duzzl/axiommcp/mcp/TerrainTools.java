package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.LevelPin;
import io.github.duzzl.axiommcp.integration.TerrainAdapter;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.BrushSpec;
import io.github.duzzl.axiommcp.world.EnclosureField;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.PolylineLimits;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.axiommcp.world.TerrainMath;
import io.github.duzzl.mcpcore.JobReply;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.Job;
import io.github.duzzl.mcpcore.jobs.JobLimitException;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.jobs.JobTask;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import io.github.duzzl.mcpcore.tools.ToolResult;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * Terrain sculpting and modification tools: sculpt, smooth, roughen, distort, elevation, slope, rock, weld, melt,
 * blend, shatter, extrude, floodfill, and fluid_ball.
 */
public final class TerrainTools {
	private static final int MAX_POINTS = 64;
	private static final String COMMON = " Records one undoable Axiom history entry (prefix \"AI: \") and obeys "
			+ "limits.maxBlocksPerEdit, mask, keep_existing, replace_only, and dry_run. Singleplayer only.";

	private TerrainTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerSculpt(registry, jobs, config);
		registerSmooth(registry, jobs, config);
		registerRoughen(registry, jobs, config);
		registerDistort(registry, jobs, config);
		registerElevation(registry, jobs, config);
		registerSlope(registry, jobs, config);
		registerRock(registry, jobs, config);
		registerWeld(registry, jobs, config);
		registerMelt(registry, jobs, config);
		registerBlend(registry, jobs, config);
		registerShatter(registry, jobs, config);
		registerExtrude(registry, jobs, config);
		registerFloodfill(registry, jobs, config);
		registerFluidBall(registry, jobs, config);
	}

	private static void registerSculpt(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(EnumSet.of(TargetSpec.Kind.STROKE),
						"Brush stroke only (one point = single dab) with a sphere brush; radius is clamped to 1..32. Region "
								+ "targets and other brush shapes are rejected (Axiom's sculpt tool works with a sphere along a stroke)."))
				.property("mode", Schema.string().enumValues("add", "subtract").defaultValue("add")
						.description("add (default): extrude clay outward along the surface normal; subtract: carve inward to air."))
				.property("strength", Schema.number().minimum(0.1).maximum(3.0).defaultValue(0.5)
						.description("Displacement multiplier along the surface normal (0.1..3.0, default 0.5)."))
				.property("lock_y", Schema.bool().defaultValue(false)
						.description("Restrict sculpting strictly to the vertical Y axis. Default false."))
				.property("denoise", Schema.bool().defaultValue(true)
						.description("Apply a light Gaussian denoise pass to remove stray isolated voxels. Default true."))
				.property("palette", EditSchemas.palette("Optional override block(s) in add mode. Omit to preserve existing surface blocks."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("sculpt", "Sculpt terrain",
				"Clay-like sculpting brush (runs Axiom's sculpt tool) that builds up (add) or carves (subtract) terrain along its "
						+ "local surface normal, one dab per block step of the stroke, preserving existing block materials unless "
						+ "palette is given. Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,64,0],[12,64,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":6}}},\"mode\":\"add\",\"strength\":0.6}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", EnumSet.of(TargetSpec.Kind.STROKE));
					boolean subtract = "subtract".equalsIgnoreCase(str(args, "mode", "add"));
					double strength = clamp(EditSchemas.number(args, "strength", 0.5), 0.1, 3.0);
					boolean lockY = EditSchemas.bool(args, "lock_y", false);
					boolean denoise = EditSchemas.bool(args, "denoise", true);
					Palette<BlockState> palette = args.has("palette") && !args.get("palette").isJsonNull()
							? Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args))
							: null;
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "sculpt", "sculpt " + (subtract ? "subtract" : "add"), args,
							ctx -> TerrainAdapter.sculpt(target, subtract, strength, lockY, denoise, palette, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerSmooth(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property(EditSchemas.FILL_PALETTE, EditSchemas.fillPaletteProperty())
				.property("target", EditSchemas.target(TargetSpec.ALL,
						"Brush stroke (brush radius and height at most 32) or box/sphere/cylinder/selection (a region of at most "
								+ "150000 positions is smoothed as one brush dab covering it)."))
				.property("strength", Schema.number().minimum(0.75).maximum(10.0).defaultValue(2.0)
						.description("Gaussian blur standard deviation in blocks (0.75..10.0, default 2.0). Higher = smoother."))
				.property("mode", Schema.string().enumValues("normal", "grow", "melt").defaultValue("normal")
						.description("normal (default): both adds and removes while preserving volume; grow: only adds; melt: only removes."))
				.property("block_ratio", Schema.number().minimum(0.05).maximum(2.0).defaultValue(1.0)
						.description("Target solid-block ratio relative to original solid count (0.05..2.0, default 1.0 = volume preserving)."))
				.property("fix_edges", Schema.bool().defaultValue(true)
						.description("Taper blur radius near brush edges to prevent sharp seams. Default true."))
				.property("iterations", Schema.integer().minimum(1).maximum(4).defaultValue(1)
						.description("Number of smoothing passes (1..4, default 1). Each pass is its own history entry; dry_run previews the first pass only.")))
				.required("target");
		registry.tool(new Tool("smooth", "Smooth terrain",
				"Volume-preserving Gaussian terrain smoothing (Axiom SmoothTool) that softens stepped hills, cliffs, and blocky shapes "
						+ "while keeping original block materials in place. Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,68,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":8}}},\"strength\":2.5,\"mode\":\"normal\",\"fix_edges\":true}. "
						+ "Loaded chunks: the brush plus the margin Axiom's smooth tool reads around it (its blur kernel, 2 x strength "
						+ "rounded up, at most 16: 2 blocks at strength 1, 4 at 2, 10 at 5, 16 at 10) must be in loaded chunks; the result reports it "
						+ "as read_margin_blocks, and a refusal names the checked bounds and chunk range."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					float strength = (float) clamp(EditSchemas.number(args, "strength", 2.0), 0.75, 10.0);
					int modeCode = switch (str(args, "mode", "normal").toLowerCase(Locale.ROOT)) {
						case "melt" -> 0;
						case "grow" -> 2;
						default -> 1;
					};
					float blockRatio = (float) clamp(EditSchemas.number(args, "block_ratio", 1.0), 0.05, 2.0);
					boolean fixEdges = EditSchemas.bool(args, "fix_edges", true);
					int iterations = clampInt(EditSchemas.integer(args, "iterations", 1), 1, 4);
					EditEngine.Options options = EditSchemas.withFillPalette(EditSchemas.readOptions(args, true), args);
					return submit(jobs, "smooth", "smooth s=" + strength, args,
							ctx -> TerrainAdapter.smooth(target, strength, modeCode, blockRatio, fixEdges, iterations, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerRoughen(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property(EditSchemas.FILL_PALETTE, EditSchemas.fillPaletteProperty())
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("ratio", Schema.number().minimum(0.01).maximum(1.0).defaultValue(0.2)
						.description("Fraction of exposed surface voxels to erode/accrete (0.01..1.0, default 0.2)."))
				.property("min_faces", Schema.integer().minimum(1).maximum(4).defaultValue(1)
						.description("Minimum exposed faces required to mutate a voxel (1..4, default 1; higher targets sharp corners)."))
				.property("add", Schema.bool().defaultValue(true)
						.description("Allow adding surface blocks onto exposed air neighbors. Default true."))
				.property("remove", Schema.bool().defaultValue(true)
						.description("Allow eroding exposed solid surface blocks to air. Default true.")))
				.required("target");
		registry.tool(new Tool("roughen", "Roughen surface",
				"Adds natural organic irregularity to smooth hills, cliffs, or ruined stone surfaces by stochastically eroding and "
						+ "accreting exposed surface blocks biased toward corners and crevices (runs Axiom's roughen tool, which is random each "
						+ "call: there is no seed). Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,68,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":7}}},\"ratio\":0.25,\"min_faces\":1}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					double ratio = clamp(EditSchemas.number(args, "ratio", 0.2), 0.01, 1.0);
					int minFaces = clampInt(EditSchemas.integer(args, "min_faces", 1), 1, 4);
					boolean add = EditSchemas.bool(args, "add", true);
					boolean remove = EditSchemas.bool(args, "remove", true);
					if (!add && !remove) {
						throw new InvalidSpecException("At least one of add or remove must be true.");
					}
					EditEngine.Options options = EditSchemas.withFillPalette(EditSchemas.readOptions(args, true), args);
					return submit(jobs, "roughen", "roughen", args,
							ctx -> TerrainAdapter.roughen(target, ratio, minFaces, add, remove, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerDistort(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property(EditSchemas.FILL_PALETTE, EditSchemas.fillPaletteProperty())
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("scale", Schema.integer().minimum(2).maximum(32).defaultValue(16)
						.description("OpenSimplex warp wavelength in blocks (2..32, default 16). Larger = broader bends."))
				.property("strength", Schema.number().minimum(0.1).maximum(16.0).defaultValue(2.0)
						.description("Uniform warp amplitude factor (0.1..16.0, default 2.0)."))
				.property("strength_x", Schema.number().minimum(0.0).maximum(16.0)
						.description("Optional X-axis warp amplitude override (0..16)."))
				.property("strength_y", Schema.number().minimum(0.0).maximum(16.0)
						.description("Optional Y-axis warp amplitude override (0..16)."))
				.property("strength_z", Schema.number().minimum(0.0).maximum(16.0)
						.description("Optional Z-axis warp amplitude override (0..16)."))
				.property("iterations", Schema.integer().minimum(1).maximum(5).defaultValue(2)
						.description("Number of chained OpenSimplex domain-warp passes (1..5, default 2)."))
				.property("smooth_edges", Schema.bool().defaultValue(true)
						.description("Taper warp displacement to zero near the outer boundary of the target. Default true."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("distort", "Distort terrain",
				"Warps terrain, cliffs, arches, or structures organically using Axiom's iterated 3D OpenSimplex domain warp with "
						+ "smooth 3x3x3 resampling. Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,68,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":8}}},\"scale\":12,\"strength\":2.5,\"iterations\":2}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					int scale = clampInt(EditSchemas.integer(args, "scale", 16), 2, 32);
					double base = clamp(EditSchemas.number(args, "strength", 2.0), 0.1, 16.0);
					double sx = args.has("strength_x") ? clamp(EditSchemas.number(args, "strength_x", base), 0.0, 16.0) : base;
					double sy = args.has("strength_y") ? clamp(EditSchemas.number(args, "strength_y", base), 0.0, 16.0) : base;
					double sz = args.has("strength_z") ? clamp(EditSchemas.number(args, "strength_z", base), 0.0, 16.0) : base;
					int iterations = clampInt(EditSchemas.integer(args, "iterations", 2), 1, 5);
					boolean smoothEdges = EditSchemas.bool(args, "smooth_edges", true);
					int seed = (int) EditSchemas.seed(args);
					EditEngine.Options options = EditSchemas.withFillPalette(EditSchemas.readOptions(args, true), args);
					return submit(jobs, "distort", "distort", args,
							ctx -> TerrainAdapter.distort(target, scale, sx, sy, sz, iterations, smoothEdges, seed, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerElevation(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property(EditSchemas.FILL_PALETTE, EditSchemas.fillPaletteProperty())
				.property("points", Schema.array(EditSchemas.point("Column center [x, y, z] near the surface."))
						.minItems(1).maxItems(MAX_POINTS)
						.description("One point for a circular stamp, or multiple points for a raised/lowered ridge or valley (1.." + MAX_POINTS + ")."))
				.property("mode", Schema.string().enumValues("raise", "lower", "flatten", "flatten_up", "flatten_down")
						.defaultValue("raise")
						.description("raise (default), lower, flatten (toward target_y by up to amount), flatten_up (only raise toward target_y) or flatten_down (only lower toward target_y)."))
				.property("radius", Schema.integer().minimum(1).maximum(32).defaultValue(8)
						.description("Horizontal brush radius in blocks (1..32, default 8)."))
				.property("amount", Schema.integer().minimum(0).maximum(64).defaultValue(6)
						.description("Maximum height change in blocks at the brush center (0..64, default 6). Used by raise, lower, and flatten modes."))
				.property("target_y", Schema.integer().minimum(-2048).maximum(2048)
						.description("Target Y height for flatten/flatten_up/flatten_down. Defaults to points[0].y."))
				.property("y_limit", Schema.integer().minimum(1).maximum(64).defaultValue(32)
						.description("Vertical search window +/-y_limit around each point's Y to locate the terrain surface (1..64, default 32). Give each point a Y near the real surface: if the surface is more than y_limit above the point, the top of the window (inside the ground) is taken as the surface."))
				.property("falloff", Schema.string().enumValues(TerrainMath.Falloff.ids()).defaultValue("circular")
						.description("Radial falloff curve: constant, circular (default), linear, plateau, smooth, or sharp."))
				.property("smoothing", Schema.number().minimum(0.0).maximum(1.0).defaultValue(1.0)
						.description("HeightmapApplier column-transition smoothing (0..1, default 1.0)."))
				.property("heightmap", Schema.string().enumValues(TerrainMath.BUNDLED_HEIGHTMAPS.toArray(String[]::new))
						.description("Optional bundled Axiom heightmap image multiplied with the falloff curve (e.g. \"dunes/simple_50\", \"realworld/matterhorn\", \"procedural/rocky\")."))
				.property("rotation", Schema.number().minimum(-360).maximum(360).defaultValue(0)
						.description("Clockwise rotation in degrees for the optional heightmap stamp. Default 0.")))
				.required("points");
		registry.tool(new Tool("elevation", "Elevate terrain",
				"Raises, lowers, flattens, or sets terrain surface heights using Axiom's HeightmapApplier and falloff curves "
						+ "(plus optional bundled Axiom heightmap stamps). Preserves surface layering (grass/dirt/stone) and lifts foliage. "
						+ "Example: {\"points\":[[0,64,0]],\"mode\":\"raise\",\"radius\":10,\"amount\":8,\"falloff\":\"smooth\"} or with a stamp: "
						+ "{\"points\":[[0,64,0]],\"mode\":\"raise\",\"radius\":16,\"amount\":12,\"heightmap\":\"realworld/matterhorn\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					List<int[]> points = readPoints(args, "points");
					TerrainAdapter.ElevationMode mode = TerrainAdapter.ElevationMode.parse(str(args, "mode", "raise"));
					int radius = clampInt(EditSchemas.integer(args, "radius", 8), 1, 32);
					int amount = clampInt(EditSchemas.integer(args, "amount", 6), 0, 64);
					Integer targetY = args.has("target_y") && !args.get("target_y").isJsonNull()
							? EditSchemas.integer(args, "target_y", points.getFirst()[1])
							: null;
					int yLimit = clampInt(EditSchemas.integer(args, "y_limit", 32), 1, 64);
					TerrainMath.Falloff falloff = TerrainMath.Falloff.parse(str(args, "falloff", "circular"));
					float smoothing = (float) clamp(EditSchemas.number(args, "smoothing", 1.0), 0.0, 1.0);
					String heightmap = args.has("heightmap") && !args.get("heightmap").isJsonNull()
							? args.get("heightmap").getAsString()
							: null;
					if (heightmap != null) {
						TerrainMath.resolveBundledHeightmap(heightmap); // validate early
					}
					double rotation = EditSchemas.number(args, "rotation", 0.0);
					EditEngine.Options options = EditSchemas.withFillPalette(EditSchemas.readOptions(args, true), args);
					return submit(jobs, "elevation", "elevation " + mode.name().toLowerCase(Locale.ROOT), args,
							ctx -> TerrainAdapter.elevation(points, mode, radius, amount, targetY, yLimit, falloff, smoothing,
									heightmap, rotation, options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerSlope(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property(EditSchemas.FILL_PALETTE, EditSchemas.fillPaletteProperty())
				.property("from", EditSchemas.point("First 3D anchor point [x, y, z] (apex for cone)."))
				.property("to", EditSchemas.point("Second 3D anchor point [x, y, z] defining the plane inclination or cone slope."))
				.property("points", Schema.array(EditSchemas.point("Optional horizontal stroke point [x, y, z].")).minItems(1).maxItems(MAX_POINTS)
						.description("Optional stroke path over which to apply the slope surface. Defaults to from->to for plane, or centered at from for cone."))
				.property("shape", Schema.string().enumValues("plane", "cone").defaultValue("plane")
						.description("plane (default): inclined ramp through from and to; cone: conical peak or crater centered at from passing through to."))
				.property("mode", Schema.string().enumValues("raise_and_lower", "raise", "lower").defaultValue("raise_and_lower")
						.description("raise_and_lower (default): move terrain both up and down to the surface; raise: only raise; lower: only carve down."))
				.property("radius", Schema.integer().minimum(1).maximum(32).defaultValue(8)
						.description("Horizontal brush radius in blocks (1..32, default 8). For cone with no custom points, expands up to horizontal distance(from, to) capped at 32."))
				.property("y_limit", Schema.integer().minimum(1).maximum(64).defaultValue(48)
						.description("Vertical surface search window +/-y_limit (1..64, default 48). Give each point a Y near the real surface: if the surface is more than y_limit above the point, the top of the window (inside the ground) is taken as the surface."))
				.property("falloff", Schema.string().enumValues(TerrainMath.Falloff.ids()).defaultValue("circular")
						.description("Radial falloff curve: constant, circular (default), linear, plateau, smooth, or sharp."))
				.property("smoothing", Schema.number().minimum(0.0).maximum(1.0).defaultValue(1.0)
						.description("HeightmapApplier smoothing (0..1, default 1.0).")))
				.required("from", "to");
		registry.tool(new Tool("slope", "Slope terrain",
				"Shapes terrain into a smooth inclined ramp (plane) or conical hill/crater (cone) defined by two 3D points using "
						+ "Axiom's HeightmapApplier with falloff. Example: "
						+ "{\"from\":[0,64,0],\"to\":[12,72,0],\"shape\":\"plane\",\"radius\":6,\"falloff\":\"linear\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					int[] from = TargetSpec.point(args.get("from"), "from");
					int[] to = TargetSpec.point(args.get("to"), "to");
					PolylineLimits.check(List.of(from, to), "from/to");
					List<int[]> points = args.has("points") && !args.get("points").isJsonNull() ? readPoints(args, "points") : null;
					boolean cone = "cone".equalsIgnoreCase(str(args, "shape", "plane"));
					int modeCode = switch (str(args, "mode", "raise_and_lower").toLowerCase(Locale.ROOT)) {
						case "raise" -> 0;
						case "lower" -> 1;
						default -> 2;
					};
					int radius = clampInt(EditSchemas.integer(args, "radius", 8), 1, 32);
					int yLimit = clampInt(EditSchemas.integer(args, "y_limit", 48), 1, 64);
					TerrainMath.Falloff falloff = TerrainMath.Falloff.parse(str(args, "falloff", "circular"));
					float smoothing = (float) clamp(EditSchemas.number(args, "smoothing", 1.0), 0.0, 1.0);
					EditEngine.Options options = EditSchemas.withFillPalette(EditSchemas.readOptions(args, true), args);
					return submit(jobs, "slope", "slope " + (cone ? "cone" : "plane"), args,
							ctx -> TerrainAdapter.slope(from, to, points, cone, modeCode, radius, yLimit, falloff, smoothing,
									options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerRock(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("palette", EditSchemas.palette("Block(s) for the generated rock. Default \"stone\"."))
				.property("noise_radius", Schema.integer().minimum(2).maximum(30).defaultValue(5)
						.description("Simplex noise wavelength in blocks (2..30, default 5)."))
				.property("noisiness", Schema.number().minimum(0.0).maximum(1.0).defaultValue(0.5)
						.description("Noise modulation strength (0 = pure brush shape, 1 = craggy/blobby; default 0.5)."))
				.property("smoothing", Schema.number().minimum(0.0).maximum(5.0).defaultValue(2.0)
						.description("Gaussian smoothing stddev (0..5, default 2.0; 0 disables smoothing/meld passes)."))
				.property("meld", Schema.number().minimum(0.0).maximum(3.0).defaultValue(2.0)
						.description("How strongly existing solid terrain pulls rock fillets onto itself (0..3, default 2.0)."))
				.property("replace_solid", Schema.bool().defaultValue(false)
						.description("Overwrite existing solid blocks where the rock overlaps them. Default false."))
				.property("extend_to_ground", Schema.bool().defaultValue(false)
						.description("Extend columns beneath placed rock down to solid ground (up to 255 blocks). Default false."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("rock", "Generate organic rock",
				"Generates noise-sculpted boulders, outcrops, and cliffs using Axiom's SimplexNoise and two-pass Gaussian melding "
						+ "so formations blend smoothly into existing terrain. Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,66,0],[6,69,4]],\"brush\":{\"shape\":\"sphere\",\"radius\":5}}},\"palette\":\"stone\",\"noisiness\":0.6,\"meld\":2.0,\"extend_to_ground\":true}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					long seed = EditSchemas.seed(args);
					Palette<BlockState> palette = args.has("palette") && !args.get("palette").isJsonNull()
							? Blocks.resolvePalette(args.get("palette"), seed)
							: Blocks.resolvePalette(new com.google.gson.JsonPrimitive("stone"), seed);
					int noiseRadius = clampInt(EditSchemas.integer(args, "noise_radius", 5), 2, 30);
					float noisiness = (float) clamp(EditSchemas.number(args, "noisiness", 0.5), 0.0, 1.0);
					float smoothing = (float) clamp(EditSchemas.number(args, "smoothing", 2.0), 0.0, 5.0);
					float meld = (float) clamp(EditSchemas.number(args, "meld", 2.0), 0.0, 3.0);
					boolean replaceSolid = EditSchemas.bool(args, "replace_solid", false);
					boolean extendToGround = EditSchemas.bool(args, "extend_to_ground", false);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "rock", "rock", args,
							ctx -> TerrainAdapter.rock(target, palette, noiseRadius, noisiness, smoothing, meld,
									replaceSolid, extendToGround, seed, options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerWeld(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("palette", EditSchemas.palette("Optional block(s) to weld seams with. Omit to copy the nearest solid block (stone if none within 3 blocks)."))
				.property("strength", Schema.number().minimum(1).maximum(EnclosureField.MAX_STRENGTH).defaultValue(EnclosureField.DEFAULT_WELD_STRENGTH)
						.description("Reach of the fillet: the largest radius, in blocks, of the cube around each empty position that is checked for "
								+ "enclosure (1..8, rounded to whole blocks, default 4). Every radius from 1 up counts, so narrow cracks are "
								+ "always sealed; at the default threshold a fillet along a tall inside edge reaches about 3/4 of the strength "
								+ "along each face, thinner on the diagonal (3 blocks up the wall and 3 out along the floor at the defaults)."))
				.property("threshold", Schema.number().minimum(0).maximum(1.0).defaultValue(EnclosureField.DEFAULT_WELD_THRESHOLD)
						.description("How enclosed an empty position must be to be filled (0..1, default 0.2): it is filled when more than "
								+ "0.5 + 0.25 x threshold of the cube around it is solid. Flat ground and flat walls are never above 0.5, "
								+ "an inside edge scores 0.58 to 0.72, a one-block crack 0.69 or more. Lower = thicker fillets that also catch "
								+ "low steps; higher = only deep notches and cracks."))
				.property("replace_solid", Schema.bool().defaultValue(false)
						.description("With a palette, solid target blocks that meet the same enclosure rule are repainted with it too: "
								+ "the ground and wall around and behind the seam (deep solid blocks always qualify), so the whole seam "
								+ "area shares the palette. Without a palette it has no effect. Default false: solid blocks never change."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("weld", "Weld concave seams",
				"Fills concave seams, gaps, cracks, and sharp 90-degree terrain/wall joints in the target with smooth fillets; only "
						+ "empty or non-solid positions in the target are filled (never removes anything). Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,65,0],[8,65,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"palette\":\"cobblestone\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					long seed = EditSchemas.seed(args);
					Palette<BlockState> palette = args.has("palette") && !args.get("palette").isJsonNull()
							? Blocks.resolvePalette(args.get("palette"), seed)
							: null;
					int strength = enclosureStrength(args, EnclosureField.DEFAULT_WELD_STRENGTH);
					double threshold = clamp(EditSchemas.number(args, "threshold", EnclosureField.DEFAULT_WELD_THRESHOLD), 0.0, 1.0);
					boolean replaceSolid = EditSchemas.bool(args, "replace_solid", false);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "weld", "weld", args,
							ctx -> TerrainAdapter.weld(target, palette, strength, threshold, replaceSolid, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerMelt(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("strength", Schema.number().minimum(1).maximum(EnclosureField.MAX_STRENGTH).defaultValue(EnclosureField.DEFAULT_MELT_STRENGTH)
						.description("Depth of the rounding: the largest radius, in blocks, of the cube around each solid block that is checked "
								+ "for exposure (1..8, rounded to whole blocks, default 2). Every radius from 1 up counts, so thin spikes always "
								+ "go. At the defaults outside edges and corners lose a one-block chamfer (a 6-block cube keeps 85 %, a "
								+ "10-block cube 94 %). Bigger = rounder, deeper erosion; from about 3 up, solid features narrower than about "
								+ "twice the strength melt substantially (strength 4 takes half of a 6-block cube)."))
				.property("threshold", Schema.number().minimum(0).maximum(1.0).defaultValue(EnclosureField.DEFAULT_MELT_THRESHOLD)
						.description("How exposed a solid block must be to be removed (0..1, default 0.5): it is removed when more than "
								+ "0.5 + 0.25 x threshold of the cube around it is not solid. A flat surface is never above 0.5, a long "
								+ "outside edge scores 0.58 (radius 1) to 0.72 (radius 8), a corner more, a spike or one-block pillar much "
								+ "more. Lower = deeper melt that also rounds low steps; higher = only thin spikes and sharp corners.")))
				.required("target");
		registry.tool(new Tool("melt", "Melt convex protrusions",
				"Erodes sharp convex corners, edges, spikes, and thin protrusions in the target to air (the inverse of weld); only "
						+ "solid positions in the target change (never adds anything). Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,70,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":5}}}}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					int strength = enclosureStrength(args, EnclosureField.DEFAULT_MELT_STRENGTH);
					double threshold = clamp(EditSchemas.number(args, "threshold", EnclosureField.DEFAULT_MELT_THRESHOLD), 0.0, 1.0);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "melt", "melt", args,
							ctx -> TerrainAdapter.melt(target, strength, threshold, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	/** Weld/melt strength: a cube radius in whole blocks (rounding keeps larger values never weaker). */
	private static int enclosureStrength(JsonObject args, int fallback) {
		double value = clamp(EditSchemas.number(args, "strength", fallback), 1.0, EnclosureField.MAX_STRENGTH);
		return (int) Math.round(value);
	}

	private static void registerBlend(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("mode", Schema.string().enumValues("spread", "warp").defaultValue("spread")
						.description("spread (default): stochastically swap neighboring surface blocks; warp: noise-advect existing blocks across the surface using ChamferClosestBlockMap."))
				.property("distance", Schema.integer().minimum(1).maximum(12).defaultValue(4)
						.description("Maximum swap/warp travel distance in blocks (1..12, default 4; capped to 8 in spread mode)."))
				.property("spread_power", Schema.number().minimum(0.01).maximum(1.0).defaultValue(0.75)
						.description("Distance bias for spread mode (0.01..1.0, default 0.75; higher favors longer swaps)."))
				.property("scale", Schema.integer().minimum(2).maximum(32).defaultValue(8)
						.description("Noise field cell size in blocks for warp mode (2..32, default 8)."))
				.property("surface_only", Schema.bool().defaultValue(true)
						.description("Only affect exposed surface blocks (with at least one non-solid neighbor). Default true."))
				.property("falloff", Schema.bool().defaultValue(false)
						.description("Scale blend distance down near the outer half of the brush. Default false."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("blend", "Blend surface materials",
				"Textures and softens transitions between adjacent surface materials by spreading (swapping) or noise-warping existing "
						+ "blocks into each other without introducing new block types. Example: "
						+ "{\"target\":{\"stroke\":{\"points\":[[0,64,0],[10,64,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":5}}},\"mode\":\"warp\",\"distance\":4,\"scale\":6}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					boolean warp = "warp".equalsIgnoreCase(str(args, "mode", "spread"));
					int rawDist = EditSchemas.integer(args, "distance", 4);
					int distance = clampInt(rawDist, 1, warp ? 12 : 8);
					float spreadPower = (float) clamp(EditSchemas.number(args, "spread_power", 0.75), 0.01, 1.0);
					int scale = clampInt(EditSchemas.integer(args, "scale", 8), 2, 32);
					boolean surfaceOnly = EditSchemas.bool(args, "surface_only", true);
					boolean falloff = EditSchemas.bool(args, "falloff", false);
					int seed = (int) EditSchemas.seed(args);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "blend", "blend " + (warp ? "warp" : "spread"), args,
							ctx -> TerrainAdapter.blend(target, warp, distance, spreadPower, scale, surfaceOnly, falloff, seed,
									options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerShatter(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.ALL, null))
				.property("mode", Schema.string().enumValues("carve", "replace").defaultValue("carve")
						.description("carve (default): carve cracks to air; replace: fill Voronoi crack veins with palette."))
				.property("palette", EditSchemas.palette("Replacement block(s) for cracks when mode is \"replace\"."))
				.property("scale", Schema.integer().minimum(2).maximum(50).defaultValue(8)
						.description("Voronoi cell size in blocks (2..50, default 8)."))
				.property("width", Schema.integer().minimum(1).maximum(8).defaultValue(1)
						.description("Crack width in blocks (1..8, default 1)."))
				.property("axis", Schema.string().enumValues("3d", "x", "y", "z").defaultValue("3d")
						.description("Crack projection: 3d (default), or extruded 2d cracks along x, y (vertical fissures), or z."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target");
		registry.tool(new Tool("shatter", "Shatter with Voronoi cracks",
				"Carves Voronoi fracture cracks/fissures or fills mosaic mineral veins through solid terrain and walls using Axiom's "
						+ "VoronoiEdgesNoise. Example: "
						+ "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[16,74,16]}},\"mode\":\"carve\",\"scale\":8,\"width\":1,\"axis\":\"y\"} or "
						+ "mode=\"replace\" with palette=\"gold_ore\"."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.ALL);
					boolean replace = "replace".equalsIgnoreCase(str(args, "mode", "carve"));
					long seed = EditSchemas.seed(args);
					Palette<BlockState> palette = null;
					if (replace) {
						if (!args.has("palette") || args.get("palette").isJsonNull()) {
							throw new InvalidSpecException("palette is required when mode is \"replace\".");
						}
						palette = Blocks.resolvePalette(args.get("palette"), seed);
					}
					int scale = clampInt(EditSchemas.integer(args, "scale", 8), 2, 50);
					int width = clampInt(EditSchemas.integer(args, "width", 1), 1, 8);
					int axis = switch (str(args, "axis", "3d").toLowerCase(Locale.ROOT)) {
						case "x" -> 1;
						case "y" -> 2;
						case "z" -> 3;
						default -> 0;
					};
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Palette<BlockState> finalPalette = palette;
					return submit(jobs, "shatter", "shatter " + (replace ? "replace" : "carve"), args,
							ctx -> TerrainAdapter.shatter(target, replace, finalPalette, scale, width, axis, seed, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerExtrude(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("start", EditSchemas.point("Non-air block on the exposed coplanar face to extrude [x, y, z]."))
				.property("direction", Schema.string().enumValues("north", "south", "east", "west", "up", "down")
						.description("Outward normal direction of the face to push or pull: north (-Z), south (+Z), east (+X), west (-X), up (+Y), down (-Y)."))
				.property("count", Schema.integer().minimum(1).maximum(32).defaultValue(1)
						.description("Number of layers to expand or shrink (1..32, default 1)."))
				.property("shrink", Schema.bool().defaultValue(false)
						.description("false (default): add layers outward (expand); true: remove layers inward (shrink)."))
				.property("displace", Schema.bool().defaultValue(false)
						.description("Move the face rather than duplicating it (clears vacated positions). Default false. "
								+ "When expanding with displace, Axiom moves the face by one layer and count is ignored."))
				.property("compare", Schema.string().enumValues("block", "state", "solid", "non_air").defaultValue("block")
						.description("How connected face blocks are matched: block (default, same block type), state (exact properties), solid (any colliding block), or non_air."))
				.property("corners", Schema.bool().defaultValue(false)
						.description("Include diagonal neighbors when flooding the coplanar face. Default false."))
				.property("limit", Schema.integer().minimum(1).maximum(50_000).defaultValue(10_000)
						.description("Maximum face blocks to flood (1..50000, default 10000).")))
				.required("start", "direction");
		registry.tool(new Tool("extrude", "Extrude or shrink face",
				"Pushes (expands) or pulls (shrinks) a coplanar exposed face starting from a block along a cardinal direction using "
						+ "Axiom's ExtrudeExpandTask/ExtrudeShrinkTask. Great for raising walls, thickening cliffs, or carving flat recesses. "
						+ "Example: {\"start\":[5,65,5],\"direction\":\"up\",\"count\":2,\"compare\":\"block\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					int[] start = TargetSpec.point(args.get("start"), "start");
					Direction dir = parseDirection(args.get("direction").getAsString());
					int count = clampInt(EditSchemas.integer(args, "count", 1), 1, 32);
					boolean shrink = EditSchemas.bool(args, "shrink", false);
					boolean displace = EditSchemas.bool(args, "displace", false);
					int compare = switch (str(args, "compare", "block").toLowerCase(Locale.ROOT)) {
						case "state" -> 1;
						case "solid" -> 2;
						case "non_air" -> 3;
						default -> 0;
					};
					boolean corners = EditSchemas.bool(args, "corners", false);
					int limit = clampInt(EditSchemas.integer(args, "limit", 10_000), 1, 50_000);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					return submit(jobs, "extrude", "extrude " + (shrink ? "shrink " : "") + dir.getName(), args,
							ctx -> TerrainAdapter.extrude(start, dir, count, shrink, displace, compare, corners, limit,
									options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	private static void registerFloodfill(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("start", EditSchemas.point("Starting air/replaceable block [x, y, z] inside the cavity or basin."))
				.property("palette", EditSchemas.palette("Block(s) to fill with. Omit when water=true; passing \"water\" automatically enables waterlogging mode."))
				.property("water", Schema.bool().defaultValue(false)
						.description("Fill with water and properly set waterlogged=true on waterloggable blocks (stairs, slabs, fences). Default false (auto-enabled if palette is \"water\")."))
				.property("up", Schema.bool().defaultValue(false)
						.description("Allow flood to propagate upward (+Y). Default false (fills up to the start Y water level)."))
				.property("down", Schema.bool().defaultValue(true)
						.description("Allow flood to propagate downward (-Y). Default true."))
				.property("horizontal", Schema.bool().defaultValue(true)
						.description("Allow flood to propagate horizontally (N/S/E/W). Default true."))
				.property("corners", Schema.bool().defaultValue(false)
						.description("Allow diagonal propagation across corners. Default false."))
				.property("limit", Schema.integer().minimum(1).maximum(200_000).defaultValue(10_000)
						.description("Maximum blocks to flood or inspect for leaks (1..200000, default 10000)."))
				.property("detect_leaks", Schema.bool().defaultValue(false)
						.description("When true, checks whether the cavity is enclosed within limit before filling; if a leak is found, changes nothing and returns leaked=true with leak_path."))
				.property("seed", EditSchemas.seedProperty()))
				.required("start");
		registry.tool(new Tool("floodfill", "Floodfill cavity or basin",
				"Fills an enclosed basin, lake, cave, or interior cavity starting from a point using Axiom's FloodfillTask or "
						+ "FloodfillWaterTask (with correct waterlogging). Enable detect_leaks=true to find gaps before filling. Example: "
						+ "{\"start\":[5,65,5],\"water\":true,\"detect_leaks\":true,\"limit\":5000}."
						+ COMMON,
				schema.build(), false,
				args -> {
					int[] start = TargetSpec.point(args.get("start"), "start");
					boolean water = EditSchemas.bool(args, "water", false);
					long seed = EditSchemas.seed(args);
					Palette<BlockState> palette = null;
					if (args.has("palette") && !args.get("palette").isJsonNull()) {
						var raw = args.get("palette");
						if (raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString()) {
							String s = raw.getAsString().trim().toLowerCase(Locale.ROOT);
							if (s.equals("water") || s.equals("minecraft:water")) {
								water = true;
							}
						}
						if (!water) {
							palette = Blocks.resolvePalette(raw, seed);
						}
					} else if (!water) {
						throw new InvalidSpecException("Provide palette (e.g. \"stone\" or \"water\") or set water: true.");
					}
					boolean up = EditSchemas.bool(args, "up", false);
					boolean down = EditSchemas.bool(args, "down", true);
					boolean horizontal = EditSchemas.bool(args, "horizontal", true);
					boolean corners = EditSchemas.bool(args, "corners", false);
					int limit = clampInt(EditSchemas.integer(args, "limit", 10_000), 1, 200_000);
					boolean detectLeaks = EditSchemas.bool(args, "detect_leaks", false);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					boolean finalWater = water;
					Palette<BlockState> finalPalette = palette;
					return submit(jobs, "floodfill", "floodfill " + (finalWater ? "water" : "blocks"), args,
							ctx -> TerrainAdapter.floodfill(start, finalPalette, finalWater, up, down, horizontal, corners,
									limit, detectLeaks, options, config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	/** Default and largest fluid_ball size cap (simulated fluid cells). */
	static final int FLUID_MAX_BLOCKS_DEFAULT = 2000;
	static final int FLUID_MAX_BLOCKS_CAP = 200_000;

	private static void registerFluidBall(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("points", Schema.array(EditSchemas.point("Seed center [x, y, z] in air/replaceable space."))
						.minItems(1).maxItems(MAX_POINTS)
						.description("One or more points (swept with brush) where the fluid or snow volume starts (1.." + MAX_POINTS + ")."))
				.property("fluid", Schema.string().enumValues("water", "lava", "snow").defaultValue("water")
						.description("Material to simulate: water (default, waterlogs blocks), lava, or snow (natural drifted snow layers)."))
				.property("brush", EditSchemas.brush("Optional seed brush swept along points. Defaults to {\"shape\":\"sphere\",\"radius\":2}."))
				.property("quality", Schema.integer().minimum(1).maximum(20).defaultValue(10)
						.description("Simulation budget: max iterations = quality * 1000 (1..20, default 10)."))
				.property("flow_length", Schema.integer().minimum(2).maximum(16).defaultValue(8)
						.description("Horizontal flow reach per level drop (2..16, default 8)."))
				.property("max_time_ms", Schema.integer().minimum(100).maximum(5000).defaultValue(2000)
						.description("Hard wall-clock cap for the simulation in milliseconds (100..5000, default 2000)."))
				.property("max_blocks", Schema.integer().minimum(0).maximum(FLUID_MAX_BLOCKS_CAP).defaultValue(FLUID_MAX_BLOCKS_DEFAULT)
						.description("Size cap: once the simulated fluid fills more than this many cells, the simulation is finished early "
								+ "the same way as at max_time_ms (the result reports stopped_at_max_blocks). The written result is roughly "
								+ "this size and can overshoot by up to about two thirds, varying from run to run (measured: cap 300 gave "
								+ "293 to 489 blocks over several runs, 2000 gave 1921, a real run with cap 500 wrote 617). Default " + FLUID_MAX_BLOCKS_DEFAULT + ", 0 = no cap (only "
								+ "max_time_ms and quality stop it). It limits how much water there is, not where it goes."))
				.property("remove_without_source", Schema.bool().defaultValue(true)
						.description("Prune isolated fluid not connected to a full source cell. Default true."))
				.property("fill_edges", Schema.bool().defaultValue(true)
						.description("Add flowing waterfall/curtain blocks over ledges. Default true."))
				.property("infinite_sources", Schema.bool().defaultValue(true)
						.description("Keep the initial seed region topped up as a continuous source. Default true."))
				.property("require_support", Schema.bool().defaultValue(false)
						.description("Only spread sideways when resting on solid ground (useful for snow). Default false.")))
				// Overrides the shared option: this tool defaults to false.
				.property("update_blocks", Schema.bool().defaultValue(false)
						.description("After the edit, let the server recompute block shapes and tick fluids in the edit's bounds. "
								+ "Default false here, so vanilla fluid ticks do not disturb the settled fluid levels."))
				.required("points");
		registry.tool(new Tool("fluid_ball", "Simulate fluid or snow pooling",
				"Runs Axiom's FluidBall cellular flow simulation from seed points to create naturally settled pools, lava flows, "
						+ "or drifted snow layers, bounded by max_blocks, max_time_ms and quality. Warning: the fluid keeps spreading "
						+ "over flat open ground until a bound stops it, so it floods meadows around a seed: use it where walls or a "
						+ "basin hold the fluid. A mask only clips the result (a box of water with vertical faces). For a waterfall "
						+ "from a cliff, carve a cleft and place one water source with set_blocks (update_blocks true) instead. "
						+ "Note: update_blocks defaults to false so Minecraft's vanilla fluid ticks do not disturb the settled fluid "
						+ "levels. Example: "
						+ "{\"points\":[[5,70,5]],\"fluid\":\"water\",\"brush\":{\"shape\":\"sphere\",\"radius\":2},\"quality\":8,\"max_time_ms\":1500}."
						+ COMMON,
				schema.build(), false,
				args -> {
					List<int[]> points = readPoints(args, "points");
					int fluidType = switch (str(args, "fluid", "water").toLowerCase(Locale.ROOT)) {
						case "lava" -> 1;
						case "snow" -> 2;
						default -> 0;
					};
					BrushSpec brush = args.has("brush") && !args.get("brush").isJsonNull()
							? BrushSpec.parse(args.getAsJsonObject("brush"))
							: BrushSpec.sphere(2);
					if (brush.radius() > 16 || brush.height() > 16) {
						throw new InvalidSpecException("fluid_ball brush radius and height must be <= 16.");
					}
					int quality = clampInt(EditSchemas.integer(args, "quality", 10), 1, 20);
					int flowLength = clampInt(EditSchemas.integer(args, "flow_length", 8), 2, 16);
					long maxTimeMs = clampInt(EditSchemas.integer(args, "max_time_ms", 2000), 100, 5000);
					boolean removeWithoutSource = EditSchemas.bool(args, "remove_without_source", true);
					boolean fillEdges = EditSchemas.bool(args, "fill_edges", true);
					boolean infiniteSources = EditSchemas.bool(args, "infinite_sources", true);
					boolean requireSupport = EditSchemas.bool(args, "require_support", false);
					int maxFluidBlocks = clampInt(EditSchemas.integer(args, "max_blocks", FLUID_MAX_BLOCKS_DEFAULT), 0, FLUID_MAX_BLOCKS_CAP);
					// Default update_blocks=false so settled fluid levels stay intact
					EditEngine.Options options = EditSchemas.readOptions(args, false);
					return submit(jobs, "fluid_ball", "fluid_ball " + str(args, "fluid", "water"), args,
							ctx -> TerrainAdapter.fluidBall(points, brush, fluidType, quality, flowLength, maxTimeMs,
									removeWithoutSource, fillEdges, infiniteSources, requireSupport, maxFluidBlocks, options,
									config.limits.maxBlocksPerEdit, ctx));
				}));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Helpers

	private static List<int[]> readPoints(JsonObject args, String name) {
		JsonArray array = args.getAsJsonArray(name);
		if (array == null || array.isEmpty()) {
			throw new InvalidSpecException(name + " must contain at least one [x, y, z] point.");
		}
		if (array.size() > MAX_POINTS) {
			throw new InvalidSpecException(name + " has " + array.size() + " points; at most " + MAX_POINTS + " are allowed.");
		}
		List<int[]> out = new ArrayList<>(array.size());
		for (int i = 0; i < array.size(); i++) {
			out.add(TargetSpec.point(array.get(i), name + "[" + i + "]"));
		}
		PolylineLimits.check(out, name);
		return out;
	}

	private static Direction parseDirection(String raw) {
		if (raw == null) {
			throw new InvalidSpecException("direction is required: north, south, east, west, up, or down.");
		}
		return switch (raw.trim().toLowerCase(Locale.ROOT)) {
			case "north" -> Direction.NORTH;
			case "south" -> Direction.SOUTH;
			case "east" -> Direction.EAST;
			case "west" -> Direction.WEST;
			case "up" -> Direction.UP;
			case "down" -> Direction.DOWN;
			default -> throw new InvalidSpecException("Unknown direction '" + raw + "'; expected north, south, east, west, up, or down.");
		};
	}

	private static String str(JsonObject args, String name, String fallback) {
		var el = args.get(name);
		return el == null || el.isJsonNull() ? fallback : el.getAsString();
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private static int clampInt(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static ToolResult submit(JobManager jobs, String type, String description, JsonObject args, JobTask task) throws ToolException {
		Job job;
		try {
			job = jobs.submit(type, description, LevelPin.pinned(task));
		} catch (JobLimitException e) {
			throw new ToolException(e.getMessage());
		}
		return JobReply.direct(jobs, job, args, 30);
	}
}
