package io.github.duzzl.axiommcp.geometry;

import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.PolylineLimits;

import java.util.List;
import java.util.Locale;

/**
 * Pure validation and volume estimation for {@code draw_surface}.
 */
public final class SurfaceMath {
	public static final int MAX_GRID_SIDE = 64;
	public static final int MAX_POINTS = 1024;
	public static final int MAX_THICKNESS = 16;

	private SurfaceMath() {
	}

	public enum Mode {
		FLAT("flat", true),
		CATMULL_ROM("catmull_rom", true),
		BEZIER("bezier", true),
		HULL("hull", false),
		SMART_SURFACE("smart_surface", false),
		TRIANGLE_STRIP("triangle_strip", false),
		TRIANGLE_FAN("triangle_fan", false);

		public final String id;
		public final boolean requiresGrid;

		Mode(String id, boolean requiresGrid) {
			this.id = id;
			this.requiresGrid = requiresGrid;
		}

		public static Mode parse(String raw) {
			if (raw == null || raw.isBlank()) {
				throw new InvalidSpecException("mode is required");
			}
			String key = raw.trim().toLowerCase(Locale.ROOT);
			for (Mode mode : values()) {
				if (mode.id.equals(key)) {
					return mode;
				}
			}
			throw new InvalidSpecException("Unknown surface mode '" + raw
					+ "'. Valid: flat, catmull_rom, bezier, hull, smart_surface, triangle_strip, triangle_fan.");
		}
	}

	/** Validates a rectangular M x N control-point grid (M >= 2, N >= 2). */
	public static Box validateGrid(List<List<int[]>> grid) {
		if (grid == null || grid.size() < 2) {
			throw new InvalidSpecException("grid must have at least 2 rows of at least 2 points each");
		}
		if (grid.size() > MAX_GRID_SIDE) {
			throw new InvalidSpecException("grid cannot exceed " + MAX_GRID_SIDE + " rows");
		}
		int cols = grid.getFirst().size();
		if (cols < 2 || cols > MAX_GRID_SIDE) {
			throw new InvalidSpecException("each grid row must have between 2 and " + MAX_GRID_SIDE + " points");
		}
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		for (int r = 0; r < grid.size(); r++) {
			List<int[]> row = grid.get(r);
			if (row.size() != cols) {
				throw new InvalidSpecException("grid must be rectangular: row 0 has " + cols + " points, but row " + r + " has " + row.size());
			}
			for (int[] p : row) {
				minX = Math.min(minX, p[0]);
				minY = Math.min(minY, p[1]);
				minZ = Math.min(minZ, p[2]);
				maxX = Math.max(maxX, p[0]);
				maxY = Math.max(maxY, p[1]);
				maxZ = Math.max(maxZ, p[2]);
			}
		}
		return new Box(minX, minY, minZ, maxX, maxY, maxZ);
	}

	/** Validates a point cloud / triangle vertex list. */
	public static Box validatePoints(List<int[]> points) {
		if (points == null || points.size() < 3) {
			throw new InvalidSpecException("points must contain at least 3 positions");
		}
		if (points.size() > MAX_POINTS) {
			throw new InvalidSpecException("points cannot exceed " + MAX_POINTS + " positions");
		}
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
		return new Box(minX, minY, minZ, maxX, maxY, maxZ);
	}

	/** Estimates the rasterized surface area (in blocks) of a grid multiplied by thickness. */
	public static long estimateGridBlocks(List<List<int[]>> grid, int thickness) {
		double totalArea = 0.0;
		for (int r = 0; r < grid.size() - 1; r++) {
			List<int[]> row0 = grid.get(r);
			List<int[]> row1 = grid.get(r + 1);
			for (int c = 0; c < row0.size() - 1; c++) {
				int[] p00 = row0.get(c);
				int[] p10 = row0.get(c + 1);
				int[] p01 = row1.get(c);
				int[] p11 = row1.get(c + 1);
				totalArea += triangleBlocks(p00, p10, p11) + triangleBlocks(p00, p11, p01);
			}
		}
		// Multiply by ~2*thickness to account for voxelization density and spherical dilation
		double est = Math.max(1.0, totalArea) * Math.max(1, thickness) * 1.5;
		return est > Long.MAX_VALUE / 2.0 ? Long.MAX_VALUE : (long) Math.ceil(est);
	}

	/** Estimates blocks for point-based surface modes (hull, smart_surface, triangle strip/fan). */
	public static long estimatePointsBlocks(List<int[]> points, Mode mode, Box bounds, int thickness) {
		if (mode == Mode.TRIANGLE_STRIP) {
			double area = 0.0;
			for (int i = 0; i < points.size() - 2; i++) {
				area += triangleBlocks(points.get(i), points.get(i + 1), points.get(i + 2));
			}
			return Math.max(1L, (long) Math.ceil(area * Math.max(1, thickness) * 1.5));
		}
		if (mode == Mode.TRIANGLE_FAN) {
			double area = 0.0;
			int[] origin = points.getFirst();
			for (int i = 1; i < points.size() - 1; i++) {
				area += triangleBlocks(origin, points.get(i), points.get(i + 1));
			}
			return Math.max(1L, (long) Math.ceil(area * Math.max(1, thickness) * 1.5));
		}
		// Hull / smart_surface: convex hull fills its interior, so check fraction of bounding volume
		if (mode == Mode.HULL) {
			return Math.max(1L, bounds.volume() / 2);
		}
		// smart_surface is a surface shell bounded roughly by bounding-box surface area
		long dx = bounds.sizeX(), dy = bounds.sizeY(), dz = bounds.sizeZ();
		long surface = 2L * (dx * dy + dy * dz + dx * dz);
		return Math.max(1L, surface);
	}

	/**
	 * Rough number of blocks a rasterised triangle covers: its area, but at least its longest edge. Without the edge a
	 * sliver (three points nearly on one line) of any length would count as nothing.
	 */
	public static double triangleBlocks(int[] a, int[] b, int[] c) {
		return Math.max(1.0, Math.max(triangleArea(a, b, c), longestEdge(a, b, c)));
	}

	private static double longestEdge(int[] a, int[] b, int[] c) {
		return Math.max(PolylineLimits.distance(a, b), Math.max(PolylineLimits.distance(b, c), PolylineLimits.distance(c, a)));
	}

	/**
	 * Most 16x16x16 sections one shape may touch. A region keeps 4096 entries for every section with at least one block,
	 * so a long thin shape needs far more memory than its block count suggests.
	 */
	public static final int MAX_SECTIONS = 16_384;

	/** Refuses shapes that would touch more than {@link #MAX_SECTIONS} sections (see {@link #lineSections}). */
	public static void checkSections(double sections, String what) {
		if (sections > MAX_SECTIONS) {
			throw new InvalidSpecException(what + " touches about " + Math.round(sections) + " chunk sections (16x16x16 blocks); at most "
					+ MAX_SECTIONS + " are allowed per call. Split it into several calls.");
		}
	}

	/** Rough number of sections a line of this length touches: it enters a new one about every 10 blocks. */
	public static double lineSections(double length) {
		return 1.0 + length / 10.0;
	}

	/** Rough number of sections a triangle touches: about one per 16x16 blocks of area, more along its edges. */
	public static double triangleSections(int[] a, int[] b, int[] c) {
		return triangleArea(a, b, c) / 128.0 + lineSections(longestEdge(a, b, c));
	}

	public static double triangleArea(int[] a, int[] b, int[] c) {
		double abx = b[0] - a[0], aby = b[1] - a[1], abz = b[2] - a[2];
		double acx = c[0] - a[0], acy = c[1] - a[1], acz = c[2] - a[2];
		double cx = aby * acz - abz * acy;
		double cy = abz * acx - abx * acz;
		double cz = abx * acy - aby * acx;
		return 0.5 * Math.sqrt(cx * cx + cy * cy + cz * cz);
	}
}
