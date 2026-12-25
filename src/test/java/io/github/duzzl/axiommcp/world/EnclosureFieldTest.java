package io.github.duzzl.axiommcp.world;

import io.github.duzzl.axiommcp.world.EnclosureField.Mode;
import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Weld and melt decisions on plain occupancy grids. */
class EnclosureFieldTest {
	private static final int N = 40;
	/** Candidates stay this far from the grid border, so every cube up to the largest strength lies inside the grid. */
	private static final int MARGIN = EnclosureField.MAX_STRENGTH;
	private static final double DEFAULT_SHARE = EnclosureField.requiredShare(EnclosureField.DEFAULT_WELD_THRESHOLD);
	private static final double MELT_SHARE = EnclosureField.requiredShare(EnclosureField.DEFAULT_MELT_THRESHOLD);

	/** Cubic test grid of side {@link #N}. */
	private static final class Grid {
		final boolean[] solid = new boolean[N * N * N];

		static int index(int x, int y, int z) {
			return (x * N + y) * N + z;
		}

		Grid fill(Cell rule) {
			for (int x = 0; x < N; x++) {
				for (int y = 0; y < N; y++) {
					for (int z = 0; z < N; z++) {
						solid[index(x, y, z)] = rule.test(x, y, z);
					}
				}
			}
			return this;
		}

		boolean[] select(Mode mode, int strength, double share, boolean[] candidates) {
			return EnclosureField.select(solid, N, N, N, candidates, mode, strength, share, null);
		}

		boolean[] select(Mode mode, int strength, double share) {
			return select(mode, strength, share, inner());
		}

		boolean[] weld() {
			return select(Mode.WELD, EnclosureField.DEFAULT_WELD_STRENGTH, DEFAULT_SHARE);
		}

		boolean[] melt() {
			return select(Mode.MELT, EnclosureField.DEFAULT_MELT_STRENGTH, MELT_SHARE);
		}
	}

	@FunctionalInterface
	private interface Cell {
		boolean test(int x, int y, int z);
	}

	/** Every position at least {@link #MARGIN} away from the grid border. */
	private static boolean[] inner() {
		return mask((x, y, z) -> x >= MARGIN && y >= MARGIN && z >= MARGIN
				&& x < N - MARGIN && y < N - MARGIN && z < N - MARGIN);
	}

	private static boolean[] mask(Cell rule) {
		boolean[] out = new boolean[N * N * N];
		for (int x = 0; x < N; x++) {
			for (int y = 0; y < N; y++) {
				for (int z = 0; z < N; z++) {
					out[Grid.index(x, y, z)] = rule.test(x, y, z);
				}
			}
		}
		return out;
	}

	private static int count(boolean[] selected) {
		int n = 0;
		for (boolean b : selected) {
			if (b) {
				n++;
			}
		}
		return n;
	}

	private static int count(boolean[] selected, IntPredicate filter) {
		int n = 0;
		for (int i = 0; i < selected.length; i++) {
			if (selected[i] && filter.test(i)) {
				n++;
			}
		}
		return n;
	}

	private static boolean at(boolean[] selected, int x, int y, int z) {
		return selected[Grid.index(x, y, z)];
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Weld outcomes

	@Test
	void weldLeavesOpenAirAlone() {
		Grid air = new Grid();
		assertEquals(0, count(air.weld()));
		// A lone block in open air is not a seam either.
		air.solid[Grid.index(20, 20, 20)] = true;
		assertEquals(0, count(air.weld()));
	}

	@Test
	void weldLeavesFlatGroundAloneAtEveryStrengthAndThreshold() {
		Grid floor = new Grid().fill((x, y, z) -> y < 20);
		Grid wall = new Grid().fill((x, y, z) -> x < 20);
		Grid slope = new Grid().fill((x, y, z) -> y < 40 - x); // a 45-degree staircase
		Grid gentle = new Grid().fill((x, y, z) -> 2 * y < 60 - x); // one up, two across
		for (int strength = 1; strength <= EnclosureField.MAX_STRENGTH; strength++) {
			for (Grid g : new Grid[]{floor, wall, slope, gentle}) {
				assertEquals(0, count(g.select(Mode.WELD, strength, EnclosureField.requiredShare(0))),
						"strength " + strength);
			}
		}
	}

	@Test
	void weldFillsAnInsideEdgeWithAFilletThickestInTheCorner() {
		// Floor below y = 20, wall below x = 20; the edge runs along z.
		Grid edge = new Grid().fill((x, y, z) -> y < 20 || x < 20);
		boolean[] filled = edge.weld();
		assertTrue(at(filled, 20, 20, 20), "the air block diagonally next to the edge is filled");
		// Fillet profile along the floor: the filled height above the floor never grows away from the wall.
		int previous = Integer.MAX_VALUE;
		int reach = 0;
		for (int x = 20; x < N - MARGIN; x++) {
			int height = 0;
			while (20 + height < N - MARGIN && at(filled, x, 20 + height, 20)) {
				height++;
			}
			assertTrue(height <= previous, "fillet thins out away from the wall at x = " + x);
			previous = height;
			if (height > 0) {
				reach = x - 20 + 1;
			}
		}
		assertTrue(reach >= 2, "fillet reaches more than one block along the floor: " + reach);
		assertTrue(reach <= EnclosureField.DEFAULT_WELD_STRENGTH, "fillet stays near the seam: " + reach);
		// The diagonal through the corner is thinner than the legs (a rounded, concave profile).
		assertFalse(at(filled, 20 + reach - 1, 20 + reach - 1, 20), "fillet is not a full square");
		// Symmetric in the two faces and uniform along the edge.
		for (int x = 20; x < 30; x++) {
			for (int y = 20; y < 30; y++) {
				assertEquals(at(filled, x, y, 20), at(filled, y, x, 20), "symmetric at " + x + ", " + y);
				assertEquals(at(filled, x, y, 20), at(filled, x, y, 25), "uniform along the edge");
			}
		}
	}

	@Test
	void weldFilletAlongAnEightHighWallReachesTwoBlocksBothWays() {
		// Floor below y = 12, a wall below x = 12 that is 8 blocks high (y 12..19); a long edge along z.
		Grid wall = new Grid().fill((x, y, z) -> y < 12 || (x < 12 && y < 20));
		boolean[] filled = wall.weld();
		int up = 0;
		while (at(filled, 12, 12 + up, 20)) {
			up++;
		}
		int out = 0;
		while (at(filled, 12 + out, 12, 20)) {
			out++;
		}
		assertEquals(3, up, "blocks up the wall");
		assertEquals(3, out, "blocks out along the floor");
		assertFalse(at(filled, 12, 20, 20), "the top of the wall is not a seam");
	}

	@Test
	void weldFillsAOneBlockCrack() {
		// Two thick walls with a one-block slot between them at x = 20, over a floor.
		Grid crack = new Grid().fill((x, y, z) -> x != 20 || y < 12);
		boolean[] filled = crack.weld();
		for (int y = 12; y < N - MARGIN; y++) {
			assertTrue(at(filled, 20, y, 20), "crack filled at y = " + y);
		}
		// A one-block gap between two thin (one-block) walls standing in open air is filled too.
		Grid thin = new Grid().fill((x, y, z) -> x == 19 || x == 21);
		assertTrue(at(thin.weld(), 20, 20, 20));
	}

	@Test
	void weldOnlyAdds() {
		Grid random = randomGrid(1);
		for (int strength = 1; strength <= EnclosureField.MAX_STRENGTH; strength++) {
			boolean[] filled = random.select(Mode.WELD, strength, EnclosureField.requiredShare(0));
			assertEquals(0, count(filled, i -> random.solid[i]), "weld never selects a solid position");
		}
	}

	@Test
	void weldWithReplaceSolidAlsoSelectsEnclosedSolidsOnly() {
		Grid edge = new Grid().fill((x, y, z) -> y < 20 || x < 20);
		Grid random = randomGrid(19);
		for (Grid g : new Grid[]{edge, random}) {
			for (int strength = 1; strength <= EnclosureField.MAX_STRENGTH; strength++) {
				boolean[] plain = g.select(Mode.WELD, strength, DEFAULT_SHARE);
				boolean[] withSolid = EnclosureField.select(g.solid, N, N, N, inner(), Mode.WELD, true, strength,
						DEFAULT_SHARE, null);
				assertSubset(plain, withSolid, "replace_solid only adds solid positions");
				for (int i = 0; i < plain.length; i++) {
					if (withSolid[i] != plain[i]) {
						assertTrue(g.solid[i], "the extra positions are solid");
					}
				}
			}
		}
		boolean[] seam = EnclosureField.select(edge.solid, N, N, N, inner(), Mode.WELD, true,
				EnclosureField.DEFAULT_WELD_STRENGTH, DEFAULT_SHARE, null);
		assertTrue(at(seam, 19, 19, 20), "the solid corner block under the seam qualifies");
		assertTrue(at(seam, 20, 19, 20) && at(seam, 19, 20, 20), "the faces next to the edge qualify");
		// A lone block in open air is not enclosed, so it is never repainted.
		Grid lone = new Grid();
		lone.solid[Grid.index(20, 20, 20)] = true;
		assertEquals(0, count(EnclosureField.select(lone.solid, N, N, N, inner(), Mode.WELD, true, 8,
				EnclosureField.requiredShare(0), null)));
		// Melt ignores the flag.
		assertEquals(java.util.Arrays.toString(random.select(Mode.MELT, 4, DEFAULT_SHARE)),
				java.util.Arrays.toString(EnclosureField.select(random.solid, N, N, N, inner(), Mode.MELT, true, 4,
						DEFAULT_SHARE, null)));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Melt outcomes

	@Test
	void meltLeavesSolidInteriorsAndFlatSurfacesAlone() {
		Grid solid = new Grid().fill((x, y, z) -> true);
		Grid floor = new Grid().fill((x, y, z) -> y < 20);
		Grid slope = new Grid().fill((x, y, z) -> y < 40 - x);
		for (int strength = 1; strength <= EnclosureField.MAX_STRENGTH; strength++) {
			double share = EnclosureField.requiredShare(0);
			assertEquals(0, count(solid.select(Mode.MELT, strength, share)));
			assertEquals(0, count(floor.select(Mode.MELT, strength, share)), "flat floor, strength " + strength);
			assertEquals(0, count(slope.select(Mode.MELT, strength, share)), "45-degree slope, strength " + strength);
		}
	}

	@Test
	void meltRoundsAnOutsideEdge() {
		// A large block: solid where x < 20 and y < 20; its top outside edge runs along z at x = 19, y = 19.
		Grid block = new Grid().fill((x, y, z) -> x < 20 && y < 20);
		boolean[] removed = block.melt();
		assertTrue(at(removed, 19, 19, 20), "edge block removed");
		assertFalse(at(removed, 10, 10, 20), "the inside stays");
		assertFalse(at(removed, 12, 19, 20), "the top face away from the edge stays");
		// The rounding is deepest at the edge.
		int previous = Integer.MAX_VALUE;
		for (int x = 19; x >= MARGIN; x--) {
			int depth = 0;
			while (19 - depth >= MARGIN && at(removed, x, 19 - depth, 20)) {
				depth++;
			}
			assertTrue(depth <= previous, "rounding thins out away from the edge at x = " + x);
			previous = depth;
		}
	}

	/** Solid blocks a cube of side {@code size} standing on a flat floor loses to melt at the defaults. */
	private static int meltLossOfCube(int size) {
		int lo = 12;
		int hi = lo + size; // exclusive
		Grid cube = new Grid().fill((x, y, z) -> y < lo || (x >= lo && x < hi && y < hi && z >= lo && z < hi));
		// Target: a box one block larger than the cube on every side (it includes a layer of the floor).
		boolean[] target = mask((x, y, z) -> x >= lo - 1 && x <= hi && y >= lo - 1 && y <= hi && z >= lo - 1 && z <= hi);
		boolean[] removed = cube.select(Mode.MELT, EnclosureField.DEFAULT_MELT_STRENGTH, MELT_SHARE, target);
		assertEquals(0, count(removed, i -> (i / N) % N < lo), "the floor stays");
		return count(removed);
	}

	@Test
	void meltAtTheDefaultsOnlyChamfersTheEdgesOfCubes() {
		// Measured: 6-cube loses 32 of 216 (85 % kept), 10-cube 64 of 1000 (94 % kept), 4-cube 16 of 64.
		int six = meltLossOfCube(6);
		int ten = meltLossOfCube(10);
		int four = meltLossOfCube(4);
		assertTrue(six > 0 && six <= 216 * 0.2, "6-cube keeps at least 80 %: lost " + six);
		assertTrue(ten > 0 && ten <= 1000 * 0.1, "10-cube keeps at least 90 %: lost " + ten);
		assertTrue(four > 0 && four <= 64 / 2, "4-cube keeps at least half: lost " + four);
		// The loss is the edge chamfer: the top edges of the 10-cube go, the middle of its top face stays.
		Grid cube = new Grid().fill((x, y, z) -> y < 12 || (x >= 12 && x < 22 && y < 22 && z >= 12 && z < 22));
		boolean[] removed = cube.melt();
		assertTrue(at(removed, 12, 21, 17) && at(removed, 21, 21, 17), "top edges chamfered");
		assertTrue(at(removed, 12, 21, 12), "top corner removed");
		assertFalse(at(removed, 13, 21, 17), "one block in from the edge stays");
		assertFalse(at(removed, 17, 21, 17), "top face stays");
		assertFalse(at(removed, 12, 12, 12), "the foot of a vertical edge stays (it meets the floor)");
	}

	@Test
	void meltRemovesTheTopOfAThinSpire() {
		// Flat floor below y = 20 and a one-block pillar of height 3 on it.
		Grid spire = new Grid().fill((x, y, z) -> y < 20 || (x == 20 && z == 20 && y < 23));
		boolean[] removed = spire.melt();
		assertTrue(at(removed, 20, 22, 20), "top of the spire removed");
		assertEquals(0, count(removed, i -> (i / N) % N < 20), "the floor stays");
	}

	@Test
	void meltOnlyRemoves() {
		Grid random = randomGrid(2);
		for (int strength = 1; strength <= EnclosureField.MAX_STRENGTH; strength++) {
			boolean[] removed = random.select(Mode.MELT, strength, EnclosureField.requiredShare(0));
			assertEquals(0, count(removed, i -> !random.solid[i]), "melt never selects an empty position");
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Shared properties

	@Test
	void monotonicInStrengthAndThreshold() {
		double[] thresholds = {0, 0.1, 0.2, 0.35, 0.5, 0.75, 1};
		for (long seed = 3; seed < 6; seed++) {
			Grid random = randomGrid(seed);
			for (int variant = 0; variant < 3; variant++) {
				Mode mode = variant == 2 ? Mode.MELT : Mode.WELD;
				boolean weldSolid = variant == 1;
				boolean[][][] results = new boolean[EnclosureField.MAX_STRENGTH + 1][thresholds.length][];
				for (int s = 1; s <= EnclosureField.MAX_STRENGTH; s++) {
					for (int t = 0; t < thresholds.length; t++) {
						results[s][t] = EnclosureField.select(random.solid, N, N, N, inner(), mode, weldSolid, s,
								EnclosureField.requiredShare(thresholds[t]), null);
					}
				}
				for (int s = 1; s <= EnclosureField.MAX_STRENGTH; s++) {
					for (int t = 0; t < thresholds.length; t++) {
						if (s > 1) {
							assertSubset(results[s - 1][t], results[s][t], mode + (weldSolid ? " with solids" : "") + ": strength " + (s - 1) + " -> " + s);
						}
						if (t > 0) {
							assertSubset(results[s][t], results[s][t - 1],
									mode + (weldSolid ? " with solids" : "") + ": threshold " + thresholds[t] + " -> " + thresholds[t - 1]);
						}
					}
				}
				assertTrue(count(results[EnclosureField.MAX_STRENGTH][0]) > count(results[1][thresholds.length - 1]),
						mode + (weldSolid ? " with solids" : "") + ": the parameters make a difference");
			}
		}
	}

	@Test
	void nothingOutsideTheTarget() {
		Grid edge = new Grid().fill((x, y, z) -> y < 20 || x < 20);
		Grid block = new Grid().fill((x, y, z) -> x < 20 && y < 20);
		Grid random = randomGrid(7);
		// A target that covers only part of the seams, strictly inside the grid.
		boolean[] target = mask((x, y, z) -> x >= 18 && x <= 22 && y >= 18 && y <= 22 && z >= 15 && z <= 17);
		for (Grid g : new Grid[]{edge, block, random}) {
			for (Mode mode : Mode.values()) {
				boolean[] selected = g.select(mode, EnclosureField.MAX_STRENGTH, EnclosureField.requiredShare(0), target);
				assertSubset(selected, target, mode + ": selected outside the target");
			}
			boolean[] withSolid = EnclosureField.select(g.solid, N, N, N, target, Mode.WELD, true,
					EnclosureField.MAX_STRENGTH, EnclosureField.requiredShare(0), null);
			assertSubset(withSolid, target, "weld with replace_solid: selected outside the target");
		}
		assertTrue(count(edge.select(Mode.WELD, 4, DEFAULT_SHARE, target)) > 0);
		assertTrue(count(block.select(Mode.MELT, EnclosureField.DEFAULT_MELT_STRENGTH, MELT_SHARE, target)) > 0);
	}

	@Test
	void deterministic() {
		Grid random = randomGrid(11);
		for (Mode mode : Mode.values()) {
			boolean[] a = random.select(mode, 5, DEFAULT_SHARE);
			boolean[] b = random.select(mode, 5, DEFAULT_SHARE);
			assertEquals(java.util.Arrays.toString(a), java.util.Arrays.toString(b));
		}
	}

	@Test
	void checkpointCanCancel() {
		Grid random = randomGrid(13);
		RuntimeException stop = new RuntimeException("stop");
		RuntimeException thrown = assertThrows(RuntimeException.class, () -> EnclosureField.select(random.solid,
				N, N, N, inner(), Mode.WELD, 8, DEFAULT_SHARE, () -> {
					throw stop;
				}));
		assertEquals(stop, thrown);
	}

	@Test
	void largestTargetIsFast() {
		// Performance check: 40^3 candidates, strength 8 (grid 56^3).
		int size = 56;
		boolean[] solid = new boolean[size * size * size];
		boolean[] candidates = new boolean[solid.length];
		Random random = new Random(17);
		for (int i = 0; i < solid.length; i++) {
			solid[i] = random.nextInt(3) == 0;
			int x = i / (size * size);
			int y = (i / size) % size;
			int z = i % size;
			candidates[i] = x >= 8 && y >= 8 && z >= 8 && x < 48 && y < 48 && z < 48;
		}
		long start = System.nanoTime();
		for (Mode mode : Mode.values()) {
			EnclosureField.select(solid, size, size, size, candidates, mode, 8, EnclosureField.requiredShare(1), null);
		}
		long millis = (System.nanoTime() - start) / 1_000_000;
		assertTrue(millis < 2000, "took " + millis + " ms");
	}

	@Test
	void requiredShareRange() {
		assertEquals(0.5, EnclosureField.requiredShare(0), 1e-12);
		assertEquals(0.75, EnclosureField.requiredShare(1), 1e-12);
		assertEquals(0.5, EnclosureField.requiredShare(-3), 1e-12);
		assertEquals(0.75, EnclosureField.requiredShare(9), 1e-12);
	}

	private static Grid randomGrid(long seed) {
		Random random = new Random(seed);
		// Blobby terrain: a noisy height field plus scattered blocks and holes.
		int[] height = new int[N * N];
		for (int i = 0; i < height.length; i++) {
			height[i] = 14 + random.nextInt(12);
		}
		Grid g = new Grid();
		for (int x = 0; x < N; x++) {
			for (int y = 0; y < N; y++) {
				for (int z = 0; z < N; z++) {
					boolean ground = y < height[x * N + z];
					int roll = random.nextInt(10);
					g.solid[Grid.index(x, y, z)] = ground ? roll != 0 : roll == 0;
				}
			}
		}
		return g;
	}

	private static void assertSubset(boolean[] small, boolean[] large, String message) {
		for (int i = 0; i < small.length; i++) {
			if (small[i] && !large[i]) {
				throw new AssertionError(message + " (index " + i + ")");
			}
		}
	}
}
