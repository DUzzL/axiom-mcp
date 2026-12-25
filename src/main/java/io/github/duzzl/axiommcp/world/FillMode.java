package io.github.duzzl.axiommcp.world;

import java.util.Locale;

/**
 * Which part of a target a fill covers. The shell is found through the shape itself (a position is on the top if
 * the position above is outside the shape), so it works for boxes, spheres, cylinders and selections alike.
 */
public enum FillMode {
	/** Every position of the target. */
	ALL,
	/** Positions with a horizontal neighbour outside the target (the side walls, all heights). */
	WALLS,
	/** The whole hull: walls, top and bottom (a hollow shell). */
	OUTLINE,
	/** Positions whose upper neighbour is outside the target (roof / top layer). */
	TOP,
	/** Positions whose lower neighbour is outside the target (floor). */
	BOTTOM,
	/** Positions with all six neighbours inside the target (the interior without the hull). */
	INSIDE;

	public static FillMode parse(String name) {
		try {
			return valueOf(name.toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw new InvalidSpecException("Unknown mode '" + name + "'; use all, walls, outline, top, bottom or inside");
		}
	}

	public String id() {
		return name().toLowerCase(Locale.ROOT);
	}

	/** Whether the position (which must be inside the shape) is covered by this mode. */
	public boolean covers(Shape shape, int x, int y, int z) {
		return switch (this) {
			case ALL -> true;
			case TOP -> !shape.contains(x, y + 1, z);
			case BOTTOM -> !shape.contains(x, y - 1, z);
			case WALLS -> horizontalEdge(shape, x, y, z);
			case OUTLINE -> horizontalEdge(shape, x, y, z) || !shape.contains(x, y + 1, z) || !shape.contains(x, y - 1, z);
			case INSIDE -> !horizontalEdge(shape, x, y, z) && shape.contains(x, y + 1, z) && shape.contains(x, y - 1, z);
		};
	}

	private static boolean horizontalEdge(Shape shape, int x, int y, int z) {
		return !shape.contains(x + 1, y, z) || !shape.contains(x - 1, y, z) || !shape.contains(x, y, z + 1) || !shape.contains(x, y, z - 1);
	}
}
