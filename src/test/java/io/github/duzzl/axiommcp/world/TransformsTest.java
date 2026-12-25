package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TransformsTest {
	@Test
	void clockwiseDegreesBecomeCounterClockwiseQuarterTurns() {
		assertEquals(0, Transforms.quarterTurnsCounterClockwise(0));
		assertEquals(3, Transforms.quarterTurnsCounterClockwise(90));
		assertEquals(2, Transforms.quarterTurnsCounterClockwise(180));
		assertEquals(1, Transforms.quarterTurnsCounterClockwise(270));
		assertEquals(1, Transforms.quarterTurnsCounterClockwise(-90));
		assertEquals(0, Transforms.quarterTurnsCounterClockwise(360));
		assertEquals(3, Transforms.quarterTurnsCounterClockwise(-270));
		assertThrows(InvalidSpecException.class, () -> Transforms.quarterTurnsCounterClockwise(45));
	}

	@Test
	void anchorsPlaceTheRightPointAtThePosition() {
		int[] min = {-2, -1, -3};
		int[] max = {2, 1, 4};
		int[] position = {100, 64, 200};
		assertArrayEquals(new int[]{102, 65, 203}, Transforms.Anchor.MIN.origin(position, min, max));
		// centre of x -2..2 is 0, of y -1..1 is 0, of z -3..4 is 0 (rounded down)
		assertArrayEquals(new int[]{100, 64, 200}, Transforms.Anchor.CENTER.origin(position, min, max));
		assertArrayEquals(new int[]{100, 65, 200}, Transforms.Anchor.BOTTOM_CENTER.origin(position, min, max));
		// the min corner of the pasted blocks lands on the position for MIN
		int[] origin = Transforms.Anchor.MIN.origin(position, min, max);
		assertEquals(100, min[0] + origin[0]);
		assertEquals(64, min[1] + origin[1]);
		assertEquals(200, min[2] + origin[2]);
		assertEquals(Transforms.Anchor.BOTTOM_CENTER, Transforms.Anchor.parse("bottom_center"));
	}
}
