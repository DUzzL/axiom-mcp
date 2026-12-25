package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The region a tool works on, as the model wrote it. Exactly one of the keys {@code box}, {@code selection},
 * {@code sphere}, {@code cylinder} (later also {@code stroke}) is set. Resolve to a {@link Shape} with
 * {@link #resolve(SelectionSource)}.
 */
public sealed interface TargetSpec {
	/** Kinds of target; tools state which they accept. */
	enum Kind {
		BOX("box"), SELECTION("selection"), SPHERE("sphere"), CYLINDER("cylinder"),
		/** A brush swept along a polyline; added together with the terrain tools. */
		STROKE("stroke");

		public final String key;

		Kind(String key) {
			this.key = key;
		}
	}

	/** The kinds every block-writing and analysing tool of the basic set accepts. */
	Set<Kind> BASIC = EnumSet.of(Kind.BOX, Kind.SELECTION, Kind.SPHERE, Kind.CYLINDER);

	/** All target kinds, including brush strokes swept along a polyline. */
	Set<Kind> ALL = EnumSet.allOf(Kind.class);

	/** Maximum number of polyline control points in one stroke target. */
	int MAX_STROKE_POINTS = 256;

	/** Provides Axiom's current selection; implemented in the integration layer. */
	interface SelectionSource {
		/** @throws InvalidSpecException when there is no selection */
		Shape selection();
	}

	Kind kind();

	Shape resolve(SelectionSource selection);

	record BoxTarget(Box box) implements TargetSpec {
		public Kind kind() {
			return Kind.BOX;
		}

		public Shape resolve(SelectionSource selection) {
			return Shape.box(box);
		}
	}

	record SelectionTarget() implements TargetSpec {
		public Kind kind() {
			return Kind.SELECTION;
		}

		public Shape resolve(SelectionSource selection) {
			return selection.selection();
		}
	}

	record SphereTarget(int[] center, double radius) implements TargetSpec {
		public Kind kind() {
			return Kind.SPHERE;
		}

		public Shape resolve(SelectionSource selection) {
			return Shape.sphere(center[0], center[1], center[2], radius);
		}
	}

	record CylinderTarget(int[] center, double radius, int height) implements TargetSpec {
		public Kind kind() {
			return Kind.CYLINDER;
		}

		public Shape resolve(SelectionSource selection) {
			return Shape.cylinder(center[0], center[1], center[2], radius, height);
		}
	}

	/** A 3D brush swept along a polyline of integer block coordinates (a single point is a single dab). */
	record StrokeTarget(List<int[]> points, BrushSpec brush) implements TargetSpec {
		public StrokeTarget {
			if (points == null || points.isEmpty()) {
				throw new InvalidSpecException("stroke.points must contain at least one [x, y, z] point");
			}
			if (points.size() > MAX_STROKE_POINTS) {
				throw new InvalidSpecException("stroke.points has " + points.size() + " points; at most " + MAX_STROKE_POINTS + " are allowed");
			}
			if (brush == null) {
				throw new InvalidSpecException("stroke.brush is required");
			}
			PolylineLimits.check(points, "stroke.points");
			List<int[]> copy = new ArrayList<>(points.size());
			for (int[] p : points) {
				copy.add(new int[]{p[0], p[1], p[2]});
			}
			points = List.copyOf(copy);
		}

		@Override
		public Kind kind() {
			return Kind.STROKE;
		}

		/** Conservative bounding box enclosing every voxel the swept brush can reach. */
		public Box approxBounds() {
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
			int rx = brush.maxExtentXZ();
			int ry = brush.maxExtentY();
			return new Box(minX - rx, minY - ry, minZ - rx, maxX + rx, maxY + ry, maxZ + rx);
		}

		public String describe() {
			return "stroke (" + points.size() + (points.size() == 1 ? " dab, " : " pts, ") + brush.describe() + ")";
		}

		@Override
		public Shape resolve(SelectionSource selection) {
			throw new InvalidSpecException("Stroke targets must be resolved through the Axiom integration layer.");
		}
	}

	/**
	 * Fixed y range accepted for any coordinate when the level is not known yet. Packed block positions keep 12 bits of
	 * y, so values outside it would wrap; no dimension's build height exceeds it.
	 */
	int MIN_Y = -2048;
	int MAX_Y = 2047;

	/** Upper bound for radii and heights; the volume limit is checked separately. */
	double MAX_RADIUS = 1024;

	/**
	 * Parses a target object.
	 *
	 * @param allowed kinds the calling tool supports
	 * @throws InvalidSpecException with a message for the model
	 */
	static TargetSpec parse(JsonObject json, Set<Kind> allowed) {
		List<String> keys = new ArrayList<>();
		for (Kind kind : Kind.values()) {
			if (json.has(kind.key) && !json.get(kind.key).isJsonNull()) {
				keys.add(kind.key);
			}
		}
		if (keys.size() != 1) {
			throw new InvalidSpecException("target needs exactly one of " + names(allowed) + (keys.isEmpty() ? "" : ", got " + keys)
					+ ". Example: {\"box\":{\"min\":[0,64,0],\"max\":[10,70,10]}}");
		}
		Kind kind = Kind.valueOf(keys.getFirst().toUpperCase(java.util.Locale.ROOT));
		if (!allowed.contains(kind)) {
			throw new InvalidSpecException("This tool does not accept a " + kind.key + " target; use one of " + names(allowed) + ".");
		}
		JsonElement value = json.get(kind.key);
		return switch (kind) {
			case BOX -> {
				JsonObject box = object(value, "box");
				yield new BoxTarget(Box.of(point(box.get("min"), "box.min"), point(box.get("max"), "box.max")));
			}
			case SELECTION -> {
				if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean() || !value.getAsBoolean()) {
					throw new InvalidSpecException("selection must be true (it uses Axiom's current selection)");
				}
				yield new SelectionTarget();
			}
			case SPHERE -> {
				JsonObject sphere = object(value, "sphere");
				yield new SphereTarget(point(sphere.get("center"), "sphere.center"), radius(sphere.get("radius"), "sphere.radius"));
			}
			case CYLINDER -> {
				JsonObject cylinder = object(value, "cylinder");
				double height = radius(cylinder.get("height"), "cylinder.height");
				if (height < 1 || height != Math.rint(height)) {
					throw new InvalidSpecException("cylinder.height must be a whole number >= 1");
				}
				yield new CylinderTarget(point(cylinder.get("center"), "cylinder.center"), radius(cylinder.get("radius"), "cylinder.radius"), (int) height);
			}
			case STROKE -> parseStroke(object(value, "stroke"));
		};
	}

	/** Parses a stroke object {@code {points: [[x,y,z], ...], brush: {shape, radius, height?}}}. */
	static StrokeTarget parseStroke(JsonObject stroke) {
		JsonElement rawPoints = stroke.get("points");
		if (rawPoints == null || !rawPoints.isJsonArray()) {
			throw new InvalidSpecException("stroke.points must be an array of [x, y, z] positions");
		}
		JsonArray array = rawPoints.getAsJsonArray();
		if (array.isEmpty()) {
			throw new InvalidSpecException("stroke.points must contain at least one [x, y, z] point");
		}
		if (array.size() > MAX_STROKE_POINTS) {
			throw new InvalidSpecException("stroke.points has " + array.size() + " points; at most " + MAX_STROKE_POINTS + " are allowed");
		}
		List<int[]> points = new ArrayList<>(array.size());
		for (int i = 0; i < array.size(); i++) {
			points.add(point(array.get(i), "stroke.points[" + i + "]"));
		}
		BrushSpec brush = BrushSpec.parse(object(stroke.get("brush"), "stroke.brush"));
		return new StrokeTarget(points, brush);
	}

	private static String names(Set<Kind> allowed) {
		return allowed.stream().map(kind -> kind.key).toList().toString();
	}

	private static JsonObject object(JsonElement value, String name) {
		if (value == null || !value.isJsonObject()) {
			throw new InvalidSpecException(name + " must be an object");
		}
		return value.getAsJsonObject();
	}

	private static double radius(JsonElement value, String name) {
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
			throw new InvalidSpecException(name + " must be a number");
		}
		double radius = value.getAsDouble();
		if (!(radius >= 0) || radius > MAX_RADIUS) {
			throw new InvalidSpecException(name + " must be between 0 and " + (int) MAX_RADIUS);
		}
		return radius;
	}

	/** Parses [x, y, z] or {x, y, z} with whole-number coordinates. */
	public static int[] point(JsonElement value, String name) {
		double[] raw = new double[3];
		if (value != null && value.isJsonArray() && value.getAsJsonArray().size() == 3) {
			JsonArray array = value.getAsJsonArray();
			for (int i = 0; i < 3; i++) {
				raw[i] = number(array.get(i), name);
			}
		} else if (value != null && value.isJsonObject()) {
			JsonObject object = value.getAsJsonObject();
			raw[0] = number(object.get("x"), name + ".x");
			raw[1] = number(object.get("y"), name + ".y");
			raw[2] = number(object.get("z"), name + ".z");
		} else {
			throw new InvalidSpecException(name + " must be [x, y, z]");
		}
		int[] point = new int[3];
		for (int i = 0; i < 3; i++) {
			if (raw[i] != Math.rint(raw[i]) || Math.abs(raw[i]) > 30_000_000) {
				throw new InvalidSpecException(name + " must contain whole block coordinates");
			}
			point[i] = (int) raw[i];
		}
		if (point[1] < MIN_Y || point[1] > MAX_Y) {
			throw new InvalidSpecException(name + " has y = " + point[1] + "; y must be between " + MIN_Y + " and " + MAX_Y
					+ " (no dimension is taller; get_context shows the real build height min_y..max_y).");
		}
		return point;
	}

	private static double number(JsonElement value, String name) {
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
			throw new InvalidSpecException(name + " must be a number");
		}
		return value.getAsDouble();
	}
}
