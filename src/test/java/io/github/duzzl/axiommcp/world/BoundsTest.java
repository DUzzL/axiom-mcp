package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Volume saturation and coordinate ranges: no limit check can be bypassed by an overflowing box. */
class BoundsTest {
	@Test
	void volumeSaturatesInsteadOfWrapping() {
		// Without saturation this product wraps negative and passes every "volume > limit" check.
		Box huge = new Box(-30_000_000, -3000, -30_000_000, 30_000_000, 0, 30_000_000);
		assertEquals(Long.MAX_VALUE, huge.volume());
		// 2^22 x 2^20 x 2^22 = 2^64 wraps to exactly 0 without saturation.
		Box zeroWrap = new Box(0, 0, 0, (1 << 22) - 1, (1 << 20) - 1, (1 << 22) - 1);
		assertEquals(Long.MAX_VALUE, zeroWrap.volume());
		assertEquals(27L, new Box(0, 0, 0, 2, 2, 2).volume());
		Box widest = new Box(Integer.MIN_VALUE, 0, 0, Integer.MAX_VALUE, 0, 0);
		assertEquals(1L << 32, widest.volume());
	}

	@Test
	void saturatedArithmetic() {
		assertEquals(Long.MAX_VALUE, Box.saturatedProduct(Long.MAX_VALUE, 2));
		assertEquals(Long.MAX_VALUE, Box.saturatedProduct(1L << 32, 1L << 31));
		assertEquals(1L << 62, Box.saturatedProduct(1L << 31, 1L << 31));
		assertEquals(0, Box.saturatedProduct(0, Long.MAX_VALUE));
		assertEquals(Long.MAX_VALUE, Box.saturatedSum(Long.MAX_VALUE, 1));
		assertEquals(5, Box.saturatedSum(2, 3));
	}

	@Test
	void pointRejectsYOutsideThePackableRange() {
		assertArrayEquals(new int[]{0, 2047, 0}, TargetSpec.point(JsonParser.parseString("[0,2047,0]"), "pos"));
		assertArrayEquals(new int[]{0, -2048, 0}, TargetSpec.point(JsonParser.parseString("[0,-2048,0]"), "pos"));
		// 4160 would wrap to 64 in BlockPos.asLong (12 bits of y).
		InvalidSpecException high = assertThrows(InvalidSpecException.class, () -> TargetSpec.point(JsonParser.parseString("[0,4160,0]"), "pos"));
		assertTrue(high.getMessage().contains("y = 4160"), high.getMessage());
		assertThrows(InvalidSpecException.class, () -> TargetSpec.point(JsonParser.parseString("{\"x\":0,\"y\":-2049,\"z\":0}"), "pos"));
		// x and z keep the world border range.
		assertArrayEquals(new int[]{30_000_000, 64, -30_000_000}, TargetSpec.point(JsonParser.parseString("[30000000,64,-30000000]"), "pos"));
	}

	@Test
	void hugeBoxTargetHasSaturatedVolume() {
		TargetSpec spec = TargetSpec.parse(JsonParser.parseString(
				"{\"box\":{\"min\":[-30000000,-2048,-30000000],\"max\":[30000000,2047,30000000]}}").getAsJsonObject(), Set.of(TargetSpec.Kind.BOX));
		Box box = ((TargetSpec.BoxTarget) spec).box();
		assertTrue(box.volume() > 4_000_000L * 4, "a limit check must refuse it");
		assertEquals(Long.MAX_VALUE, box.volume());
	}
}
