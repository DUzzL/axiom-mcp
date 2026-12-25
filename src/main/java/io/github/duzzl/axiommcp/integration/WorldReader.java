package io.github.duzzl.axiommcp.integration;

import io.github.duzzl.axiommcp.world.Box;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.time.Duration;
import java.util.List;

/**
 * Reads the client's view of the world. Positions in chunks the client has not loaded are reported as such instead of
 * being guessed. Large areas are read in bounded batches on the client thread, so the game keeps rendering.
 */
public final class WorldReader {
	/** Positions per client-thread batch (a few milliseconds of work). */
	public static final long BATCH = 131_072;
	private static final Duration BATCH_TIMEOUT = Duration.ofSeconds(30);

	private final ClientLevel level;
	private long cachedKey = Long.MIN_VALUE;
	private LevelChunk cached;

	/** Client thread only. */
	public WorldReader(ClientLevel level) {
		this.level = level;
	}

	/** Client thread only: the reader for the current level. */
	public static WorldReader current() {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) {
			throw new io.github.duzzl.axiommcp.world.InvalidSpecException("No world is loaded.");
		}
		LevelPin.check(level);
		return new WorldReader(level);
	}

	public ClientLevel level() {
		return level;
	}

	public int minY() {
		return level.getMinY();
	}

	public int maxY() {
		return level.getMaxY();
	}

	/** The loaded chunk at chunk coordinates, or null. */
	public LevelChunk chunk(int chunkX, int chunkZ) {
		long key = ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
		if (key != cachedKey) {
			cachedKey = key;
			cached = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
		}
		return cached;
	}

	public boolean isLoaded(int x, int z) {
		return chunk(x >> 4, z >> 4) != null;
	}

	/** The block state, or null when the chunk is not loaded. Outside the build height: void air. */
	public BlockState get(int x, int y, int z) {
		LevelChunk chunk = chunk(x >> 4, z >> 4);
		if (chunk == null) {
			return null;
		}
		if (y < level.getMinY() || y > level.getMaxY()) {
			return net.minecraft.world.level.block.Blocks.VOID_AIR.defaultBlockState();
		}
		LevelChunkSection section = chunk.getSection(level.getSectionIndex(y));
		return section.getBlockState(x & 15, y & 15, z & 15);
	}

	/**
	 * Multi-batch work keeps the level of its first batch: returns {@code current} when {@code pinned} is still null,
	 * else refuses unless both are the same level (the player changed dimension or rejoined between batches).
	 */
	public static net.minecraft.world.level.Level pin(net.minecraft.world.level.Level pinned, net.minecraft.world.level.Level current) {
		if (pinned != null && pinned != current) {
			throw new io.github.duzzl.axiommcp.world.InvalidSpecException("The player changed dimension (or rejoined) while the work "
					+ "was running, so it was stopped and nothing was changed. Run the tool again.");
		}
		return current;
	}

	/** Work done for one batch on the client thread. */
	public interface BatchTask {
		void run(WorldReader reader, Box part) throws Exception;
	}

	/**
	 * Splits {@code box} into batches and runs {@code task} for each on the client thread, with a fresh reader per
	 * batch. All batches must see the same level: a dimension change in between stops the work ({@link #pin}).
	 *
	 * @param cancelled checked between batches; may be null
	 */
	public static void forEachBatch(Box box, long batchSize, BatchTask task, java.util.function.BooleanSupplier cancelled) throws Exception {
		List<Box> parts = box.split(batchSize);
		net.minecraft.world.level.Level[] pinned = new net.minecraft.world.level.Level[1];
		for (Box part : parts) {
			if (cancelled != null && cancelled.getAsBoolean()) {
				throw new java.util.concurrent.CancellationException("Cancelled");
			}
			ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = current();
				pinned[0] = pin(pinned[0], reader.level());
				task.run(reader, part);
				return null;
			}, BATCH_TIMEOUT);
		}
	}
}
