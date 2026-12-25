package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.integration.AxiomMasks;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.world.BrushSpec;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.JobReply;
import io.github.duzzl.mcpcore.tools.Schema;

import java.util.Set;

/**
 * JSON schemas and argument readers shared by every tool that takes a target, a palette or the edit options. Later
 * tool groups reuse them so all tools speak the same language.
 */
public final class EditSchemas {
	/** World coordinate bound used in schemas (stripped from tools/list, still validated). */
	public static final double WORLD = 30_000_000;

	private EditSchemas() {
	}

	/** [x, y, z] block position. */
	public static Schema point(String description) {
		return Schema.pointOrArray(Schema.integer().minimum(-WORLD).maximum(WORLD), Schema.integer().minimum(-WORLD).maximum(WORLD))
				.description(description);
	}

	/** {min:[x,y,z], max:[x,y,z]}, inclusive. */
	public static Schema box(String description) {
		return Schema.object()
				.property("min", point("One corner [x, y, z] (inclusive)."))
				.property("max", point("Opposite corner [x, y, z] (inclusive). Corners may be given in any order."))
				.required("min", "max")
				.description(description);
	}

	/** 3D brush shape specification: {shape, radius, height?, cone_rounding?, cone_direction?}. */
	public static Schema brush(String description) {
		return Schema.object()
				.property("shape", Schema.string().enumValues(BrushSpec.ShapeKind.ids()).defaultValue("sphere")
						.description("Brush shape: sphere (default), cube, octahedron, cylinder, ellipsoid, cuboid, capsule, or bicone."))
				.property("radius", Schema.integer().minimum(0).maximum(BrushSpec.MAX_RADIUS)
						.description("Horizontal/isotropic radius in blocks (0.." + BrushSpec.MAX_RADIUS + "; 0 = single block)."))
				.property("height", Schema.integer().minimum(0).maximum(BrushSpec.MAX_HEIGHT)
						.description("Vertical half-height in blocks (0.." + BrushSpec.MAX_HEIGHT + ") for cylinder, ellipsoid, cuboid, capsule, and bicone. Defaults to radius."))
				.property("cone_rounding", Schema.number().minimum(0).maximum(1).defaultValue(0)
						.description("Tip rounding for bicone brushes (0 = sharp cone, 1 = rounded). Default 0."))
				.property("cone_direction", Schema.string().enumValues("both", "up", "down").defaultValue("both")
						.description("Orientation for bicone brushes: both (default), up, or down."))
				.required("radius")
				.description(description);
	}

	/** Brush stroke swept along a polyline of points: {points:[[x,y,z],...], brush:{...}}. */
	public static Schema stroke(String description) {
		return Schema.object()
				.property("points", Schema.array(point("Polyline control point [x, y, z].")).minItems(1).maxItems(TargetSpec.MAX_STROKE_POINTS)
						.description("Ordered control points [x, y, z] along which the brush is swept (1.." + TargetSpec.MAX_STROKE_POINTS
								+ "; a single point is a single dab)."))
				.property("brush", brush("3D brush shape swept along the polyline."))
				.required("points", "brush")
				.description(description);
	}

	/** The target object; {@code kinds} lists the accepted keys. */
	public static Schema target(Set<TargetSpec.Kind> kinds, String extra) {
		Schema schema = Schema.object();
		StringBuilder text = new StringBuilder("Region to work on: exactly one of ");
		if (kinds.contains(TargetSpec.Kind.BOX)) {
			schema.property("box", box("Axis-aligned box, both corners inclusive."));
			text.append("{\"box\":{\"min\":[x,y,z],\"max\":[x,y,z]}}, ");
		}
		if (kinds.contains(TargetSpec.Kind.SELECTION)) {
			schema.property("selection", Schema.bool().description("true = the user's current Axiom selection (read, never changed)."));
			text.append("{\"selection\":true}, ");
		}
		if (kinds.contains(TargetSpec.Kind.SPHERE)) {
			schema.property("sphere", Schema.object()
					.property("center", point("Center block [x, y, z]."))
					.property("radius", Schema.number().minimum(0).maximum(TargetSpec.MAX_RADIUS)
							.description("Radius in blocks; blocks whose center is within it are included. May be fractional (e.g. 4.5)."))
					.required("center", "radius"));
			text.append("{\"sphere\":{\"center\":[x,y,z],\"radius\":r}}, ");
		}
		if (kinds.contains(TargetSpec.Kind.CYLINDER)) {
			schema.property("cylinder", Schema.object()
					.property("center", point("Center block of the bottom layer [x, y, z]."))
					.property("radius", Schema.number().minimum(0).maximum(TargetSpec.MAX_RADIUS).description("Horizontal radius in blocks."))
					.property("height", Schema.integer().minimum(1).maximum(TargetSpec.MAX_RADIUS)
							.description("Height in blocks, counted upwards from center (the bottom layer included)."))
					.required("center", "radius", "height"));
			text.append("{\"cylinder\":{\"center\":[x,y,z],\"radius\":r,\"height\":h}}, ");
		}
		if (kinds.contains(TargetSpec.Kind.STROKE)) {
			schema.property("stroke", stroke("A 3D brush swept along a polyline (one point = single dab)."));
			text.append("{\"stroke\":{\"points\":[[x,y,z],...],\"brush\":{\"shape\":\"sphere\",\"radius\":r,\"height\":h}}}, ");
		}
		text.setLength(text.length() - 2);
		text.append('.');
		if (extra != null) {
			text.append(' ').append(extra);
		}
		return schema.description(text.toString());
	}

	public static TargetSpec readTarget(JsonObject args, String name, Set<TargetSpec.Kind> kinds) {
		return TargetSpec.parse(args.getAsJsonObject(name), kinds);
	}

	/** A block or weighted list of blocks. */
	public static Schema palette(String description) {
		Schema entry = Schema.object()
				.property("block", Schema.string().maxLength(256).description("Block state, e.g. \"stone\" or \"oak_log[axis=x]\"."))
				.property("weight", Schema.number().minimum(0).maximum(1_000_000).description("Relative weight, default 1."))
				.required("block")
				.alsoType("string").maxLength(256);
		Schema schema = Schema.stringOrArray(entry).maxLength(256).minItems(1).maxItems(64);
		return schema.description(description + " Either one block state string (\"stone\", \"minecraft:oak_stairs[facing=east,half=top]\"; "
				+ "missing properties keep their defaults), a list of block strings with equal weights [\"stone\",\"andesite\"], or a "
				+ "weighted list [{\"block\":\"stone\",\"weight\":3},{\"block\":\"andesite\",\"weight\":1}] (strings and objects may be "
				+ "mixed), picked per block with deterministic noise (see seed).");
	}

	/** The shared edit options as properties of {@code schema}. */
	public static Schema editOptions(Schema schema) {
		return schema
				.property("mask", Schema.string().maxLength(AxiomMasks.MAX_LENGTH).description("Only change positions where this mask is true. "
						+ AxiomMasks.SYNTAX))
				.property("keep_existing", Schema.bool().defaultValue(false)
						.description("Only write where the world currently has air (never overwrite blocks). Default false."))
				.property("replace_only", Schema.bool().defaultValue(false)
						.description("Only write where the world currently has a non-air block. Default false."))
				.property("dry_run", Schema.bool().defaultValue(false)
						.description("Compute and report how many blocks would change and their bounds, without changing the world."))
				.property("update_blocks", Schema.bool().defaultValue(true)
						.description("After the edit, let the server recompute block shapes from their neighbours and tick fluids in the "
								+ "edit's bounds (fences/walls/panes/stairs connect, water/lava start to flow). Default true. These follow-up "
								+ "changes are not in the history, but undoing the edit still restores every block it wrote. Skipped "
								+ "for bounds over 1,048,576 blocks."))
				.property("description", descriptionProperty())
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30)
						.description(WAIT_TEXT + " Default 30, at most " + JobReply.MAX_WAIT_SECONDS + "."));
	}

	/** Name of the terrain tools' option for the blocks of filled positions. */
	public static final String FILL_PALETTE = "fill_palette";

	/** The terrain tools' fill_palette option (see {@link EditEngine.Options#fillPalette()}). */
	public static Schema fillPaletteProperty() {
		return palette("Optional block(s) for every position this edit fills (air or plants that become solid). Default: the tool "
				+ "copies the material of nearby blocks, which next to a build can be fence, log or plank. Near buildings pass your "
				+ "ground blocks, e.g. \"dirt\" or [{\"block\":\"dirt\",\"weight\":3},{\"block\":\"coarse_dirt\",\"weight\":1}] (grass "
				+ "can be painted on top afterwards).");
	}

	/** Adds the fill_palette option from {@code args} (when given) to {@code options}. */
	public static EditEngine.Options withFillPalette(EditEngine.Options options, JsonObject args) {
		JsonElement value = args.get(FILL_PALETTE);
		if (value == null || value.isJsonNull()) {
			return options;
		}
		return options.withFillPalette(io.github.duzzl.axiommcp.integration.Blocks.resolvePalette(value, seed(args)));
	}

	/** Shared text of the wait_seconds option of every tool that runs as a job. */
	public static final String WAIT_TEXT = "Seconds to wait for the work to finish. A finished call answers with its result "
			+ "(plus state \"succeeded\" and a job_id for reference: nothing to poll). Only when the time runs out does the answer "
			+ "have state \"running\": then wait with job_status(job_id, wait_seconds).";

	/** Longest history description a model may give. */
	public static final int MAX_LABEL_LENGTH = 100;

	/** The optional history description shared by every tool that writes. */
	public static Schema descriptionProperty() {
		return Schema.string().maxLength(MAX_LABEL_LENGTH)
				.description("Your own label for the history entry (list_history and Axiom's history show \"AI: <description>\"), "
						+ "e.g. \"east tower roof\". Default: a generated summary of the edit.");
	}

	/** The trimmed {@code description} argument, or null when absent or blank. */
	public static String label(JsonObject args) {
		JsonElement value = args.get("description");
		if (value == null || value.isJsonNull()) {
			return null;
		}
		String text = value.getAsString().trim();
		return text.isEmpty() ? null : text;
	}

	public static EditEngine.Options readOptions(JsonObject args, boolean defaultUpdate) {
		String mask = args.has("mask") ? args.get("mask").getAsString().trim() : null;
		if (mask != null && mask.isEmpty()) {
			mask = null;
		}
		return new EditEngine.Options(mask, bool(args, "keep_existing", false), bool(args, "replace_only", false),
				bool(args, "dry_run", false), bool(args, "update_blocks", defaultUpdate), label(args));
	}

	public static boolean bool(JsonObject args, String name, boolean fallback) {
		JsonElement value = args.get(name);
		return value == null || value.isJsonNull() ? fallback : value.getAsBoolean();
	}

	public static int integer(JsonObject args, String name, int fallback) {
		JsonElement value = args.get(name);
		return value == null || value.isJsonNull() ? fallback : value.getAsInt();
	}

	public static double number(JsonObject args, String name, double fallback) {
		JsonElement value = args.get(name);
		return value == null || value.isJsonNull() ? fallback : value.getAsDouble();
	}

	public static long seed(JsonObject args) {
		JsonElement value = args.get("seed");
		return value == null || value.isJsonNull() ? 0 : value.getAsLong();
	}

	public static Schema seedProperty() {
		return Schema.integer().minimum(-9.0E15).maximum(9.0E15).defaultValue(0)
				.description("Seed for weighted palettes: the same seed gives the same block pattern. Default 0.");
	}
}
