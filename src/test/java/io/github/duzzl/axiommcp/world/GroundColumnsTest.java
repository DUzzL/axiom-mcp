package io.github.duzzl.axiommcp.world;

import io.github.duzzl.axiommcp.geometry.GroundColumns;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Column logic of extend_to_ground. */
class GroundColumnsTest {
	/** Ground: solid at y <= 60 everywhere, except column 7,7 (a hole down to y = 40) and x = 500 (not loaded). */
	private static final GroundColumns.Ground WORLD = new GroundColumns.Ground() {
		@Override
		public boolean isLoaded(int x, int z) {
			return x != 500;
		}

		@Override
		public boolean isReplaceable(int x, int y, int z) {
			if (y < -64) {
				return false;
			}
			if (x == 7 && z == 7) {
				return y > 40;
			}
			return y > 60;
		}
	};

	private static int depthOf(GroundColumns columns, int x, int z) {
		for (int i = 0; i < columns.columns(); i++) {
			if (columns.x(i) == x && columns.z(i) == z) {
				return columns.depth(i);
			}
		}
		throw new AssertionError("no column " + x + ", " + z);
	}

	@Test
	void onlyTheLowestBlockOfAColumnCountsSoHollowShapesStayHollow() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		// A hollow column: blocks at y = 64 and y = 70 with nothing between.
		GroundColumns.offer(lowest, 0, 70, 0);
		GroundColumns.offer(lowest, 0, 64, 0);
		GroundColumns.offer(lowest, 1, 66, 0);
		GroundColumns columns = new GroundColumns(lowest, -64, 3, 1000, 500);
		assertTrue(columns.scan(WORLD, 10_000));
		assertEquals(3, depthOf(columns, 0, 0), "y = 61..63 below the block at 64");
		assertEquals(5, depthOf(columns, 1, 0), "y = 61..65 below the block at 66");
		assertEquals(8, columns.added());
	}

	@Test
	void columnsReachTheGroundThroughHoles() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		GroundColumns.offer(lowest, 7, 64, 7);
		GroundColumns columns = new GroundColumns(lowest, -64, 1, 1000, 500);
		assertTrue(columns.scan(WORLD, 10_000));
		assertEquals(23, depthOf(columns, 7, 7), "y = 41..63");
	}

	@Test
	void depthIsLimitedAndTheWorldBottomStopsIt() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		GroundColumns.offer(lowest, 3, 400, 3);
		GroundColumns.offer(lowest, 4, 60, 4); // directly on the ground
		GroundColumns columns = new GroundColumns(lowest, -64, 2, 10_000, 5_000);
		assertTrue(columns.scan(WORLD, 100_000));
		assertEquals(GroundColumns.MAX_DEPTH, depthOf(columns, 3, 3));
		assertEquals(0, depthOf(columns, 4, 4));

		GroundColumns.Ground voidWorld = new GroundColumns.Ground() {
			@Override
			public boolean isLoaded(int x, int z) {
				return true;
			}

			@Override
			public boolean isReplaceable(int x, int y, int z) {
				return true;
			}
		};
		Long2IntOpenHashMap low = new Long2IntOpenHashMap();
		GroundColumns.offer(low, 0, -60, 0);
		GroundColumns bottom = new GroundColumns(low, -64, 1, 10_000, 5_000);
		assertTrue(bottom.scan(voidWorld, 1_000));
		assertEquals(4, bottom.depth(0), "y = -64..-61");
	}

	@Test
	void smallBudgetsGiveTheSameResult() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		for (int x = -20; x < 20; x++) {
			for (int z = -3; z < 9; z++) {
				GroundColumns.offer(lowest, x, 64 + Math.floorMod(x * 7 + z * 3, 11), z);
			}
		}
		GroundColumns whole = new GroundColumns(lowest, -64, lowest.size(), 1_000_000, 500_000);
		assertTrue(whole.scan(WORLD, Integer.MAX_VALUE));
		GroundColumns pieces = new GroundColumns(lowest, -64, lowest.size(), 1_000_000, 500_000);
		int calls = 0;
		while (!pieces.scan(WORLD, 7)) {
			calls++;
			assertTrue(calls < 100_000);
		}
		assertTrue(calls > 10);
		assertEquals(whole.added(), pieces.added());
		for (int i = 0; i < whole.columns(); i++) {
			assertEquals(whole.depth(i), pieces.depth(i));
			assertEquals(whole.x(i), pieces.x(i));
		}
		// Chunk by chunk: the chunk x of the columns never goes back.
		for (int i = 1; i < whole.columns(); i++) {
			assertTrue(whole.x(i) >> 4 >= whole.x(i - 1) >> 4);
		}
	}

	@Test
	void unloadedColumnIsRefusedWithItsPosition() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		GroundColumns.offer(lowest, 500, 64, 2);
		GroundColumns columns = new GroundColumns(lowest, -64, 1, 1000, 500);
		InvalidSpecException error = assertThrows(InvalidSpecException.class, () -> columns.scan(WORLD, 100));
		assertTrue(error.getMessage().contains("x=500, z=2") && error.getMessage().contains("closer"), error.getMessage());
	}

	@Test
	void growthIsCapped() {
		Long2IntOpenHashMap lowest = new Long2IntOpenHashMap();
		for (int x = 0; x < 10; x++) {
			GroundColumns.offer(lowest, x, 80, 0);
		}
		GroundColumns columns = new GroundColumns(lowest, -64, 10, 100, 50);
		InvalidSpecException error = assertThrows(InvalidSpecException.class, () -> columns.scan(WORLD, 100_000));
		assertTrue(error.getMessage().contains("limits.maxBlocksPerEdit"), error.getMessage());
	}
}
