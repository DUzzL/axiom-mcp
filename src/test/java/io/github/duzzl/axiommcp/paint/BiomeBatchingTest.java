package io.github.duzzl.axiommcp.paint;

import io.github.duzzl.axiommcp.world.Box;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** set_biome/paint_biome work in bounded client tasks. */
class BiomeBatchingTest {
	@Test
	void tilesCoverEveryColumnOnceAndStayWithinTheBudget() {
		Box[] boxes = {
			new Box(-37, 10, 5, 90, 10, 300), // flat
			new Box(0, -64, 0, 63, 319, 63), // full world height
			new Box(5, 5, 5, 5, 5, 5), // one block
			new Box(-1000, 60, -3, 1000, 70, 3), // long and thin
		};
		for (Box box : boxes) {
			for (long perColumn : new long[]{box.sizeY(), 384, 4064}) {
				List<Box> tiles = ColumnTiles.of(box, perColumn, 65_536);
				Set<Long> seen = new HashSet<>();
				for (Box tile : tiles) {
					assertEquals(box.minY(), tile.minY());
					assertEquals(box.maxY(), tile.maxY());
					long columns = (long) tile.sizeX() * tile.sizeZ();
					assertTrue(columns == 1 || columns * perColumn <= 65_536, "tile " + tile + " has " + columns + " columns of " + perColumn);
					for (int x = tile.minX(); x <= tile.maxX(); x++) {
						for (int z = tile.minZ(); z <= tile.maxZ(); z++) {
							assertTrue(box.contains(x, box.minY(), z));
							assertTrue(seen.add(((long) x << 32) ^ (z & 0xFFFFFFFFL)), "column " + x + "," + z + " in two tiles");
						}
					}
				}
				assertEquals((long) box.sizeX() * box.sizeZ(), seen.size(), "every column covered for " + box);
			}
		}
	}

	/** The test before the per-segment boxes: every segment, every position. */
	private static boolean bruteForce(List<int[]> points, double radius, int x, int y, int z) {
		if (points.size() == 1) {
			return PointsStroke.segmentDistanceSquared(x, y, z, points.get(0), points.get(0)) <= radius * radius;
		}
		for (int i = 0; i + 1 < points.size(); i++) {
			if (PointsStroke.segmentDistanceSquared(x, y, z, points.get(i), points.get(i + 1)) <= radius * radius) {
				return true;
			}
		}
		return false;
	}

	@Test
	void strokeContainsMatchesTheBruteForceTest() {
		Random random = new Random(11);
		for (int round = 0; round < 20; round++) {
			List<int[]> points = new ArrayList<>();
			int count = 1 + random.nextInt(12);
			int x = 0, y = 64, z = 0;
			for (int i = 0; i < count; i++) {
				points.add(new int[]{x, y, z});
				x += random.nextInt(21) - 10;
				y += random.nextInt(7) - 3;
				z += random.nextInt(21) - 10;
			}
			double radius = random.nextInt(9) + random.nextDouble();
			PointsStroke stroke = new PointsStroke(points, radius);
			Box bounds = stroke.bounds();
			for (int px = bounds.minX() - 1; px <= bounds.maxX() + 1; px++) {
				for (int py = bounds.minY() - 1; py <= bounds.maxY() + 1; py++) {
					for (int pz = bounds.minZ() - 1; pz <= bounds.maxZ() + 1; pz++) {
						assertEquals(bruteForce(points, radius, px, py, pz), stroke.contains(px, py, pz));
					}
				}
			}
			// A tile restriction agrees inside its tile.
			for (Box tile : ColumnTiles.of(bounds, bounds.sizeY(), 300)) {
				PointsStroke local = stroke.restrictedTo(tile);
				for (int px = tile.minX(); px <= tile.maxX(); px++) {
					for (int py = tile.minY(); py <= tile.maxY(); py++) {
						for (int pz = tile.minZ(); pz <= tile.maxZ(); pz++) {
							assertEquals(stroke.contains(px, py, pz), local.contains(px, py, pz));
						}
					}
				}
			}
		}
	}

	@Test
	void aTileOfALongStrokeMeasuresOnlyNearbySegments() {
		// Large stroke: 256 points, radius 30 (about 3.3 million positions in the bounding box).
		List<int[]> points = new ArrayList<>();
		for (int i = 0; i < PointsStroke.MAX_POINTS; i++) {
			points.add(new int[]{i * 4, 64 + (i % 5), (i * 7) % 40});
		}
		PointsStroke stroke = new PointsStroke(points, 30);
		assertEquals(255, stroke.segmentCount());
		Box bounds = stroke.bounds();
		long perColumn = bounds.sizeY();
		long work = 0;
		for (Box tile : ColumnTiles.of(bounds, perColumn, 65_536)) {
			PointsStroke local = stroke.restrictedTo(tile);
			assertTrue(local.segmentCount() <= 40, "tile " + tile + " keeps " + local.segmentCount() + " segments");
			work += tile.volume() * Math.max(1, local.segmentCount());
		}
		// Before: every position against all 255 segments.
		assertTrue(work * 8 < bounds.volume() * 255, "segment tests " + work + " vs " + bounds.volume() * 255);
	}
}
