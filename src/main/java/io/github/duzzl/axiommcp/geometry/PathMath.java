package io.github.duzzl.axiommcp.geometry;

import io.github.duzzl.axiommcp.world.InvalidSpecException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Option enums for {@code draw_path} (curve, profile, easing) and a pre-rasterization volume estimate. The path
 * itself is rasterized by Axiom's path tool (see {@code GeometryAdapter.drawPath}).
 */
public final class PathMath {
	private PathMath() {
	}

	public enum Curve {
		BRESENHAM("bresenham"),
		DDA("dda"),
		CATENARY("catenary"),
		CATMULL_ROM("catmull_rom"),
		BEZIER("bezier");

		public final String id;

		Curve(String id) {
			this.id = id;
		}

		public static Curve parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return CATMULL_ROM;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (Curve value : values()) {
				if (value.id.equals(key)) {
					return value;
				}
			}
			throw new InvalidSpecException("Unknown curve '" + raw + "'. Valid: bresenham, dda, catenary, catmull_rom, bezier.");
		}
	}

	public enum Profile {
		ROUND("round"),
		FLAT("flat"),
		SPIKE("spike"),
		CLIPBOARD("clipboard");

		public final String id;

		Profile(String id) {
			this.id = id;
		}

		public static Profile parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return ROUND;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (Profile value : values()) {
				if (value.id.equals(key)) {
					return value;
				}
			}
			throw new InvalidSpecException("Unknown profile '" + raw + "'. Valid: round, flat, spike, clipboard.");
		}
	}

	public enum Easing {
		LINEAR("linear"),
		SLIGHT("slight"),
		QUAD("quad"),
		CUBIC("cubic"),
		QUARTIC("quartic");

		public final String id;

		Easing(String id) {
			this.id = id;
		}

		public static Easing parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return LINEAR;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (Easing value : values()) {
				if (value.id.equals(key)) {
					return value;
				}
			}
			throw new InvalidSpecException("Unknown easing '" + raw + "'. Valid: linear, slight, quad, cubic, quartic.");
		}
	}

	public enum EasingType {
		IN("in"),
		OUT("out"),
		IN_OUT("in_out");

		public final String id;

		EasingType(String id) {
			this.id = id;
		}

		public static EasingType parse(String raw) {
			if (raw == null || raw.isBlank()) {
				return IN_OUT;
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (EasingType value : values()) {
				if (value.id.equals(key)) {
					return value;
				}
			}
			throw new InvalidSpecException("Unknown easing_type '" + raw + "'. Valid: in, out, in_out.");
		}
	}

	/** Total Euclidean polyline length across control points (multiplied by catenary slack if applicable). */
	public static double estimateLength(List<int[]> points, Curve curve, boolean looped, double slackPercent) {
		int n = points.size();
		if (n < 2) {
			return 1.0;
		}
		double length = 0.0;
		int segments = looped ? n : n - 1;
		for (int i = 0; i < segments; i++) {
			int[] a = points.get(i);
			int[] b = points.get((i + 1) % n);
			double dx = b[0] - a[0];
			double dy = b[1] - a[1];
			double dz = b[2] - a[2];
			length += Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		if (curve == Curve.CATENARY) {
			length *= 1.0 + Math.max(0.0, slackPercent) / 100.0;
		}
		return Math.max(1.0, length);
	}

	/** Estimates peak rasterized blocks to refuse excessively huge paths before allocation. */
	public static long estimateBlocks(List<int[]> points, Curve curve, Profile profile, boolean looped,
									  double slackPercent, double maxRadius, int depth, int clipboardBlocks,
									  boolean stairsAndSlabs) {
		double length = estimateLength(points, curve, looped, slackPercent);
		double crossSection = switch (profile) {
			case ROUND, SPIKE -> Math.PI * (maxRadius + 0.5) * (maxRadius + 0.5);
			case FLAT -> (2.0 * maxRadius + 1.0) * (depth + 1.0);
			case CLIPBOARD -> Math.max(1.0, Math.pow(Math.max(1, clipboardBlocks), 2.0 / 3.0));
		};
		double scale = stairsAndSlabs ? 8.0 : 1.0;
		double est = length * crossSection * scale;
		return est > Long.MAX_VALUE / 2.0 ? Long.MAX_VALUE : Math.max(1L, (long) Math.ceil(est));
	}
}
