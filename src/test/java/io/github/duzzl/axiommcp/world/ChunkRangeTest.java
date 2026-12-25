package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The loaded-chunk check covers exactly the target bounds plus the tool's read margin. */
class ChunkRangeTest {
	@Test
	void reportedDabStaysInItsOwnChunksWithoutMargin() {
		// A radius-5 dab at [160, -57, 124]: blocks x155..165, z119..129 -> chunks x9..10, z7..8.
		Box dab = new Box(155, -62, 119, 165, -52, 129);
		ChunkRange range = ChunkRange.of(dab, 0);
		assertEquals(9, range.minChunkX());
		assertEquals(10, range.maxChunkX());
		assertEquals(7, range.minChunkZ());
		assertEquals(8, range.maxChunkZ());
		// The old fixed 16-block pad reached chunk [11, 9].
		ChunkRange old = ChunkRange.of(dab, 16);
		assertEquals(11, old.maxChunkX());
		assertEquals(9, old.maxChunkZ());
	}

	@Test
	void negativeCoordinatesRoundDown() {
		ChunkRange range = ChunkRange.of(new Box(-1, 0, -16, 0, 0, -1), 0);
		assertEquals(-1, range.minChunkX());
		assertEquals(0, range.maxChunkX());
		assertEquals(-1, range.minChunkZ());
		assertEquals(-1, range.maxChunkZ());
		assertEquals(-2, ChunkRange.of(new Box(-16, 0, 0, -16, 0, 0), 1).minChunkX());
	}

	@Test
	void messageNamesBoundsMarginAndRange() {
		ChunkRange range = ChunkRange.of(new Box(155, -62, 119, 165, -52, 129), 6);
		String message = range.unloadedMessage(11, 8);
		assertTrue(message.contains("chunk [11, 8] (x 176..191, z 128..143)"), message);
		assertTrue(message.contains("target bounds x 155..165, z 119..129"), message);
		assertTrue(message.contains("plus 6 blocks"), message);
		assertTrue(message.contains("chunks x 9..10, z 7..8"), message);
		assertTrue(message.contains("nothing was changed"), message);
	}
}
