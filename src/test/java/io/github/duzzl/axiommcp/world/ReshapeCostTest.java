package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReshapeCostTest {
	@Test
	void boxOpenFacesClassifyInteriorFacesEdgesCorners() {
		// 4x4x4: 8 interior, 24 face centres, 24 edge positions, 8 corners
		assertArrayEquals(new long[]{8, 24, 24, 8, 0, 0, 0}, ReshapeCost.boxOpenFaces(4, 4, 4));
		// a single block has all six faces open
		assertArrayEquals(new long[]{0, 0, 0, 0, 0, 0, 1}, ReshapeCost.boxOpenFaces(1, 1, 1));
		// a 3x1x3 slab: every position is open at top and bottom
		long[] slab = ReshapeCost.boxOpenFaces(3, 1, 3);
		assertEquals(9, java.util.Arrays.stream(slab).sum());
		assertEquals(1, slab[2]);
		assertEquals(4, slab[3]);
		assertEquals(4, slab[4]);
	}

	@Test
	void countsAddUpToTheVolume() {
		long[] counts = ReshapeCost.boxOpenFaces(7, 2, 13);
		assertEquals(7L * 2 * 13, java.util.Arrays.stream(counts).sum());
	}

	@Test
	void solidBoxesPassScatteredSelectionsAreRefused() {
		// A 158^3 box (about maxReadVolume) expanded by the maximum amount stays within the budget.
		long box = ReshapeCost.estimate(ReshapeCost.boxOpenFaces(158, 158, 158), 64);
		assertTrue(box < ReshapeCost.MAX_WORK, "box: " + box);
		// 30,000 lone leaves expanded by 16 is refused; 1,000 of them pass.
		long[] lone = new long[7];
		lone[6] = 30_000;
		assertTrue(ReshapeCost.estimate(lone, 16) > ReshapeCost.MAX_WORK);
		lone[6] = 1_000;
		assertTrue(ReshapeCost.estimate(lone, 16) < ReshapeCost.MAX_WORK);
		assertEquals(0, ReshapeCost.estimate(new long[]{1_000_000, 0, 0, 0, 0, 0, 0}, 64));
	}

	@Test
	void estimateSaturates() {
		long[] huge = {0, 0, 0, Long.MAX_VALUE / 2, 0, 0, 0};
		assertEquals(Long.MAX_VALUE, ReshapeCost.estimate(huge, 64));
	}
}
