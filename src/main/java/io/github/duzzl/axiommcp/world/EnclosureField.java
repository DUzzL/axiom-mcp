package io.github.duzzl.axiommcp.world;

/**
 * Decision core of {@code weld} and {@code melt}, on a plain occupancy grid (no Minecraft types).
 *
 * <p><b>Enclosure.</b> For a position p and a radius r, look at the cube of side {@code 2r+1} centred on p, without p
 * itself. Weld measures the share of solid cells in it, melt the share of empty cells (cells outside the grid count as
 * empty). Because the cube is point-symmetric, any flat surface through p (a lattice half-space that does not contain p)
 * gives a share of at most 0.5, so a required share above 0.5 never touches flat ground or flat walls at any angle.
 * Some reference values for weld (melt mirrors them for solid cells): the air block diagonally in an inside edge
 * scores 0.58 (r=1) to 0.72 (r=8), a one-block crack between thick walls 0.69 to 0.94, an inside corner of three faces
 * 0.73 and more.
 *
 * <p><b>Multi-scale union.</b> A candidate is selected when its share exceeds the required share for <em>any</em> radius
 * {@code 1..strength}. A single radius would not be monotone in strength (a crack between thin walls looks enclosed up
 * close and open from afar); the union is, and it lets one call both seal narrow cracks and round wide seams. Larger
 * radii reach further from the seam, so the fillet (or the rounding) grows with strength.
 *
 * <p><b>Cost.</b> One summed-volume table over the grid makes every cube count eight lookups, so a call costs
 * O(grid + candidates x strength), independent of the cube volume.
 *
 * <p>The grid is indexed {@code (x * sizeY + y) * sizeZ + z}. Decisions read only the input grid (no cascading), so the
 * result does not depend on visiting order.
 */
public final class EnclosureField {
	/** Largest supported strength (cube radius). */
	public static final int MAX_STRENGTH = 8;
	/** Default strength of weld: a fillet along a tall inside edge reaches three blocks up the wall and out. */
	public static final int DEFAULT_WELD_STRENGTH = 4;
	/** Default normalised threshold of weld (required share 0.55). */
	public static final double DEFAULT_WELD_THRESHOLD = 0.2;
	/**
	 * Default strength of melt. Melt is gentler by default than weld: large radii see a small solid object (a cube a few
	 * blocks wide) as exposed as a whole, so strength 2 keeps the default to a one-block chamfer of outside edges and
	 * corners, while spikes and one-block pillars still go.
	 */
	public static final int DEFAULT_MELT_STRENGTH = 2;
	/** Default normalised threshold of melt (required share 0.625; a long straight outside edge scores 0.645 at r=2). */
	public static final double DEFAULT_MELT_THRESHOLD = 0.5;
	/** Candidates processed between two cancellation checks. */
	private static final int CHECK_EVERY = 4096;

	private EnclosureField() {
	}

	/** Which way the rule works. */
	public enum Mode {
		/** Non-solid candidates enclosed by solid cells are selected (to be filled). */
		WELD,
		/** Solid candidates exposed to empty cells are selected (to be removed). */
		MELT
	}

	/**
	 * Maps the tool's normalised {@code threshold} (0..1) to the share of the cube that must be solid (weld) or empty
	 * (melt): {@code 0.5 + 0.25 * threshold}, so 0 fills/removes everything more enclosed/exposed than a flat surface
	 * and 1 only deep notches (weld) or thin spikes (melt).
	 */
	public static double requiredShare(double threshold) {
		double t = Math.max(0.0, Math.min(1.0, threshold));
		return 0.5 + 0.25 * t;
	}

	/**
	 * Selects the candidates the rule changes.
	 *
	 * @param solid      occupancy grid, {@code sizeX * sizeY * sizeZ} entries
	 * @param candidates positions that may change (same indexing); only these can be selected
	 * @param mode       weld (select non-solid candidates) or melt (select solid candidates)
	 * @param strength   largest cube radius, 1..{@link #MAX_STRENGTH}
	 * @param share      required share, see {@link #requiredShare}; selected when the measured share is greater
	 * @param checkpoint called regularly (cancellation); may throw; may be null
	 * @return a new array marking the selected positions
	 */
	public static boolean[] select(boolean[] solid, int sizeX, int sizeY, int sizeZ, boolean[] candidates, Mode mode,
								   int strength, double share, Runnable checkpoint) {
		return select(solid, sizeX, sizeY, sizeZ, candidates, mode, false, strength, share, checkpoint);
	}

	/**
	 * Like {@link #select(boolean[], int, int, int, boolean[], Mode, int, double, Runnable)}; with {@code weldSolid}
	 * (weld only) solid candidates are tested by the same rule too (their own cell left out of the count), so a solid
	 * position that is as enclosed as a filled one is selected. On solid ground that includes the blocks under and
	 * behind a seam, so the caller can repaint the seam area. Ignored in melt mode.
	 */
	public static boolean[] select(boolean[] solid, int sizeX, int sizeY, int sizeZ, boolean[] candidates, Mode mode,
								   boolean weldSolid, int strength, double share, Runnable checkpoint) {
		long volume = (long) sizeX * sizeY * sizeZ;
		if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0 || solid.length != volume || candidates.length != volume) {
			throw new IllegalArgumentException("grid arrays do not match the size " + sizeX + "x" + sizeY + "x" + sizeZ);
		}
		if (strength < 1 || strength > MAX_STRENGTH) {
			throw new IllegalArgumentException("strength must be 1.." + MAX_STRENGTH + ": " + strength);
		}
		int[] table = summedVolume(solid, sizeX, sizeY, sizeZ, checkpoint);
		boolean[] selected = new boolean[solid.length];
		boolean wantSolidCentre = mode == Mode.MELT;
		boolean testSolidToo = weldSolid && mode == Mode.WELD;
		// Minimum count (of solid cells for weld, empty cells for melt) per radius, excluding the centre.
		int[] needed = new int[strength + 1];
		int[] cubeVolume = new int[strength + 1];
		for (int r = 1; r <= strength; r++) {
			int side = 2 * r + 1;
			cubeVolume[r] = side * side * side;
			// count / (volume - 1) > share  <=>  count > share * (volume - 1)
			needed[r] = (int) Math.floor(share * (cubeVolume[r] - 1)) + 1;
		}
		int sinceCheck = 0;
		for (int x = 0; x < sizeX; x++) {
			for (int y = 0; y < sizeY; y++) {
				int row = (x * sizeY + y) * sizeZ;
				for (int z = 0; z < sizeZ; z++) {
					int index = row + z;
					if (!candidates[index] || (solid[index] != wantSolidCentre && !(testSolidToo && solid[index]))) {
						continue;
					}
					if (checkpoint != null && ++sinceCheck >= CHECK_EVERY) {
						sinceCheck = 0;
						checkpoint.run();
					}
					for (int r = 1; r <= strength; r++) {
						int solidInCube = boxSum(table, sizeX, sizeY, sizeZ, x - r, y - r, z - r, x + r, y + r, z + r);
						int count = mode == Mode.WELD
								? solidInCube - (solid[index] ? 1 : 0) // solid cells other than the centre
								: cubeVolume[r] - solidInCube; // centre is solid, so it is not among the empty cells
						if (count >= needed[r]) {
							selected[index] = true;
							break;
						}
					}
				}
			}
		}
		return selected;
	}

	/** Inclusive prefix sums with a zero border: entry (x+1, y+1, z+1) counts solid cells in [0..x]x[0..y]x[0..z]. */
	private static int[] summedVolume(boolean[] solid, int sizeX, int sizeY, int sizeZ, Runnable checkpoint) {
		int ty = sizeY + 1;
		int tz = sizeZ + 1;
		int[] table = new int[(sizeX + 1) * ty * tz];
		for (int x = 1; x <= sizeX; x++) {
			if (checkpoint != null) {
				checkpoint.run();
			}
			for (int y = 1; y <= sizeY; y++) {
				int src = ((x - 1) * sizeY + (y - 1)) * sizeZ;
				int base = (x * ty + y) * tz;
				int baseX = ((x - 1) * ty + y) * tz;
				int baseY = (x * ty + y - 1) * tz;
				int baseXY = ((x - 1) * ty + y - 1) * tz;
				for (int z = 1; z <= sizeZ; z++) {
					int v = solid[src + z - 1] ? 1 : 0;
					table[base + z] = v
							+ table[baseX + z] + table[baseY + z] + table[base + z - 1]
							- table[baseXY + z] - table[baseX + z - 1] - table[baseY + z - 1]
							+ table[baseXY + z - 1];
				}
			}
		}
		return table;
	}

	/** Solid cells in the inclusive box, clipped to the grid (cells outside count as empty). */
	private static int boxSum(int[] table, int sizeX, int sizeY, int sizeZ,
							  int x0, int y0, int z0, int x1, int y1, int z1) {
		x0 = Math.max(x0, 0);
		y0 = Math.max(y0, 0);
		z0 = Math.max(z0, 0);
		x1 = Math.min(x1, sizeX - 1);
		y1 = Math.min(y1, sizeY - 1);
		z1 = Math.min(z1, sizeZ - 1);
		if (x0 > x1 || y0 > y1 || z0 > z1) {
			return 0;
		}
		int ty = sizeY + 1;
		int tz = sizeZ + 1;
		// Table coordinates: high corner (x1+1, y1+1, z1+1), low corner (x0, y0, z0).
		int hx = (x1 + 1) * ty;
		int lx = x0 * ty;
		int hy = y1 + 1;
		int ly = y0;
		int hz = z1 + 1;
		int lz = z0;
		return table[(hx + hy) * tz + hz]
				- table[(lx + hy) * tz + hz] - table[(hx + ly) * tz + hz] - table[(hx + hy) * tz + lz]
				+ table[(lx + ly) * tz + hz] + table[(lx + hy) * tz + lz] + table[(hx + ly) * tz + lz]
				- table[(lx + ly) * tz + lz];
	}
}
