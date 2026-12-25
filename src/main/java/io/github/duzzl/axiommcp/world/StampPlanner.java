package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Decides what the stamp tool places where: the minimum spacing between points, which blueprint (by weight) and
 * which rotation and flip each point gets. Deterministic for a seed.
 */
public final class StampPlanner {
	private StampPlanner() {
	}

	/**
	 * @param point     index into the input points
	 * @param blueprint index into the weights
	 * @param rotations quarter turns around y, 0..3 (Axiom's counter-clockwise count)
	 */
	public record Choice(int point, int blueprint, int rotations, boolean flipX, boolean flipZ) {
	}

	/**
	 * @param points       x and z of each point (the height does not matter for spacing)
	 * @param weights      one weight per blueprint, at least one positive
	 * @param minSpacing   points closer than this (horizontal distance) to an already accepted point are skipped; 0 = off
	 * @param randomYaw    random quarter turn per point, else {@code fixedRotations}
	 * @param randomFlip   random mirroring per point
	 * @return one choice per accepted point, in input order
	 */
	public static List<Choice> plan(int[][] points, double[] weights, double minSpacing, boolean randomYaw, int fixedRotations,
									boolean randomFlip, long seed) {
		double total = 0;
		for (double weight : weights) {
			if (weight < 0 || Double.isNaN(weight)) {
				throw new InvalidSpecException("blueprint weights must be 0 or more");
			}
			total += weight;
		}
		if (weights.length == 0 || total <= 0) {
			throw new InvalidSpecException("at least one blueprint needs a weight above 0");
		}
		List<Choice> choices = new ArrayList<>();
		Map<Long, List<int[]>> grid = new HashMap<>();
		double cell = Math.max(1, minSpacing);
		SplittableRandom random = new SplittableRandom(seed);
		for (int i = 0; i < points.length; i++) {
			int x = points[i][0];
			int z = points[i][1];
			if (minSpacing > 0 && !free(grid, cell, minSpacing, x, z)) {
				continue;
			}
			if (minSpacing > 0) {
				grid.computeIfAbsent(key(Math.floorDiv(x, (long) cell), Math.floorDiv(z, (long) cell)), k -> new ArrayList<>()).add(new int[]{x, z});
			}
			double pick = random.nextDouble() * total;
			int blueprint = weights.length - 1;
			double running = 0;
			for (int b = 0; b < weights.length; b++) {
				running += weights[b];
				if (pick < running && weights[b] > 0) {
					blueprint = b;
					break;
				}
			}
			while (weights[blueprint] <= 0) {
				blueprint--;
			}
			choices.add(symmetry(random, i, blueprint, randomYaw, fixedRotations, randomFlip));
		}
		return choices;
	}

	/**
	 * Own rule, one random draw per point: with random yaw and random flip, one of the 8 horizontal symmetries of a
	 * square (4 quarter turns, each plain or mirrored along x); random yaw alone, one of the 4 quarter turns; random flip
	 * alone, the fixed turn plain, mirrored along x or mirrored along z (mirroring both axes would only be a half turn).
	 */
	static Choice symmetry(SplittableRandom random, int point, int blueprint, boolean randomYaw, int fixedRotations, boolean randomFlip) {
		if (randomYaw && randomFlip) {
			int draw = random.nextInt(8);
			return new Choice(point, blueprint, draw & 3, draw >= 4, false);
		}
		if (randomYaw) {
			return new Choice(point, blueprint, random.nextInt(4), false, false);
		}
		if (randomFlip) {
			int draw = random.nextInt(3);
			return new Choice(point, blueprint, fixedRotations, draw == 1, draw == 2);
		}
		return new Choice(point, blueprint, fixedRotations, false, false);
	}

	private static boolean free(Map<Long, List<int[]>> grid, double cell, double minSpacing, int x, int z) {
		long cx = Math.floorDiv(x, (long) cell);
		long cz = Math.floorDiv(z, (long) cell);
		double limit = minSpacing * minSpacing;
		for (long dx = -1; dx <= 1; dx++) {
			for (long dz = -1; dz <= 1; dz++) {
				List<int[]> others = grid.get(key(cx + dx, cz + dz));
				if (others == null) {
					continue;
				}
				for (int[] other : others) {
					double ox = other[0] - x;
					double oz = other[1] - z;
					if (ox * ox + oz * oz < limit) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static long key(long cx, long cz) {
		return (cx << 32) ^ (cz & 0xFFFFFFFFL);
	}
}
