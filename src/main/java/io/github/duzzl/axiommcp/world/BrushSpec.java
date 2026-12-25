package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Pure specification of an Axiom 3D brush shape (used by stroke targets and terrain tools).
 */
public record BrushSpec(ShapeKind shape, int radius, int height, float coneRounding, ConeDirection coneDirection) {
	/** Upper bound for brush radii/heights in MCP calls (matches Axiom's UI slider). */
	public static final int MAX_RADIUS = 50;
	public static final int MAX_HEIGHT = 50;

	public enum ShapeKind {
		SPHERE("sphere", false),
		CUBE("cube", false),
		OCTAHEDRON("octahedron", false),
		CYLINDER("cylinder", true),
		ELLIPSOID("ellipsoid", true),
		CUBOID("cuboid", true),
		CAPSULE("capsule", true),
		BICONE("bicone", true);

		private final String id;
		private final boolean hasHeight;

		ShapeKind(String id, boolean hasHeight) {
			this.id = id;
			this.hasHeight = hasHeight;
		}

		public String id() {
			return id;
		}

		public boolean hasHeight() {
			return hasHeight;
		}

		public static ShapeKind parse(String raw) {
			if (raw == null) {
				throw new InvalidSpecException("brush.shape is required; expected one of " + allNames());
			}
			String lower = raw.trim().toLowerCase(Locale.ROOT);
			if (lower.equals("cone")) {
				return BICONE;
			}
			for (ShapeKind kind : values()) {
				if (kind.id.equals(lower)) {
					return kind;
				}
			}
			throw new InvalidSpecException("Unknown brush.shape '" + raw + "'; expected one of " + allNames() + ".");
		}

		public static String[] ids() {
			return Arrays.stream(values()).map(ShapeKind::id).toArray(String[]::new);
		}

		private static String allNames() {
			return Arrays.stream(values()).map(ShapeKind::id).collect(Collectors.joining(", "));
		}
	}

	public enum ConeDirection {
		BOTH("both", 0),
		UP("up", 1),
		DOWN("down", 2);

		private final String id;
		private final int code;

		ConeDirection(String id, int code) {
			this.id = id;
			this.code = code;
		}

		public String id() {
			return id;
		}

		public int code() {
			return code;
		}

		public static ConeDirection parse(String raw) {
			if (raw == null) {
				return BOTH;
			}
			String lower = raw.trim().toLowerCase(Locale.ROOT);
			for (ConeDirection dir : values()) {
				if (dir.id.equals(lower)) {
					return dir;
				}
			}
			throw new InvalidSpecException("Unknown brush.cone_direction '" + raw + "'; expected both, up or down.");
		}
	}

	public BrushSpec {
		if (shape == null) {
			throw new InvalidSpecException("brush.shape is required");
		}
		if (radius < 0 || radius > MAX_RADIUS) {
			throw new InvalidSpecException("brush.radius must be an integer between 0 and " + MAX_RADIUS);
		}
		if (height < 0 || height > MAX_HEIGHT) {
			throw new InvalidSpecException("brush.height must be an integer between 0 and " + MAX_HEIGHT);
		}
		if (!(coneRounding >= 0.0f && coneRounding <= 1.0f)) {
			throw new InvalidSpecException("brush.cone_rounding must be between 0 and 1");
		}
		if (coneDirection == null) {
			coneDirection = ConeDirection.BOTH;
		}
	}

	public static BrushSpec sphere(int radius) {
		return new BrushSpec(ShapeKind.SPHERE, radius, radius, 0.0f, ConeDirection.BOTH);
	}

	/** Parses a brush JSON object: {@code {shape, radius, height?, cone_rounding?, cone_direction?}}. */
	public static BrushSpec parse(JsonObject json) {
		if (json == null) {
			throw new InvalidSpecException("brush must be an object, e.g. {\"shape\":\"sphere\",\"radius\":5}");
		}
		ShapeKind shape = json.has("shape") && !json.get("shape").isJsonNull()
				? ShapeKind.parse(json.get("shape").getAsString())
				: ShapeKind.SPHERE;
		int radius = wholeInt(json.get("radius"), "brush.radius", 0, MAX_RADIUS);
		int height = radius;
		if (json.has("height") && !json.get("height").isJsonNull()) {
			height = wholeInt(json.get("height"), "brush.height", 0, MAX_HEIGHT);
		}
		float rounding = 0.0f;
		if (json.has("cone_rounding") && !json.get("cone_rounding").isJsonNull()) {
			rounding = (float) number(json.get("cone_rounding"), "brush.cone_rounding");
			if (!(rounding >= 0.0f && rounding <= 1.0f)) {
				throw new InvalidSpecException("brush.cone_rounding must be between 0 and 1");
			}
		}
		ConeDirection direction = json.has("cone_direction") && !json.get("cone_direction").isJsonNull()
				? ConeDirection.parse(json.get("cone_direction").getAsString())
				: ConeDirection.BOTH;
		return new BrushSpec(shape, radius, height, rounding, direction);
	}

	/** Maximum vertical half-extent of the brush around a stroke center. */
	public int maxExtentY() {
		return switch (shape) {
			case SPHERE, CUBE, OCTAHEDRON -> radius;
			case CYLINDER, ELLIPSOID, CUBOID, BICONE -> height;
			case CAPSULE -> height + radius;
		};
	}

	/** Maximum horizontal half-extent of the brush around a stroke center. */
	public int maxExtentXZ() {
		return radius;
	}

	public String describe() {
		if (shape.hasHeight()) {
			return shape.id() + " r=" + radius + " h=" + height;
		}
		return shape.id() + " r=" + radius;
	}

	private static int wholeInt(JsonElement value, String name, int min, int max) {
		double d = number(value, name);
		if (d != Math.rint(d) || d < min || d > max) {
			throw new InvalidSpecException(name + " must be an integer between " + min + " and " + max);
		}
		return (int) d;
	}

	private static double number(JsonElement value, String name) {
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
			throw new InvalidSpecException(name + " must be a number");
		}
		double d = value.getAsDouble();
		if (Double.isNaN(d) || Double.isInfinite(d)) {
			throw new InvalidSpecException(name + " must be a finite number");
		}
		return d;
	}
}
