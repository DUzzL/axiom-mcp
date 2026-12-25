package io.github.duzzl.axiommcp.world;

/**
 * The chunks a loaded-chunk check covers: the target bounds grown horizontally by {@code pad} blocks, as chunk
 * coordinates (inclusive). Pure, so the arithmetic and the error text are unit-tested.
 */
public record ChunkRange(Box bounds, int pad, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {

	/** The chunk range of {@code bounds} grown by {@code pad} (at least 0) blocks on each horizontal side. */
	public static ChunkRange of(Box bounds, int pad) {
		int p = Math.max(0, pad);
		return new ChunkRange(bounds, p,
				Math.floorDiv(bounds.minX() - p, 16), Math.floorDiv(bounds.minZ() - p, 16),
				Math.floorDiv(bounds.maxX() + p, 16), Math.floorDiv(bounds.maxZ() + p, 16));
	}

	/** Error text for an unloaded chunk inside this range. */
	public String unloadedMessage(int chunkX, int chunkZ) {
		StringBuilder text = new StringBuilder("The target reaches chunk [").append(chunkX).append(", ").append(chunkZ)
				.append("] (x ").append(chunkX * 16).append("..").append(chunkX * 16 + 15).append(", z ")
				.append(chunkZ * 16).append("..").append(chunkZ * 16 + 15)
				.append("), which the client has not loaded (outside render distance), so nothing was changed. Checked: target bounds x ")
				.append(bounds.minX()).append("..").append(bounds.maxX()).append(", z ").append(bounds.minZ()).append("..")
				.append(bounds.maxZ());
		if (pad > 0) {
			text.append(" plus ").append(pad).append(" block").append(pad == 1 ? "" : "s")
					.append(" that the tool reads around them");
		}
		text.append(", i.e. chunks x ").append(minChunkX).append("..").append(maxChunkX).append(", z ")
				.append(minChunkZ).append("..").append(maxChunkZ)
				.append(". Move the player closer or keep the target further from the render edge.");
		return text.toString();
	}
}
