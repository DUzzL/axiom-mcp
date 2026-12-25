package io.github.duzzl.axiommcp.world;

/**
 * An upper estimate of the work Axiom's selection expand/shrink does, so {@code modify_selection} can
 * refuse a call that would freeze the game thread. Growing or eroding a selection by a radius {@code r} touches, for
 * every border position, a part of a ball of that radius; how much depends on how exposed the position is. The model
 * here: a position with one open face (a flat side) costs a line of {@code r + 1} positions, two open faces (an edge)
 * a square of {@code (r + 1)^2}, three or more (a corner, a thin spike, a lone block) a cube of {@code (r + 1)^3}.
 * Interior positions cost nothing.
 */
public final class ReshapeCost {
	/** Work above this many position visits is refused (a few seconds on the game thread at most). */
	public static final long MAX_WORK = 50_000_000L;

	private ReshapeCost() {
	}

	/** Cost of one border position with {@code openFaces} (1..6) unselected face neighbours. */
	public static long perPosition(int openFaces, int radius) {
		long side = radius + 1L;
		return switch (openFaces) {
			case 0 -> 0;
			case 1 -> side;
			case 2 -> side * side;
			default -> side * side * side;
		};
	}

	/**
	 * @param byOpenFaces {@code byOpenFaces[k]} = number of selected positions with k open faces, k = 0..6
	 * @return the estimated work, saturated at {@link Long#MAX_VALUE}
	 */
	public static long estimate(long[] byOpenFaces, int radius) {
		long total = 0;
		for (int k = 1; k < byOpenFaces.length; k++) {
			total = Box.saturatedSum(total, Box.saturatedProduct(byOpenFaces[k], perPosition(k, radius)));
		}
		return total;
	}

	/**
	 * Exact open-face counts of a solid box selection: along each axis a position is at no end (0 open faces), at one
	 * end (1) or, for a size of 1, at both ends (2); the per-axis counts combine independently.
	 */
	public static long[] boxOpenFaces(long sizeX, long sizeY, long sizeZ) {
		long[] result = {1};
		for (long size : new long[]{sizeX, sizeY, sizeZ}) {
			long[] axis = {Math.max(0, size - 2), size >= 2 ? 2 : 0, size == 1 ? 1 : 0};
			long[] next = new long[result.length + 2];
			for (int a = 0; a < result.length; a++) {
				for (int b = 0; b < axis.length; b++) {
					next[a + b] = Box.saturatedSum(next[a + b], Box.saturatedProduct(result[a], axis[b]));
				}
			}
			result = next;
		}
		return result;
	}
}
