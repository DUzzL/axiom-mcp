package io.github.duzzl.axiommcp.world;

import java.util.List;

/**
 * Parse-time limits for point lists (brush strokes, terrain point lists, slope endpoints, fluid seeds). Work and memory
 * of every brush sweep grow with the distance between points, so a mistyped coordinate must be rejected before any
 * world access or allocation happens.
 */
public final class PolylineLimits {
	/** Maximum summed Euclidean length of all segments of one point list, in blocks. */
	public static final double MAX_TOTAL_LENGTH = 2048.0;
	/** Maximum extent of the points' bounding box on any axis, in blocks (inclusive span minus one). */
	public static final int MAX_SPAN = 1024;

	private PolylineLimits() {
	}

	/**
	 * Throws {@link InvalidSpecException} when the polyline through {@code points} is longer than
	 * {@link #MAX_TOTAL_LENGTH} or its bounding box spans more than {@link #MAX_SPAN} blocks on an axis.
	 *
	 * @param name argument name used in the error message, for example {@code stroke.points}
	 */
	public static void check(List<int[]> points, String name) {
		checkSpan(points, name);
		if (points == null) {
			return;
		}
		double length = 0.0;
		for (int i = 1; i < points.size(); i++) {
			length += distance(points.get(i - 1), points.get(i));
		}
		if (length > MAX_TOTAL_LENGTH) {
			throw new InvalidSpecException(name + " is " + Math.round(length) + " blocks long in total; at most "
					+ (int) MAX_TOTAL_LENGTH + " are allowed. Check the coordinates or split the work into several calls.");
		}
	}

	/** Only the bounding box part of {@link #check}, for points that are not one connected line. */
	public static void checkSpan(List<int[]> points, String name) {
		if (points == null || points.isEmpty()) {
			return;
		}
		long span = 0;
		for (int axis = 0; axis < 3; axis++) {
			long min = Long.MAX_VALUE;
			long max = Long.MIN_VALUE;
			for (int[] p : points) {
				min = Math.min(min, p[axis]);
				max = Math.max(max, p[axis]);
			}
			span = Math.max(span, max - min);
		}
		if (span > MAX_SPAN) {
			throw new InvalidSpecException(name + " spans " + span + " blocks on one axis; at most " + MAX_SPAN
					+ " are allowed. Check the coordinates or split the work into several calls.");
		}
	}

	/** Euclidean distance of two points. */
	public static double distance(int[] a, int[] b) {
		double dx = (double) b[0] - a[0];
		double dy = (double) b[1] - a[1];
		double dz = (double) b[2] - a[2];
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}
}
