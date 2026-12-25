package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BuriedPlayerTest {
	@Test
	void warningNamesTheBlockAndATeleportTarget() {
		String warning = BuriedPlayer.warning(new int[]{10, 64, -5}, "stone", new int[]{10, 65, -5}, 71);
		assertTrue(warning.contains("stone at 10,65,-5"), warning);
		assertTrue(warning.contains("feet at 10,64,-5"), warning);
		assertTrue(warning.contains("teleport to [10, 71, -5]"), warning);
		String unknownGround = BuriedPlayer.warning(new int[]{0, 0, 0}, "dirt", new int[]{0, 0, 0}, null);
		assertTrue(unknownGround.contains("teleport to a free spot"), unknownGround);
	}
}
