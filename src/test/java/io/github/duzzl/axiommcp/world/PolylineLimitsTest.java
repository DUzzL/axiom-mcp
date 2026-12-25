package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolylineLimitsTest {
	@Test
	void acceptsNormalStrokes() {
		assertDoesNotThrow(() -> PolylineLimits.check(List.of(new int[]{0, 64, 0}), "points"));
		assertDoesNotThrow(() -> PolylineLimits.check(List.of(new int[]{0, 64, 0}, new int[]{100, 70, 50}), "points"));
		assertDoesNotThrow(() -> PolylineLimits.check(List.of(new int[]{0, 0, 0}, new int[]{1024, 0, 0}), "points"));
	}

	@Test
	void rejectsWideBoundingBox() {
		InvalidSpecException e = assertThrows(InvalidSpecException.class,
				() -> PolylineLimits.check(List.of(new int[]{0, 64, 0}, new int[]{0, 64, 100_000}), "stroke.points"));
		assertTrue(e.getMessage().contains("stroke.points"));
		assertTrue(e.getMessage().contains("spans"));
	}

	@Test
	void rejectsLongZigZag() {
		// Stays inside a small box but travels back and forth far more than the total length limit.
		List<int[]> zigzag = new java.util.ArrayList<>();
		for (int i = 0; i < 256; i++) {
			zigzag.add(new int[]{(i % 2) * 500, 64, 0});
		}
		InvalidSpecException e = assertThrows(InvalidSpecException.class, () -> PolylineLimits.check(zigzag, "points"));
		assertTrue(e.getMessage().contains("long"));
	}

	@Test
	void strokeTargetValidatesOnConstruction() {
		assertThrows(InvalidSpecException.class, () -> new TargetSpec.StrokeTarget(
				List.of(new int[]{0, 64, 0}, new int[]{20_000_000, 64, 0}), BrushSpec.sphere(3)));
	}

	@Test
	void spanCheckIgnoresTheLength() {
		List<int[]> zigzag = new java.util.ArrayList<>();
		for (int i = 0; i < 256; i++) {
			zigzag.add(new int[]{(i % 2) * 500, 64, 0});
		}
		assertDoesNotThrow(() -> PolylineLimits.checkSpan(zigzag, "points"));
		assertThrows(InvalidSpecException.class,
				() -> PolylineLimits.checkSpan(List.of(new int[]{-30_000_000, 0, 0}, new int[]{30_000_000, 0, 0}), "points"));
	}
}
