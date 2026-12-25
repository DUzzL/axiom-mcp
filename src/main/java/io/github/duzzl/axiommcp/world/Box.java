package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * An axis-aligned box of block positions, inclusive on both ends. Always normalised: min &lt;= max on every axis.
 */
public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
	public Box {
		if (minX > maxX || minY > maxY || minZ > maxZ) {
			throw new IllegalArgumentException("Box min must not exceed max");
		}
	}

	/** The box spanned by two corners in any order. */
	public static Box of(int x1, int y1, int z1, int x2, int y2, int z2) {
		return new Box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2), Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
	}

	public static Box of(int[] a, int[] b) {
		return of(a[0], a[1], a[2], b[0], b[1], b[2]);
	}

	public int sizeX() {
		return maxX - minX + 1;
	}

	public int sizeY() {
		return maxY - minY + 1;
	}

	public int sizeZ() {
		return maxZ - minZ + 1;
	}

	/**
	 * Number of block positions; long because boxes may be huge before the limit check. Saturates at
	 * {@link Long#MAX_VALUE} instead of wrapping, so a limit check {@code volume() > limit} can never be bypassed.
	 */
	public long volume() {
		return saturatedProduct(saturatedProduct((long) maxX - minX + 1, (long) maxY - minY + 1), (long) maxZ - minZ + 1);
	}

	/** a * b for non-negative values, clamped to {@link Long#MAX_VALUE}. */
	public static long saturatedProduct(long a, long b) {
		long high = Math.multiplyHigh(a, b);
		long low = a * b;
		return high != 0 || low < 0 ? Long.MAX_VALUE : low;
	}

	/** a + b for non-negative values, clamped to {@link Long#MAX_VALUE}. */
	public static long saturatedSum(long a, long b) {
		long sum = a + b;
		return sum < 0 ? Long.MAX_VALUE : sum;
	}

	public boolean contains(int x, int y, int z) {
		return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
	}

	/** The overlap with another box, or null if they do not overlap. */
	public Box intersect(Box other) {
		int x0 = Math.max(minX, other.minX);
		int y0 = Math.max(minY, other.minY);
		int z0 = Math.max(minZ, other.minZ);
		int x1 = Math.min(maxX, other.maxX);
		int y1 = Math.min(maxY, other.maxY);
		int z1 = Math.min(maxZ, other.maxZ);
		return x0 > x1 || y0 > y1 || z0 > z1 ? null : new Box(x0, y0, z0, x1, y1, z1);
	}

	/**
	 * Splits the box into consecutive sub-boxes of at most {@code maxVolume} positions (slabs along x, further split
	 * along z and y when one slice is still too large). Together they cover the box exactly once.
	 */
	public java.util.List<Box> split(long maxVolume) {
		if (maxVolume < 1) {
			throw new IllegalArgumentException("maxVolume must be positive");
		}
		long slice = (long) sizeY() * sizeZ();
		int stepX = (int) Math.max(1, Math.min(sizeX(), maxVolume / slice));
		int stepZ = slice <= maxVolume ? sizeZ() : (int) Math.max(1, Math.min(sizeZ(), maxVolume / sizeY()));
		int stepY = (long) sizeY() <= maxVolume ? sizeY() : (int) maxVolume;
		java.util.List<Box> parts = new java.util.ArrayList<>();
		for (int x = minX; x <= maxX; x += stepX) {
			for (int z = minZ; z <= maxZ; z += stepZ) {
				for (int y = minY; y <= maxY; y += stepY) {
					parts.add(new Box(x, y, z, (int) Math.min(maxX, (long) x + stepX - 1), (int) Math.min(maxY, (long) y + stepY - 1),
							(int) Math.min(maxZ, (long) z + stepZ - 1)));
				}
			}
		}
		return parts;
	}

	/** {"min":[x,y,z],"max":[x,y,z]} */
	public JsonObject toJson() {
		JsonObject json = new JsonObject();
		json.add("min", point(minX, minY, minZ));
		json.add("max", point(maxX, maxY, maxZ));
		return json;
	}

	public static JsonArray point(int x, int y, int z) {
		JsonArray array = new JsonArray();
		array.add(x);
		array.add(y);
		array.add(z);
		return array;
	}

	@Override
	public String toString() {
		return "[" + minX + "," + minY + "," + minZ + "]..[" + maxX + "," + maxY + "," + maxZ + "]";
	}
}
