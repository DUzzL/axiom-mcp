package io.github.duzzl.axiommcp.world;

import java.util.Locale;

/**
 * Pure helpers for clipboard transforms: how rotation arguments map to Axiom's quarter turns, and where a pasted
 * region lands for an anchor.
 */
public final class Transforms {
	private Transforms() {
	}

	/**
	 * Converts a clockwise rotation (seen from above for the y axis: north to east to south to west) in degrees into
	 * the number of counter-clockwise quarter turns that Axiom's clipboard rotation takes.
	 *
	 * @throws InvalidSpecException when the angle is not a multiple of 90
	 */
	public static int quarterTurnsCounterClockwise(int degreesClockwise) {
		if (degreesClockwise % 90 != 0) {
			throw new InvalidSpecException("rotate must be 0, 90, 180 or 270 degrees (clockwise); use transform_clipboard for other angles.");
		}
		int clockwise = Math.floorMod(degreesClockwise / 90, 4);
		return Math.floorMod(-clockwise, 4);
	}

	/** Which point of the pasted bounds sits at the requested position. */
	public enum Anchor {
		/** The lowest x, y and z of the pasted blocks. */
		MIN,
		/** The middle of the bounds on every axis (rounded down). */
		CENTER,
		/** The middle of the footprint at the lowest layer. */
		BOTTOM_CENTER;

		public static Anchor parse(String text) {
			return valueOf(text.toUpperCase(Locale.ROOT));
		}

		/**
		 * The offset to add to region coordinates so the anchor lands on {@code position}.
		 *
		 * @param min lowest corner of the region
		 * @param max highest corner of the region
		 */
		public int[] origin(int[] position, int[] min, int[] max) {
			int[] origin = new int[3];
			for (int axis = 0; axis < 3; axis++) {
				int anchor = switch (this) {
					case MIN -> min[axis];
					case CENTER -> Math.floorDiv(min[axis] + max[axis], 2);
					case BOTTOM_CENTER -> axis == 1 ? min[axis] : Math.floorDiv(min[axis] + max[axis], 2);
				};
				origin[axis] = position[axis] - anchor;
			}
			return origin;
		}
	}
}
