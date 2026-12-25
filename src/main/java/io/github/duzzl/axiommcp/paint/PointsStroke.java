package io.github.duzzl.axiommcp.paint;

import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;

import java.util.List;

/**
 * A round brush swept along a polyline of block positions: every block whose centre is within {@code radius} of a
 * segment (or of the single point). Used by {@code paint_biome}.
 *
 * <p>Each segment carries its bounding box (grown by the radius), so a position is only measured against the segments
 * whose box contains it, and {@link #restrictedTo} hands a tile of work only the segments that can reach it.
 */
public final class PointsStroke implements Shape {
	public static final int MAX_POINTS = 256;
	public static final double MAX_RADIUS = 64;

	private final int pointCount;
	private final double radius;
	private final double radiusSquared;
	private final Box bounds;
	/** Segment endpoints a = (ax, ay, az), b = (bx, by, bz); one degenerate segment for a single point. */
	private final int[] ax, ay, az, bx, by, bz;
	/** Segment boxes grown by the radius. */
	private final int[] minX, minY, minZ, maxX, maxY, maxZ;

	public PointsStroke(List<int[]> points, double radius) {
		if (points.isEmpty()) {
			throw new InvalidSpecException("points must contain at least one [x, y, z] position");
		}
		if (points.size() > MAX_POINTS) {
			throw new InvalidSpecException("points has " + points.size() + " entries; at most " + MAX_POINTS + " are allowed");
		}
		if (!(radius >= 0 && radius <= MAX_RADIUS)) {
			throw new InvalidSpecException("radius must be between 0 and " + (int) MAX_RADIUS);
		}
		this.pointCount = points.size();
		this.radius = radius;
		this.radiusSquared = radius * radius;
		int segments = Math.max(1, points.size() - 1);
		ax = new int[segments];
		ay = new int[segments];
		az = new int[segments];
		bx = new int[segments];
		by = new int[segments];
		bz = new int[segments];
		for (int i = 0; i < segments; i++) {
			int[] a = points.get(i);
			int[] b = points.get(Math.min(points.size() - 1, i + 1));
			ax[i] = a[0];
			ay[i] = a[1];
			az[i] = a[2];
			bx[i] = b[0];
			by[i] = b[1];
			bz[i] = b[2];
		}
		int reach = (int) Math.floor(radius);
		minX = new int[segments];
		minY = new int[segments];
		minZ = new int[segments];
		maxX = new int[segments];
		maxY = new int[segments];
		maxZ = new int[segments];
		for (int i = 0; i < segments; i++) {
			minX[i] = Math.min(ax[i], bx[i]) - reach;
			minY[i] = Math.min(ay[i], by[i]) - reach;
			minZ[i] = Math.min(az[i], bz[i]) - reach;
			maxX[i] = Math.max(ax[i], bx[i]) + reach;
			maxY[i] = Math.max(ay[i], by[i]) + reach;
			maxZ[i] = Math.max(az[i], bz[i]) + reach;
		}
		this.bounds = enclosing(0, segments);
	}

	/** A copy with only the given segments (same radius). */
	private PointsStroke(PointsStroke source, int[] keep) {
		this.pointCount = source.pointCount;
		this.radius = source.radius;
		this.radiusSquared = source.radiusSquared;
		int n = keep.length;
		ax = new int[n];
		ay = new int[n];
		az = new int[n];
		bx = new int[n];
		by = new int[n];
		bz = new int[n];
		minX = new int[n];
		minY = new int[n];
		minZ = new int[n];
		maxX = new int[n];
		maxY = new int[n];
		maxZ = new int[n];
		for (int i = 0; i < n; i++) {
			int s = keep[i];
			ax[i] = source.ax[s];
			ay[i] = source.ay[s];
			az[i] = source.az[s];
			bx[i] = source.bx[s];
			by[i] = source.by[s];
			bz[i] = source.bz[s];
			minX[i] = source.minX[s];
			minY[i] = source.minY[s];
			minZ[i] = source.minZ[s];
			maxX[i] = source.maxX[s];
			maxY[i] = source.maxY[s];
			maxZ[i] = source.maxZ[s];
		}
		this.bounds = n == 0 ? source.bounds : enclosing(0, n);
	}

	private Box enclosing(int from, int to) {
		int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
		int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
		for (int i = from; i < to; i++) {
			x0 = Math.min(x0, minX[i]);
			y0 = Math.min(y0, minY[i]);
			z0 = Math.min(z0, minZ[i]);
			x1 = Math.max(x1, maxX[i]);
			y1 = Math.max(y1, maxY[i]);
			z1 = Math.max(z1, maxZ[i]);
		}
		return new Box(x0, y0, z0, x1, y1, z1);
	}

	/**
	 * The same stroke for positions inside {@code region} only: it keeps just the segments whose grown box overlaps the
	 * region, so testing the positions of a small tile of a long stroke costs a few segments instead of all of them.
	 * {@link #contains} agrees with this stroke for every position inside the region.
	 */
	public PointsStroke restrictedTo(Box region) {
		int[] keep = new int[ax.length];
		int n = 0;
		for (int i = 0; i < ax.length; i++) {
			if (maxX[i] >= region.minX() && minX[i] <= region.maxX() && maxY[i] >= region.minY() && minY[i] <= region.maxY()
					&& maxZ[i] >= region.minZ() && minZ[i] <= region.maxZ()) {
				keep[n++] = i;
			}
		}
		return new PointsStroke(this, java.util.Arrays.copyOf(keep, n));
	}

	/** Segments this stroke measures against (for tests). */
	int segmentCount() {
		return ax.length;
	}

	@Override
	public Box bounds() {
		return bounds;
	}

	@Override
	public boolean contains(int x, int y, int z) {
		for (int i = 0; i < ax.length; i++) {
			if (x < minX[i] || x > maxX[i] || y < minY[i] || y > maxY[i] || z < minZ[i] || z > maxZ[i]) {
				continue;
			}
			if (segmentDistanceSquared(x, y, z, ax[i], ay[i], az[i], bx[i], by[i], bz[i]) <= radiusSquared) {
				return true;
			}
		}
		return false;
	}

	/** Squared distance from block (x, y, z) to the segment a..b (block centres). */
	static double segmentDistanceSquared(int x, int y, int z, int[] a, int[] b) {
		return segmentDistanceSquared(x, y, z, a[0], a[1], a[2], b[0], b[1], b[2]);
	}

	private static double segmentDistanceSquared(int x, int y, int z, int ax, int ay, int az, int bx, int by, int bz) {
		double dx = bx - ax;
		double dy = by - ay;
		double dz = bz - az;
		double lengthSquared = dx * dx + dy * dy + dz * dz;
		double t = lengthSquared == 0 ? 0 : ((x - ax) * dx + (y - ay) * dy + (z - az) * dz) / lengthSquared;
		t = Math.max(0, Math.min(1, t));
		double px = ax + t * dx - x;
		double py = ay + t * dy - y;
		double pz = az + t * dz - z;
		return px * px + py * py + pz * pz;
	}

	@Override
	public String describe() {
		return "stroke (" + pointCount + (pointCount == 1 ? " point" : " points") + ", r=" + radius + ")";
	}
}
