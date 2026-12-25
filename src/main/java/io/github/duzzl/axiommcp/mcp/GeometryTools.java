package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.geometry.GroundColumns;
import io.github.duzzl.axiommcp.geometry.PathMath;
import io.github.duzzl.axiommcp.geometry.RotationSpec;
import io.github.duzzl.axiommcp.geometry.ShapeKind;
import io.github.duzzl.axiommcp.geometry.SurfaceMath;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.GeometryAdapter;
import io.github.duzzl.axiommcp.integration.LevelPin;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.TargetSpec;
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
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Geometry tools: place_shape, draw_path, draw_surface, draw_line, draw_text, revolve, twist, array.
 */
public final class GeometryTools {
	static final String COMMON = " Commits one entry to Axiom's undo history (description starts with \"AI: \") and returns "
			+ "changed_blocks, bounds and history_index (use undo/revert_to). Positions in chunks the client has not loaded are "
			+ "refused. Singleplayer only.";

	/** What center_even_diameters does (verified by GeometryGameTest's exact-size dry runs). */
	static final String CENTER_EVEN_TEXT = "Default true: every dimension comes out exactly as requested (size [2,18,2] gives "
			+ "2x18x2 blocks, [4,4,4] gives 4x4x4). An even size cannot be centred on one block, so its extra block lies on the "
			+ "+x/+y/+z side: size 4 at center x=30 covers x 29..32, size 2 covers 30..31 (odd sizes are symmetric: 3 covers 29..31). "
			+ "false = Axiom's other mode: every even dimension is centred on the center block and loses one block (2 -> 1, 4 -> 3).";

	private GeometryTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerPlaceShape(registry, jobs, config);
		registerDrawPath(registry, jobs, config);
		registerDrawSurface(registry, jobs, config);
		registerDrawLine(registry, jobs, config);
		registerDrawText(registry, jobs, config);
		registerRevolve(registry, jobs, config);
		registerTwist(registry, jobs, config);
		registerArray(registry, jobs, config);
	}

	private static void registerPlaceShape(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema dim = Schema.number().minimum(1).maximum(ShapeKind.MAX_DIMENSION);
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("shape", Schema.string().enumValues(ShapeKind.allIds())
						.description("Shape to rasterize. 13 solids: sphere, cuboid, octahedron, cylinder, supersphere, supercylinder, "
								+ "capsule, tube, cone, pyramid, torus, dodecahedron, icosahedron. 5 planes (1 block thick): disk, plane, "
								+ "polygon, superellipse, spiral."))
				.property("center", EditSchemas.point("World anchor [x, y, z]: geometric center, or base center when pivot_from_base is true."))
				.property("size", Schema.pointOrArray(dim, dim).alsoType("number")
						.description("Diameter/dimensions [x, y, z], {\"x\":dx,\"y\":dy,\"z\":dz}, or one number for all three, in blocks (1.." + (int) ShapeKind.MAX_DIMENSION
								+ " each). For plane shapes, y is ignored (pass 1). For torus, x/z are major diameters and ring_horizontal/ring_vertical "
								+ "set the tube cross-section."))
				.property("rotation", rotationSchema("Optional 3D rotation applied to the shape."))
				.property("hollow", Schema.bool().defaultValue(false)
						.description("Place only the outer shell (default false; ignored by spiral)."))
				.property("center_even_diameters", Schema.bool().defaultValue(true)
						.description(CENTER_EVEN_TEXT))
				.property("cutoff", Schema.number().minimum(0).maximum(1).defaultValue(0)
						.description("Vertical bottom cutoff fraction 0..1 (0 disables; 0.5 cuts off the bottom half to form a dome). "
								+ "Applies to solids other than cone/pyramid and is ignored when metaball_range > 0. The cut is made in "
								+ "the shape as placed: without pivot_from_base a 15-block sphere with cutoff 0.5 at center y=64 is a dome "
								+ "from y 64 to 71 (its flat base at center); with pivot_from_base the whole sphere first rests on center, "
								+ "so the dome floats from y 71 to 78."))
				.property("metaball_range", Schema.integer().minimum(0).maximum(32).defaultValue(0)
						.description("When > 0 (1..32 blocks), smoothly melds solid shapes into nearby existing terrain like clay (Axiom metaball). "
								+ "Default 0 (disabled). Ignored for plane shapes. The shape's bounding box padded by 2 x metaball_range on each side "
								+ "may hold at most 1000000 voxels."))
				.property("pivot_from_base", Schema.bool().defaultValue(false)
						.description("Treat center as the bottom base of the shape instead of its middle (default false; solids only)."))
				.property("extend_to_ground", Schema.bool().defaultValue(false)
						.description("Copy the lowest block of each column downward over air, water and plants until the first block that "
								+ "cannot be replaced (at most " + GroundColumns.MAX_DEPTH + " blocks per column; hollow shapes stay hollow). Default false."))
				.property("exponent", Schema.number().minimum(0.5).maximum(20).defaultValue(2)
						.description("Superquadric exponent (0.5..20, default 2) for supersphere, supercylinder, superellipse."))
				.property("ring_horizontal", Schema.number().minimum(1).maximum(256).defaultValue(2)
						.description("Horizontal tube thickness (1..256, default 2) for torus."))
				.property("ring_vertical", Schema.number().minimum(1).maximum(256).defaultValue(2)
						.description("Vertical tube thickness (1..256, default 2) for torus."))
				.property("cap_height", Schema.number().minimum(0).maximum(1).defaultValue(0.5)
						.description("Cap height ratio (0..1, default 0.5) for capsule."))
				.property("thickness", Schema.number().minimum(1).maximum(256).defaultValue(2)
						.description("Wall thickness in blocks (1..256, default 2) for tube."))
				.property("cone_rounding", Schema.number().minimum(0).maximum(1).defaultValue(0)
						.description("Tip/edge rounding (0..1, default 0) for cone."))
				.property("polygon_sides", Schema.integer().minimum(3).maximum(32).defaultValue(6)
						.description("Number of sides (3..32, default 6) for polygon."))
				.property("loops", Schema.number().minimum(0.1).maximum(20).defaultValue(3)
						.description("Number of revolutions (0.1..20, default 3) for spiral."))
				.property("palette", EditSchemas.palette("Block(s) to build the shape with."))
				.property("seed", EditSchemas.seedProperty()))
				.required("shape", "center", "size", "palette");

		registry.tool(new Tool("place_shape", "Place shape",
				"Rasterizes any of Axiom's 13 3D solids or 5 2D plane shapes with arbitrary size, rotation, hollow shell, dome cutoff, "
						+ "terrain-melding metaball, base pivot, ground extension and weighted palette. Sizes are exact (see "
						+ "center_even_diameters). Example: stone-brick dome standing on y=64 "
						+ "{\"shape\":\"sphere\",\"center\":[0,64,0],\"size\":[15,15,15],\"hollow\":true,\"cutoff\":0.5,"
						+ "\"palette\":\"stone_bricks\"} (no pivot_from_base with cutoff)." + COMMON,
				schema.build(), false,
				args -> {
					ShapeKind kind = ShapeKind.parse(args.get("shape").getAsString());
					int[] center = TargetSpec.point(args.get("center"), "center");
					float[] size = readFloatTriple(args.get("size"), "size", 1f, (float) ShapeKind.MAX_DIMENSION);
					RotationSpec rotation = RotationSpec.parse(args.has("rotation") ? args.getAsJsonObject("rotation") : null);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					var params = new GeometryAdapter.ShapeParams(
							kind, center, size[0], size[1], size[2], rotation,
							EditSchemas.bool(args, "hollow", false),
							EditSchemas.bool(args, "center_even_diameters", true),
							(float) number(args, "cutoff", 0.0),
							EditSchemas.integer(args, "metaball_range", 0),
							EditSchemas.bool(args, "pivot_from_base", false),
							EditSchemas.bool(args, "extend_to_ground", false),
							(float) number(args, "exponent", 2.0),
							(float) number(args, "ring_horizontal", 2.0),
							(float) number(args, "ring_vertical", 2.0),
							(float) number(args, "cap_height", 0.5),
							(float) number(args, "thickness", 2.0),
							(float) number(args, "cone_rounding", 0.0),
							EditSchemas.integer(args, "polygon_sides", 6),
							(float) number(args, "loops", 3.0),
							palette
					);
					kind.checkLimits(params.sizeX(), params.sizeY(), params.sizeZ(), params.ringH(), params.ringV(),
							params.thickness(), params.hollow(), params.metaballRange(), config.limits.maxBlocksPerEdit);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String note = "shape " + kind.id + " at [" + center[0] + "," + center[1] + "," + center[2] + "]";
					return submit(jobs, "place_shape", note, args,
							context -> GeometryAdapter.placeShape(params, options, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerDrawPath(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema pointSchema = Schema.object()
				.property("pos", EditSchemas.point("Control point position [x, y, z]."))
				.property("block", Schema.string().maxLength(BlockSpec.MAX_LENGTH)
						.description("Optional per-point block state override (creates smooth dithered transitions between consecutive control points)."))
				.property("radius", Schema.number().minimum(0).maximum(32)
						.description("Optional per-point radius override (0..32 blocks, rounded to whole blocks; ignored for spike/clipboard)."))
				.property("easing", Schema.string().enumValues("linear", "slight", "quad", "cubic", "quartic").defaultValue("linear")
						.description("Transition easing curve from this point to the next (default linear)."))
				.property("easing_type", Schema.string().enumValues("in", "out", "in_out").defaultValue("in_out")
						.description("Easing direction: in, out, or in_out (default in_out)."))
				.property("roll", Schema.number().minimum(-360).maximum(360).defaultValue(0)
						.description("Cross-section roll rotation in degrees at this control point (for flat profile, default 0)."))
				.required("pos")
				.alsoType("array").items(Schema.integer().minimum(-EditSchemas.WORLD).maximum(EditSchemas.WORLD)).minItems(3).maxItems(3);

		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("points", Schema.array(pointSchema).minItems(1).maxItems(256)
						.description("Ordered control points along the path (1..256). Each is {\"pos\":[x,y,z], ...overrides} or "
								+ "just [x, y, z]."))
				.property("curve", Schema.string().enumValues("bresenham", "dda", "catenary", "catmull_rom", "bezier").defaultValue("catmull_rom")
						.description("Curve interpolation: catmull_rom (default, smooth spline through all points; falls back to dda for < 3 points), "
								+ "bezier (smooth curve pulled by intermediate points), catenary (hanging rope/chain or inverted arch), "
								+ "dda (6-connected straight segments), bresenham (26-connected thin straight segments)."))
				.property("profile", Schema.string().enumValues("round", "flat", "spike", "clipboard").defaultValue("round")
						.description("Cross-section profile: round (default, circular/spherical tube), flat (ribbon with width=radius, downward depth, and roll), "
								+ "spike (tapers smoothly from radius to end_radius for branches/roots/horns), clipboard (sweeps Axiom's current clipboard)."))
				.property("palette", EditSchemas.palette("Block(s) for the path. Required unless profile is \"clipboard\" or every point sets block."))
				.property("radius", Schema.number().minimum(0).maximum(32).defaultValue(0)
						.description("Cross-section radius in blocks (0..32, rounded to whole blocks, default 0 = 1-block thin line). For spike, this is the start radius."))
				.property("end_radius", Schema.number().minimum(0).maximum(32).defaultValue(0)
						.description("End radius in blocks (0..32, rounded to whole blocks, default 0) for profile \"spike\"."))
				.property("depth", Schema.integer().minimum(0).maximum(32).defaultValue(0)
						.description("Downward thickness in blocks (0..32, default 0 = 1 block thick) for profile \"flat\"."))
				.property("looped", Schema.bool().defaultValue(false)
						.description("Close the path back to the first control point (requires >= 3 points, default false)."))
				.property("slack", Schema.number().minimum(0).maximum(200).defaultValue(20)
						.description("Extra length percentage (0..200, rounded to a whole percent, default 20) for curve \"catenary\"."))
				.property("inverted", Schema.bool().defaultValue(false)
						.description("Invert a catenary into an upward arch instead of a hanging rope (default false)."))
				.property("stairs_and_slabs", Schema.bool().defaultValue(false)
						.description("2x supersample and downsample with Axiom's HDVoxelMap into matching full blocks, stairs, and slabs for smooth slopes "
								+ "(requires palette block(s) with stair+slab variants, e.g. stone_bricks, oak_planks; default false)."))
				.property("extend_to_ground", Schema.bool().defaultValue(false)
						.description("Copy the lowest path block of each column downward over air, water and plants until the first block that "
								+ "cannot be replaced (at most " + GroundColumns.MAX_DEPTH + " blocks per column; great for road embankments/bridges). "
								+ "Default false."))
				.property("seed", EditSchemas.seedProperty()))
				.required("points");

		registry.tool(new Tool("draw_path", "Draw path",
				"Sweeps a cross-section (round, flat ribbon, tapered spike, or Axiom clipboard) along a 3D spline or curve "
						+ "(catmull_rom, bezier, catenary, dda, bresenham) through control points. Ideal for roads, riverbeds, bridges, "
						+ "hanging cables, stone arches, tree branches and roots. Example: arched stone bridge "
						+ "{\"points\":[{\"pos\":[0,64,0]},{\"pos\":[20,64,0]}],\"curve\":\"catenary\",\"inverted\":true,\"slack\":15,"
						+ "\"profile\":\"flat\",\"radius\":2,\"stairs_and_slabs\":true,\"palette\":\"stone_bricks\"}." + COMMON,
				schema.build(), false,
				args -> {
					PathMath.Curve curve = PathMath.Curve.parse(string(args, "curve", "catmull_rom"));
					PathMath.Profile profile = PathMath.Profile.parse(string(args, "profile", "round"));
					// palette and the point blocks are checked together, so every unknown block is reported at once.
					io.github.duzzl.axiommcp.world.BlockProblems problems = new io.github.duzzl.axiommcp.world.BlockProblems();
					Palette<BlockState> palette = args.has("palette")
							? problems.part(() -> Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args)))
							: null;
					JsonArray rawPoints = args.getAsJsonArray("points");
					java.util.Set<String> pointBlocks = new java.util.LinkedHashSet<>();
					for (JsonElement raw : rawPoints) {
						if (raw.isJsonObject() && raw.getAsJsonObject().has("block")) {
							pointBlocks.add(raw.getAsJsonObject().get("block").getAsString());
						}
					}
					java.util.Map<String, BlockState> pointStates = problems.part(() -> Blocks.resolveAll(pointBlocks));
					problems.throwIfAny();
					List<GeometryAdapter.PathPointSpec> points = new ArrayList<>(rawPoints.size());
					boolean allHaveBlock = true;
					for (int i = 0; i < rawPoints.size(); i++) {
						JsonElement raw = rawPoints.get(i);
						if (raw.isJsonArray()) {
							int[] pos = TargetSpec.point(raw, "points[" + i + "]");
							allHaveBlock = false;
							points.add(new GeometryAdapter.PathPointSpec(pos, null, null, PathMath.Easing.parse("linear"),
									PathMath.EasingType.parse("in_out"), 0f));
							continue;
						}
						JsonObject item = raw.getAsJsonObject();
						int[] pos = TargetSpec.point(item.get("pos"), "points[" + i + "].pos");
						BlockState blockOverride = item.has("block") ? pointStates.get(item.get("block").getAsString()) : null;
						if (blockOverride == null) {
							allHaveBlock = false;
						}
						Float radiusOverride = item.has("radius") ? (float) item.get("radius").getAsDouble() : null;
						PathMath.Easing easing = PathMath.Easing.parse(string(item, "easing", "linear"));
						PathMath.EasingType easingType = PathMath.EasingType.parse(string(item, "easing_type", "in_out"));
						float roll = (float) number(item, "roll", 0.0);
						points.add(new GeometryAdapter.PathPointSpec(pos, blockOverride, radiusOverride, easing, easingType, roll));
					}
					if (profile != PathMath.Profile.CLIPBOARD && palette == null && !allHaveBlock) {
						throw new InvalidSpecException("palette is required unless profile is \"clipboard\" or every control point sets block.");
					}
					var params = new GeometryAdapter.PathParams(
							points, curve, profile, palette,
							(float) number(args, "radius", 0.0),
							(float) number(args, "end_radius", 0.0),
							EditSchemas.integer(args, "depth", 0),
							EditSchemas.bool(args, "looped", false),
							number(args, "slack", 20.0),
							EditSchemas.bool(args, "inverted", false),
							EditSchemas.bool(args, "stairs_and_slabs", false),
							EditSchemas.bool(args, "extend_to_ground", false),
							EditSchemas.seed(args)
					);
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String note = "path " + curve.id + " (" + points.size() + " pts)";
					return submit(jobs, "draw_path", note, args,
							context -> GeometryAdapter.drawPath(params, options, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerDrawSurface(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema point = EditSchemas.point("Control point [x, y, z].");
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("mode", Schema.string().enumValues("flat", "catmull_rom", "bezier", "hull", "smart_surface", "triangle_strip", "triangle_fan")
						.description("Surface rasterization mode. Grid modes (require \"grid\"): flat (faceted quads), catmull_rom (smooth interpolating "
								+ "patch), bezier (smooth approximating patch). Point-cloud modes (require \"points\"): hull (3D/2D convex hull), "
								+ "smart_surface (smooth mesh over arbitrary 3D points), triangle_strip, triangle_fan."))
				.property("grid", Schema.array(Schema.array(point).minItems(2).maxItems(SurfaceMath.MAX_GRID_SIDE))
						.minItems(2).maxItems(SurfaceMath.MAX_GRID_SIDE)
						.description("Rectangular 2D array of control points [[p00,p01,...],[p10,p11,...]] (at least 2x2) for flat, catmull_rom, bezier."))
				.property("points", Schema.array(point).minItems(3).maxItems(SurfaceMath.MAX_POINTS)
						.description("List of >= 3 control points [x, y, z] for hull, smart_surface, triangle_strip, or triangle_fan."))
				.property("thickness", Schema.integer().minimum(1).maximum(SurfaceMath.MAX_THICKNESS).defaultValue(1)
						.description("Surface thickness in blocks (1.." + SurfaceMath.MAX_THICKNESS + ", default 1). Only the grid modes support a thickness above 1."))
				.property("extend_to_ground", Schema.bool().defaultValue(false)
						.description("Copy the lowest surface block of each column downward over air, water and plants until the first block "
								+ "that cannot be replaced (at most " + GroundColumns.MAX_DEPTH + " blocks per column). Default false."))
				.property("palette", EditSchemas.palette("Block(s) to build the surface with."))
				.property("seed", EditSchemas.seedProperty()))
				.required("mode", "palette");

		registry.tool(new Tool("draw_surface", "Draw surface",
				"Rasterizes curved or faceted 3D surfaces using Axiom's modelling algorithms: flat/Catmull-Rom/Bezier control-point grids "
						+ "(roofs, sails, terrain patches), 3D/2D convex hulls, smart_surface point-cloud meshes, and triangle strips/fans. "
						+ "Example: curved sail {\"mode\":\"bezier\",\"grid\":[[[0,64,0],[8,68,0]],[[0,64,10],[8,66,10]]],\"thickness\":1,"
						+ "\"palette\":\"white_wool\"}." + COMMON,
				schema.build(), false,
				args -> {
					SurfaceMath.Mode mode = SurfaceMath.Mode.parse(args.get("mode").getAsString());
					List<List<int[]>> grid = null;
					List<int[]> points = null;
					if (mode.requiresGrid) {
						if (!args.has("grid") || !args.get("grid").isJsonArray()) {
							throw new InvalidSpecException("grid is required for mode '" + mode.id + "'");
						}
						JsonArray rawGrid = args.getAsJsonArray("grid");
						grid = new ArrayList<>(rawGrid.size());
						for (int r = 0; r < rawGrid.size(); r++) {
							JsonElement rowEl = rawGrid.get(r);
							if (!rowEl.isJsonArray()) {
								throw new InvalidSpecException("grid[" + r + "] must be an array of points");
							}
							JsonArray rawRow = rowEl.getAsJsonArray();
							List<int[]> row = new ArrayList<>(rawRow.size());
							for (int c = 0; c < rawRow.size(); c++) {
								row.add(TargetSpec.point(rawRow.get(c), "grid[" + r + "][" + c + "]"));
							}
							grid.add(row);
						}
					} else {
						if (!args.has("points") || !args.get("points").isJsonArray()) {
							throw new InvalidSpecException("points is required for mode '" + mode.id + "'");
						}
						points = readPointList(args.getAsJsonArray("points"), "points");
					}
					int thickness = EditSchemas.integer(args, "thickness", 1);
					boolean extendToGround = EditSchemas.bool(args, "extend_to_ground", false);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.SurfaceParams(mode, grid, points, thickness, extendToGround, palette, options, customDesc);
					String note = "surface " + mode.id;
					return submit(jobs, "draw_surface", note, args,
							context -> GeometryAdapter.drawSurface(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerDrawLine(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("points", Schema.array(EditSchemas.point("Vertex [x, y, z].")).minItems(2).maxItems(1024)
						.description("Ordered 3D points [x, y, z]. Polyline modes need >= 2; triangles need a multiple of 3; strip/fan need >= 3."))
				.property("mode", Schema.string().enumValues("bresenham", "dda", "triangles", "triangle_strip", "triangle_fan")
						.defaultValue("bresenham")
						.description("Rasterization mode: bresenham (thin 3D line), dda (6-connected line), triangles (independent triples), "
								+ "triangle_strip, or triangle_fan. Default bresenham."))
				.property("closed", Schema.bool().defaultValue(false)
						.description("For bresenham/dda polylines with >= 3 points, connect the last point back to the first (default false)."))
				.property("brush_shape", Schema.string().enumValues("sphere", "cube", "cylinder", "octahedron", "disk").defaultValue("sphere")
						.description("Brush cross-section stamped when radius > 0 (default sphere)."))
				.property("radius", Schema.integer().minimum(0).maximum(32).defaultValue(0)
						.description("Brush radius in blocks (0..32, default 0 for 1-block thin geometry)."))
				.property("height", Schema.integer().minimum(0).maximum(32)
						.description("Brush height for brush_shape \"cylinder\" (0..32; defaults to radius)."))
				.property("palette", EditSchemas.palette("Block(s) to draw with."))
				.property("seed", EditSchemas.seedProperty()))
				.required("points", "palette");

		registry.tool(new Tool("draw_line", "Draw line",
				"Rasterizes 3D polylines (Bresenham or 6-connected DDA) or triangles (independent triples, strip, or fan) between points, "
						+ "optionally thickened with a 3D brush shape (sphere, cube, cylinder, octahedron, disk). Example: diagonal support beam "
						+ "{\"points\":[[0,64,0],[12,72,0]],\"mode\":\"dda\",\"radius\":1,\"brush_shape\":\"sphere\",\"palette\":\"oak_log\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					List<int[]> points = readPointList(args.getAsJsonArray("points"), "points");
					GeometryAdapter.LineMode mode = GeometryAdapter.LineMode.parse(string(args, "mode", "bresenham"));
					boolean closed = EditSchemas.bool(args, "closed", false);
					GeometryAdapter.LineBrushShape brushShape = GeometryAdapter.LineBrushShape.parse(string(args, "brush_shape", "sphere"));
					int radius = EditSchemas.integer(args, "radius", 0);
					int height = args.has("height") && !args.get("height").isJsonNull()
							? EditSchemas.integer(args, "height", radius)
							: radius;
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.LineParams(points, mode, closed, brushShape, radius, height, palette, options, customDesc);
					String note = "line " + mode.id + " (" + points.size() + " pts)";
					return submit(jobs, "draw_line", note, args,
							context -> GeometryAdapter.drawLine(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerDrawText(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("origin", EditSchemas.point("Baseline start position [x, y, z] where the text begins."))
				.property("text", Schema.string().minLength(1).maxLength(256)
						.description("Single-line text to rasterize as upright blocks (1..256 characters)."))
				.property("direction", Schema.string().enumValues("east", "south", "west", "north").defaultValue("east")
						.description("Direction text advances from origin: east (+X, XY plane), south (+Z, YZ plane), west (-X, XY plane), "
								+ "or north (-Z, YZ plane). Upright along +Y. Default east."))
				.property("size", Schema.number().minimum(4).maximum(256).defaultValue(16)
						.description("Letter height in blocks (8..256 for simple mode; 4..128 for fancy mode; default 16)."))
				.property("fancy", Schema.bool().defaultValue(false)
						.description("Render at 2x resolution with matching stairs and slabs via Axiom's HDVoxelMap for smoother curves "
								+ "(requires palette block(s) with stair+slab variants, e.g. stone_bricks, quartz_block; default false)."))
				.property("font", Schema.string().maxLength(256)
						.description("Optional relative .ttf filename inside <game dir>/axiommcp/fonts (no '..' or symlinks). Omit for Axiom's built-in Inter Medium font."))
				.property("palette", EditSchemas.palette("Block(s) to build the text with."))
				.property("seed", EditSchemas.seedProperty()))
				.required("origin", "text", "palette");

		registry.tool(new Tool("draw_text", "Draw text",
				"Rasterizes single-line TrueType text as upright blocks using Axiom's built-in font or a .ttf file placed in "
						+ "<game dir>/axiommcp/fonts, optionally smoothed with stairs and slabs (fancy: true). Example: stone sign "
						+ "{\"origin\":[0,70,0],\"text\":\"AXIOM\",\"direction\":\"east\",\"size\":12,\"fancy\":true,\"palette\":\"stone_bricks\"}."
						+ COMMON,
				schema.build(), false,
				args -> {
					int[] origin = TargetSpec.point(args.get("origin"), "origin");
					String text = args.get("text").getAsString();
					GeometryAdapter.TextDirection direction = GeometryAdapter.TextDirection.parse(string(args, "direction", "east"));
					float size = (float) number(args, "size", 16.0);
					boolean fancy = EditSchemas.bool(args, "fancy", false);
					String font = string(args, "font", null);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.TextParams(origin, text, direction, size, fancy, font, palette, options, customDesc);
					String label = text.length() > 20 ? text.substring(0, 20) + "..." : text;
					return submit(jobs, "draw_text", "text \"" + label + "\"", args,
							context -> GeometryAdapter.drawText(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerRevolve(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, "Source profile blocks to lathe/revolve (air is skipped)."))
				.property("pivot", EditSchemas.point("Point [x, y, z] that the revolution axis passes through."))
				.property("axis", Schema.string().enumValues("x", "y", "z").defaultValue("y")
						.description("Axis of revolution: x, y (vertical, default), or z."))
				.property("angle", Schema.number().minimum(-3600).maximum(3600).defaultValue(360)
						.description("Sweep angle in degrees (-3600..3600, default 360 for a full lathe)."))
				.property("translation", EditSchemas.point("Optional helical shift [dx, dy, dz] per full revolution (default [0,0,0]).")))
				.required("target", "pivot");

		registry.tool(new Tool("revolve", "Revolve",
				"Lathes all non-air blocks in a target region around an axis passing through a pivot point by an arbitrary angle, "
						+ "with optional helical translation (spirals, staircases). Ideal for vases, fountains, domes, towers and arches. "
						+ "One call may produce at most about 1000000 blocks (source blocks x swept arc length). "
						+ "Example: lathe a wall profile into a fountain {\"target\":{\"box\":{\"min\":[4,64,0],\"max\":[8,70,0]}},"
						+ "\"pivot\":[0,64,0],\"axis\":\"y\",\"angle\":360}." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					int[] pivot = TargetSpec.point(args.get("pivot"), "pivot");
					String axisStr = string(args, "axis", "y").trim().toLowerCase(java.util.Locale.ROOT);
					int axis = switch (axisStr) {
						case "x" -> 0;
						case "y" -> 1;
						case "z" -> 2;
						default -> throw new InvalidSpecException("axis must be x, y, or z");
					};
					double angle = number(args, "angle", 360.0);
					int[] translation = args.has("translation") && !args.get("translation").isJsonNull()
							? TargetSpec.point(args.get("translation"), "translation")
							: null;
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.RevolveParams(target, pivot, axis, angle, translation, options, customDesc);
					return submit(jobs, "revolve", "revolve " + (int) Math.round(angle) + "deg around " + axisStr, args,
							context -> GeometryAdapter.revolve(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerTwist(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, "Region whose blocks will be twisted in place."))
				.property("angle", Schema.number().minimum(-3600).maximum(3600)
						.description("Total twist angle in degrees across the region from one end of the axis to the other (-3600..3600)."))
				.property("axis", Schema.stringOrArray(Schema.number().minimum(-1000).maximum(1000))
						.minItems(3).maxItems(3).pattern("^[xyzXYZ]$")
						.description("Twist axis: \"x\", \"y\" (default), \"z\", or a custom 3D vector [ax, ay, az].")))
				.required("target", "angle");

		registry.tool(new Tool("twist", "Twist",
				"Twists the blocks inside a target region in place along an axis by an angle from one end to the other (twisting "
						+ "towers, spiral columns, organic horns). Leaves the user's Axiom selection untouched. Example: 90-degree twisted "
						+ "pillar {\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[6,84,6]}},\"angle\":90,\"axis\":\"y\"}." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					float angle = (float) args.get("angle").getAsDouble();
					float ax = 0f, ay = 1f, az = 0f;
					if (args.has("axis") && !args.get("axis").isJsonNull()) {
						JsonElement axisEl = args.get("axis");
						if (axisEl.isJsonPrimitive() && axisEl.getAsJsonPrimitive().isString()) {
							switch (axisEl.getAsString().trim().toLowerCase(java.util.Locale.ROOT)) {
								case "x" -> { ax = 1f; ay = 0f; az = 0f; }
								case "y" -> { ax = 0f; ay = 1f; az = 0f; }
								case "z" -> { ax = 0f; ay = 0f; az = 1f; }
								default -> throw new InvalidSpecException("axis string must be x, y, or z");
							}
						} else if (axisEl.isJsonArray()) {
							float[] vec = readFloatTriple(axisEl, "axis", -1000f, 1000f);
							ax = vec[0];
							ay = vec[1];
							az = vec[2];
						} else {
							throw new InvalidSpecException("axis must be \"x\", \"y\", \"z\", or [ax, ay, az]");
						}
					}
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.TwistParams(target, angle, ax, ay, az, options, customDesc);
					return submit(jobs, "twist", "twist " + Math.round(angle) + "deg", args,
							context -> GeometryAdapter.twist(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerArray(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema euler = Schema.object()
				.property("yaw", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation step around Y in degrees per copy (default 0)."))
				.property("pitch", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation step around X in degrees per copy (default 0)."))
				.property("roll", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation step around Z in degrees per copy (default 0)."))
				.description("Per-copy Euler rotation step in degrees for mode \"rotate\". Omit to space the original and its copies evenly around a full 360-degree circle on Y (step 360 / (count + 1)).");

		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, "Source region to duplicate."))
				.property("mode", Schema.string().enumValues("translate", "rotate")
						.description("Array mode: \"translate\" (linear copies shifted by step) or \"rotate\" (radial/arbitrary-angle copies via Axiom's RotSprite)."))
				.property("count", Schema.integer().minimum(1).maximum(256)
						.description("Number of additional copies to place (1..256; does not overwrite the original unless steps overlap it)."))
				.property("step", EditSchemas.point("Translation offset [dx, dy, dz] per copy (required for mode \"translate\")."))
				.property("relative", Schema.bool().defaultValue(false)
						.description("For mode \"translate\", multiply step by the source bounding box size (e.g. [1,0,0] tiles copies edge-to-edge). Default false."))
				.property("include_air", Schema.bool().defaultValue(false)
						.description("For mode \"translate\", also copy air blocks from the source region (default false). Mode \"rotate\" always skips air."))
				.property("pivot", EditSchemas.point("Center of rotation [x, y, z] (required for mode \"rotate\")."))
				.property("rotation", euler)
				.property("translation", EditSchemas.point("Optional total helical shift [dx, dy, dz] spread across all rotated copies (default [0,0,0]).")))
				.required("target", "mode", "count");

		registry.tool(new Tool("array", "Array",
				"Repeats a source region N times either along a linear translation step (fences, colonnades, modular facades) or rotated "
						+ "around a pivot point at arbitrary angles with Axiom's modify tool (radial ribs, spokes, spiral staircases; at most 200000 "
						+ "source positions and 400000 non-air source blocks x count). "
						+ "Example: 5-copy colonnade {\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[2,72,2]}},\"mode\":\"translate\","
						+ "\"count\":5,\"step\":[6,0,0]}." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					GeometryAdapter.ArrayMode mode = GeometryAdapter.ArrayMode.parse(args.get("mode").getAsString());
					int count = EditSchemas.integer(args, "count", 1);
					int[] step = args.has("step") && !args.get("step").isJsonNull()
							? TargetSpec.point(args.get("step"), "step")
							: null;
					boolean relative = EditSchemas.bool(args, "relative", false);
					boolean includeAir = EditSchemas.bool(args, "include_air", false);
					int[] pivot = args.has("pivot") && !args.get("pivot").isJsonNull()
							? TargetSpec.point(args.get("pivot"), "pivot")
							: null;
					boolean hasCustomRot = args.has("rotation") && !args.get("rotation").isJsonNull();
					float yaw = 0f, pitch = 0f, roll = 0f;
					if (hasCustomRot) {
						JsonObject rot = args.getAsJsonObject("rotation");
						yaw = (float) number(rot, "yaw", 0.0);
						pitch = (float) number(rot, "pitch", 0.0);
						roll = (float) number(rot, "roll", 0.0);
					}
					int[] translation = args.has("translation") && !args.get("translation").isJsonNull()
							? TargetSpec.point(args.get("translation"), "translation")
							: null;
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					String customDesc = string(args, "description", null);
					var params = new GeometryAdapter.ArrayParams(target, mode, count, step, relative, includeAir,
							pivot, hasCustomRot, yaw, pitch, roll, translation, options, customDesc);
					return submit(jobs, "array", "array " + mode.id + " x" + count, args,
							context -> GeometryAdapter.array(params, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static List<int[]> readPointList(JsonArray raw, String name) {
		List<int[]> out = new ArrayList<>(raw.size());
		for (int i = 0; i < raw.size(); i++) {
			out.add(TargetSpec.point(raw.get(i), name + "[" + i + "]"));
		}
		return out;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared schema / argument helpers

	static Schema rotationSchema(String description) {
		return Schema.object()
				.property("yaw", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation around Y in degrees (applied last: roll -> pitch -> yaw). Default 0."))
				.property("pitch", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation around X in degrees. Default 0."))
				.property("roll", Schema.number().minimum(-3600).maximum(3600).defaultValue(0)
						.description("Rotation around Z in degrees (applied first). Default 0."))
				.property("x", Schema.number().minimum(-1000).maximum(1000).description("Quaternion X (provide x, y, z, w instead of yaw/pitch/roll)."))
				.property("y", Schema.number().minimum(-1000).maximum(1000).description("Quaternion Y."))
				.property("z", Schema.number().minimum(-1000).maximum(1000).description("Quaternion Z."))
				.property("w", Schema.number().minimum(-1000).maximum(1000).description("Quaternion W."))
				.description(description + " Either Euler angles {\"yaw\":deg,\"pitch\":deg,\"roll\":deg} or a quaternion {\"x\":..,\"y\":..,\"z\":..,\"w\":..}.");
	}

	static float[] readFloatTriple(JsonElement value, String name, float min, float max) {
		float[] out = new float[3];
		if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
			float uniform = checkFloat(value, name, min, max);
			return new float[]{uniform, uniform, uniform};
		}
		if (value != null && value.isJsonArray() && value.getAsJsonArray().size() == 3) {
			JsonArray arr = value.getAsJsonArray();
			for (int i = 0; i < 3; i++) {
				out[i] = checkFloat(arr.get(i), name + "[" + i + "]", min, max);
			}
			return out;
		}
		if (value != null && value.isJsonObject()) {
			JsonObject obj = value.getAsJsonObject();
			out[0] = checkFloat(obj.get("x"), name + ".x", min, max);
			out[1] = checkFloat(obj.get("y"), name + ".y", min, max);
			out[2] = checkFloat(obj.get("z"), name + ".z", min, max);
			return out;
		}
		throw new InvalidSpecException(name + " must be [x, y, z] or {\"x\":..,\"y\":..,\"z\":..}");
	}

	private static float checkFloat(JsonElement el, String name, float min, float max) {
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
			throw new InvalidSpecException(name + " must be a number");
		}
		double d = el.getAsDouble();
		if (!Double.isFinite(d) || d < min || d > max) {
			throw new InvalidSpecException(name + " must be between " + min + " and " + max);
		}
		return (float) d;
	}

	static double number(JsonObject args, String name, double fallback) {
		JsonElement value = args.get(name);
		return value == null || value.isJsonNull() ? fallback : value.getAsDouble();
	}

	static String string(JsonObject args, String name, String fallback) {
		JsonElement value = args.get(name);
		return value == null || value.isJsonNull() ? fallback : value.getAsString();
	}

	static ToolResult submit(JobManager jobs, String type, String description, JsonObject args, JobTask task) throws ToolException {
		Job job;
		try {
			job = jobs.submit(type, description, LevelPin.pinned(task));
		} catch (JobLimitException e) {
			throw new ToolException(e.getMessage());
		}
		return JobReply.direct(jobs, job, args, 30);
	}
}
