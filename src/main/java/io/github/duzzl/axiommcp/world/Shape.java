package io.github.duzzl.axiommcp.world;

/**
 * A set of block positions an edit or read covers. Implementations must be cheap to query; {@link #contains} is
 * called for every position of {@link #bounds()}.
 *
 * <p>Shapes backed by live game state (Axiom's selection) may only be queried on the client thread.
 */
public interface Shape {
	/** Smallest box containing every position of the shape. */
	Box bounds();

	boolean contains(int x, int y, int z);

	/** Short human-readable description for history entries and results, e.g. "sphere r=5". */
	String describe();

	/** Whether every position of the bounds is part of the shape (allows faster iteration). */
	default boolean isFullBox() {
		return false;
	}

	/** The plain box shape. */
	static Shape box(Box box) {
		return new Shape() {
			@Override
			public Box bounds() {
				return box;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				return box.contains(x, y, z);
			}

			@Override
			public String describe() {
				return "box " + box.sizeX() + "x" + box.sizeY() + "x" + box.sizeZ();
			}

			@Override
			public boolean isFullBox() {
				return true;
			}
		};
	}

	/**
	 * A ball around the center of block {@code (cx, cy, cz)}: every block whose center lies within {@code radius}
	 * blocks of that center. Radius 0 is the single center block.
	 */
	static Shape sphere(int cx, int cy, int cz, double radius) {
		int r = (int) Math.floor(radius);
		Box bounds = new Box(cx - r, cy - r, cz - r, cx + r, cy + r, cz + r);
		double limit = radius * radius + 1e-9;
		return new Shape() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				long dx = x - cx;
				long dy = y - cy;
				long dz = z - cz;
				return dx * dx + dy * dy + dz * dz <= limit;
			}

			@Override
			public String describe() {
				return "sphere r=" + trim(radius);
			}
		};
	}

	/**
	 * An upright cylinder: base center block {@code (cx, cy, cz)}, extending {@code height} blocks upwards (the base
	 * layer included); blocks whose center is within {@code radius} horizontally.
	 */
	static Shape cylinder(int cx, int cy, int cz, double radius, int height) {
		int r = (int) Math.floor(radius);
		Box bounds = new Box(cx - r, cy, cz - r, cx + r, cy + height - 1, cz + r);
		double limit = radius * radius + 1e-9;
		return new Shape() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				if (y < bounds.minY() || y > bounds.maxY()) {
					return false;
				}
				long dx = x - cx;
				long dz = z - cz;
				return dx * dx + dz * dz <= limit;
			}

			@Override
			public String describe() {
				return "cylinder r=" + trim(radius) + " h=" + height;
			}
		};
	}

	private static String trim(double value) {
		return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
	}
}
