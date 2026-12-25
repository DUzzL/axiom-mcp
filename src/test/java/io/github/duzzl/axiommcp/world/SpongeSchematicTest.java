package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SpongeSchematicTest {
	@Test
	void varIntsRoundTripAndUseTheStandardEncoding() {
		int[] values = {0, 1, 127, 128, 300, 16_383, 16_384, 2_097_151, Integer.MAX_VALUE};
		SpongeSchematic.VarIntWriter writer = new SpongeSchematic.VarIntWriter(values.length);
		for (int value : values) {
			writer.write(value);
		}
		assertArrayEquals(values, SpongeSchematic.readVarInts(writer.toByteArray(), values.length));
		SpongeSchematic.VarIntWriter small = new SpongeSchematic.VarIntWriter(4);
		small.write(0);
		small.write(127);
		small.write(128);
		assertArrayEquals(new byte[]{0, 127, (byte) 0x80, 0x01}, small.toByteArray());
	}

	@Test
	void writerGrowsPastItsInitialSize() {
		SpongeSchematic.VarIntWriter writer = new SpongeSchematic.VarIntWriter(1);
		int[] values = new int[5000];
		for (int i = 0; i < values.length; i++) {
			values[i] = i * 7;
			writer.write(values[i]);
		}
		assertArrayEquals(values, SpongeSchematic.readVarInts(writer.toByteArray(), values.length));
	}

	@Test
	void estimatesAndSizeLimits() {
		assertEquals(60, SpongeSchematic.estimateBlocks(3, 4, 5, -1));
		assertEquals(1000, SpongeSchematic.estimateBlocks(3, 4, 5, 1000));
		assertEquals(0, SpongeSchematic.estimateBlocks(0, 4, 5, -1));
		SpongeSchematic.checkSize(65_535, 1, 1);
		assertThrows(InvalidSpecException.class, () -> SpongeSchematic.checkSize(65_536, 1, 1));
	}

	@Test
	void litematicVolumeSaturatesInsteadOfWrapping() {
		// A real region plus a decoy region with Integer.MIN_VALUE as height
		long volume = SpongeSchematic.litematicVolume(java.util.List.of(new int[]{1000, 300, 1000}, new int[]{1, Integer.MIN_VALUE, 1}));
		assertEquals(Long.MAX_VALUE, volume);
		assertEquals(Long.MAX_VALUE, SpongeSchematic.estimateBlocks(0, 0, 0, volume));
		// huge sides multiply to more than a long holds
		assertEquals(Long.MAX_VALUE, SpongeSchematic.litematicVolume(java.util.List.of(new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE},
				new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE})));
		// negative sizes (regions growing the other way) count by their absolute value
		assertEquals(24 + 8, SpongeSchematic.litematicVolume(java.util.List.of(new int[]{2, -3, 4}, new int[]{-2, -2, -2})));
		assertEquals(0, SpongeSchematic.litematicVolume(java.util.List.of()));
	}
}
