package io.github.duzzl.axiommcp.geometry;

import io.github.duzzl.axiommcp.world.InvalidSpecException;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrays;


/**
 * Column-probing logic for {@code extend_to_ground}.
 *
 * <p>For every x/z column of a shape only its lowest block counts (so a hollow shape stays hollow). Below that block
 * the world is probed downward; every position whose block may be replaced gets a copy, until the first position that
 * may not be replaced, the bottom of the world, or {@link #MAX_DEPTH} added blocks, whichever comes first (a shape
 * floating over a deep ravine or the void therefore hangs at most {@code MAX_DEPTH} blocks down instead of filling
 * the whole build height).
 *
 * <p>The scan is resumable: {@link #scan} probes at most a given number of positions and can be called again (in the
 * next client-thread task) until it returns true. Columns are visited chunk by chunk. Pure: the world is reached
 * through {@link Ground}.
 */
public final class GroundColumns {
	/** Most blocks added below one column. */
	public static final int MAX_DEPTH = 256;

	/** The world as the scan sees it (called on the client thread in the game). */
	public interface Ground {
		boolean isLoaded(int x, int z);

		/** True when the world block at this position may be replaced (air, water, grass, ...). */
		boolean isReplaceable(int x, int y, int z);
	}

	private final int[] xs;
	private final int[] zs;
	private final int[] lowest;
	private final int[] depth;
	private final int worldMinY;
	private final long cap;
	private final int maxBlocksPerEdit;
	private long total;

	private int cursor;
	private boolean started;
	private int nextY;

	/**
	 * @param lowestByColumn   lowest block y per column, keyed by {@link #columnKey}
	 * @param worldMinY        bottom of the world (inclusive)
	 * @param existingBlocks   blocks the shape already has
	 * @param cap              most blocks the shape may have with the additions
	 * @param maxBlocksPerEdit the configured limit, for the error message
	 */
	public GroundColumns(Long2IntMap lowestByColumn, int worldMinY, long existingBlocks, long cap, int maxBlocksPerEdit) {
		int count = lowestByColumn.size();
		long[] keys = lowestByColumn.keySet().toLongArray();
		// Chunk by chunk, so the world reads of one batch stay in few chunks.
		LongArrays.quickSort(keys, (a, b) -> {
			int ax = columnX(a), az = columnZ(a), bx = columnX(b), bz = columnZ(b);
			int byChunk = Integer.compare(ax >> 4, bx >> 4);
			if (byChunk == 0) {
				byChunk = Integer.compare(az >> 4, bz >> 4);
			}
			if (byChunk == 0) {
				byChunk = Integer.compare(ax, bx);
			}
			return byChunk != 0 ? byChunk : Integer.compare(az, bz);
		});
		this.xs = new int[count];
		this.zs = new int[count];
		this.lowest = new int[count];
		this.depth = new int[count];
		for (int i = 0; i < count; i++) {
			long key = keys[i];
			xs[i] = columnX(key);
			zs[i] = columnZ(key);
			lowest[i] = lowestByColumn.get(key);
		}
		this.worldMinY = worldMinY;
		this.total = existingBlocks;
		this.cap = cap;
		this.maxBlocksPerEdit = maxBlocksPerEdit;
	}

	/** Remembers {@code y} as the column's lowest block when it is lower than what {@code map} has. */
	public static void offer(Long2IntOpenHashMap map, int x, int y, int z) {
		long key = columnKey(x, z);
		if (!map.containsKey(key) || y < map.get(key)) {
			map.put(key, y);
		}
	}

	public static long columnKey(int x, int z) {
		return ((long) x << 32) | (z & 0xFFFFFFFFL);
	}

	static int columnX(long key) {
		return (int) (key >> 32);
	}

	static int columnZ(long key) {
		return (int) key;
	}

	/**
	 * Probes up to {@code budget} positions (a column start counts as one).
	 *
	 * @return true when every column is done
	 * @throws InvalidSpecException for a column in an unloaded chunk, or when the additions exceed the cap
	 */
	public boolean scan(Ground ground, int budget) {
		int left = budget;
		while (cursor < xs.length) {
			if (left <= 0) {
				return false;
			}
			int x = xs[cursor];
			int z = zs[cursor];
			if (!started) {
				left--;
				if (!ground.isLoaded(x, z)) {
					throw new InvalidSpecException("extend_to_ground: the ground below column x=" + x + ", z=" + z + " is in a chunk the "
							+ "client has not loaded (outside the render distance), so nothing was changed. Move the player closer or "
							+ "make the shape smaller.");
				}
				started = true;
				nextY = lowest[cursor] - 1;
			}
			int stopY = Math.max(worldMinY, lowest[cursor] - MAX_DEPTH);
			boolean finished = false;
			while (left > 0) {
				if (nextY < stopY) {
					finished = true;
					break;
				}
				left--;
				if (!ground.isReplaceable(x, nextY, z)) {
					finished = true;
					break;
				}
				depth[cursor]++;
				if (++total > cap) {
					throw new InvalidSpecException("extend_to_ground would give the shape more than " + cap + " blocks (limits.maxBlocksPerEdit = "
							+ maxBlocksPerEdit + "). Make the shape smaller, place it closer to the ground or turn extend_to_ground off.");
				}
				nextY--;
			}
			if (!finished && nextY < stopY) {
				finished = true;
			}
			if (!finished) {
				return false;
			}
			cursor++;
			started = false;
		}
		return true;
	}

	/** Columns in scan order. */
	public int columns() {
		return xs.length;
	}

	/** Share of the columns done, for progress reports. */
	public double progress() {
		return xs.length == 0 ? 1 : cursor / (double) xs.length;
	}

	public int x(int column) {
		return xs[column];
	}

	public int z(int column) {
		return zs[column];
	}

	public int lowest(int column) {
		return lowest[column];
	}

	/** Blocks to add directly below the column's lowest block (y = lowest - depth .. lowest - 1). */
	public int depth(int column) {
		return depth[column];
	}

	/** Blocks added over all columns so far. */
	public long added() {
		long sum = 0;
		for (int d : depth) {
			sum += d;
		}
		return sum;
	}
}
