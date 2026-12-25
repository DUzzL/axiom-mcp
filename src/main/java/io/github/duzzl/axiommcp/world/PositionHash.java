package io.github.duzzl.axiommcp.world;

/**
 * Deterministic white noise per block position: the same seed and position always give the same value, neighbouring
 * positions are uncorrelated.
 */
public final class PositionHash {
	private PositionHash() {
	}

	/** A well mixed 64-bit hash of the position and seed. */
	public static long hash(int x, int y, int z, long seed) {
		long h = seed * 0x9E3779B97F4A7C15L;
		h ^= x * 0xC2B2AE3D27D4EB4FL;
		h = mix(h);
		h ^= y * 0x165667B19E3779F9L;
		h = mix(h);
		h ^= z * 0xD6E8FEB86659FD93L;
		return mix(h);
	}

	/** Uniform value in [0, 1). */
	public static double unit(int x, int y, int z, long seed) {
		return (hash(x, y, z, seed) >>> 11) * 0x1.0p-53;
	}

	private static long mix(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}
}
