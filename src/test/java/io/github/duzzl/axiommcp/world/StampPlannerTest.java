package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StampPlannerTest {
	private static int[][] line(int count, int step) {
		int[][] points = new int[count][];
		for (int i = 0; i < count; i++) {
			points[i] = new int[]{i * step, 0};
		}
		return points;
	}

	@Test
	void minimumSpacingKeepsPointsInInputOrder() {
		List<StampPlanner.Choice> plan = StampPlanner.plan(line(12, 4), new double[]{1}, 7, false, 0, false, 1);
		assertEquals(List.of(0, 2, 4, 6, 8, 10), plan.stream().map(StampPlanner.Choice::point).toList());
		assertEquals(12, StampPlanner.plan(line(12, 4), new double[]{1}, 0, false, 0, false, 1).size());
		// exactly the spacing apart is allowed (strictly closer is skipped)
		assertEquals(3, StampPlanner.plan(line(3, 5), new double[]{1}, 5, false, 0, false, 1).size());
	}

	@Test
	void spacingWorksAcrossGridCells() {
		int[][] points = {{0, 0}, {-1, -1}, {6, 6}, {5, 5}, {-200, 5}};
		List<StampPlanner.Choice> plan = StampPlanner.plan(points, new double[]{1}, 4, false, 0, false, 1);
		assertEquals(List.of(0, 2, 4), plan.stream().map(StampPlanner.Choice::point).toList());
	}

	@Test
	void sameSeedGivesTheSamePlan() {
		int[][] points = line(200, 3);
		List<StampPlanner.Choice> a = StampPlanner.plan(points, new double[]{1, 2, 3}, 0, true, 0, true, 42);
		List<StampPlanner.Choice> b = StampPlanner.plan(points, new double[]{1, 2, 3}, 0, true, 0, true, 42);
		List<StampPlanner.Choice> c = StampPlanner.plan(points, new double[]{1, 2, 3}, 0, true, 0, true, 43);
		assertEquals(a, b);
		assertFalse(a.equals(c));
	}

	@Test
	void weightsDecideTheBlueprintMix() {
		List<StampPlanner.Choice> plan = StampPlanner.plan(line(4000, 1), new double[]{1, 3, 0}, 0, false, 0, false, 7);
		long[] counts = new long[3];
		plan.forEach(choice -> counts[choice.blueprint()]++);
		assertEquals(0, counts[2], "a zero weight is never picked");
		double share = counts[1] / (double) plan.size();
		assertTrue(share > 0.70 && share < 0.80, "weight 3 of 4 should be ~75% but was " + share);
	}

	@Test
	void rotationAndFlipRules() {
		List<StampPlanner.Choice> fixed = StampPlanner.plan(line(20, 2), new double[]{1}, 0, false, 3, false, 1);
		assertTrue(fixed.stream().allMatch(choice -> choice.rotations() == 3 && !choice.flipX() && !choice.flipZ()));
		List<StampPlanner.Choice> random = StampPlanner.plan(line(200, 2), new double[]{1}, 0, true, 0, true, 1);
		assertEquals(4, random.stream().map(StampPlanner.Choice::rotations).distinct().count());
		assertTrue(random.stream().anyMatch(StampPlanner.Choice::flipX));
	}

	@Test
	void oneDrawCoversExactlyTheAllowedSymmetries() {
		java.util.function.Function<StampPlanner.Choice, String> key = c -> c.rotations() + (c.flipX() ? "x" : "") + (c.flipZ() ? "z" : "");
		// yaw + flip: the 8 symmetries of a square, mirrored only along x
		java.util.Set<String> both = new java.util.HashSet<>();
		StampPlanner.plan(line(400, 2), new double[]{1}, 0, true, 0, true, 7).forEach(c -> both.add(key.apply(c)));
		assertEquals(java.util.Set.of("0", "1", "2", "3", "0x", "1x", "2x", "3x"), both);
		// yaw only: 4 turns, never mirrored
		java.util.Set<String> yaw = new java.util.HashSet<>();
		StampPlanner.plan(line(200, 2), new double[]{1}, 0, true, 0, false, 7).forEach(c -> yaw.add(key.apply(c)));
		assertEquals(java.util.Set.of("0", "1", "2", "3"), yaw);
		// flip only: the fixed turn plain or mirrored along one axis, never both
		java.util.Set<String> flip = new java.util.HashSet<>();
		StampPlanner.plan(line(200, 2), new double[]{1}, 0, false, 1, true, 7).forEach(c -> flip.add(key.apply(c)));
		assertEquals(java.util.Set.of("1", "1x", "1z"), flip);
	}

	@Test
	void invalidWeightsAreRejected() {
		assertThrows(InvalidSpecException.class, () -> StampPlanner.plan(line(1, 1), new double[]{0, 0}, 0, false, 0, false, 1));
		assertThrows(InvalidSpecException.class, () -> StampPlanner.plan(line(1, 1), new double[]{-1, 2}, 0, false, 0, false, 1));
		assertThrows(InvalidSpecException.class, () -> StampPlanner.plan(line(1, 1), new double[]{}, 0, false, 0, false, 1));
	}
}
