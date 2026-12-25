package io.github.duzzl.axiommcp.vision;

/**
 * Top-down sample of the world: column (ix, iz) covers world x = minX + ix*step, z = minZ + iz*step.
 * Arrays are row-major ({@code iz * width + ix}). Unloaded columns have {@code loaded[i] == false}.
 *
 * @param colors     surface block colors as 0xRRGGBB
 * @param waterDepth contiguous water depth in blocks at each column (0 = not water)
 */
public record MapGrid(int minX, int minZ, int step, int width, int height,
					  int[] heights, int[] colors, int[] waterDepth, boolean[] loaded) {
	/** Exclusive eastern world X edge covered by the map ({@code minX + width * step}). */
	public int maxXExclusive() {
		return minX + width * step;
	}

	/** Exclusive southern world Z edge covered by the map ({@code minZ + height * step}). */
	public int maxZExclusive() {
		return minZ + height * step;
	}

	/** Inclusive easternmost block X covered by the map ({@code maxXExclusive() - 1}). */
	public int maxXInclusive() {
		return maxXExclusive() - 1;
	}

	/** Inclusive southernmost block Z covered by the map ({@code maxZExclusive() - 1}). */
	public int maxZInclusive() {
		return maxZExclusive() - 1;
	}

	public int index(int ix, int iz) {
		return iz * width + ix;
	}

	public double loadedFraction() {
		int count = 0;
		for (boolean value : loaded) {
			if (value) {
				count++;
			}
		}
		return loaded.length == 0 ? 0.0 : (double) count / loaded.length;
	}

	/** Computes the minimum step >= 1 so that neither axis exceeds {@code maxColumns}. */
	public static int autoStep(int minX, int minZ, int maxX, int maxZ, int maxColumns) {
		long spanX = (long) maxX - minX + 1;
		long spanZ = (long) maxZ - minZ + 1;
		long maxSpan = Math.max(spanX, spanZ);
		return Math.max(1, (int) Math.ceil(maxSpan / (double) maxColumns));
	}
}
