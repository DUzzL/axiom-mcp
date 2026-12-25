package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Biome tint for texture-mode maps: grey textures are multiplied, coloured averages get a fixed shade. */
class ColourMathTintTest {
	@Test
	void multipliesChannels() {
		assertEquals(0x79C05A, ColourMath.tint(0xFFFFFF, 0x79C05A));
		assertEquals(0x000000, ColourMath.tint(0x000000, 0x79C05A));
		assertEquals(0x3C602D, ColourMath.tint(0x808080, 0x79C05A));
	}

	@Test
	void greyAverageIsMultipliedColouredAverageUsesShade() {
		int plainsGrass = 0x91BD59;
		// A grey (leaf-like) average keeps its own brightness.
		assertEquals(ColourMath.tint(0x9A9A9A, plainsGrass), ColourMath.tintTexture(0x9A9A9A, plainsGrass));
		// A brown average (grass block with dirt sides) would turn muddy: it gets the tint at a fixed shade.
		int fromBrown = ColourMath.tintTexture(0x8A6A48, plainsGrass);
		assertEquals(ColourMath.tint(ColourMath.TINT_SHADE, plainsGrass), fromBrown);
		int g = (fromBrown >> 8) & 0xFF;
		int r = (fromBrown >> 16) & 0xFF;
		assertTrue(g > r, "a tinted meadow reads green: " + Integer.toHexString(fromBrown));
	}
}
