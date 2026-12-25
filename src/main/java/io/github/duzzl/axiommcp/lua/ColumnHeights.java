package io.github.duzzl.axiommcp.lua;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import org.luaj.vm2.LuaError;

import java.util.function.Predicate;

/**
 * {@code getHighestBlockYAt} over a fixed snapshot of the world, for one script run.
 *
 * <p>A column is searched from the top of the build range down to the bottom; the first block the {@code solid} test
 * accepts is the answer, and a column without one answers {@code minY - 1}. A block the {@code missing} test accepts
 * means the column lies in a chunk that is not loaded, which is an error (a {@link LuaError}, so {@code pcall} can catch
 * it). The snapshot never changes during a run, so answers are remembered per column (up to {@link #MEMORY_LIMIT}
 * columns; beyond that a column is searched again, with the same result). Not thread-safe: one Lua worker.
 *
 * @param <S> block state type (generic so that the search can be tested without a game)
 */
public final class ColumnHeights<S> {
	/** Columns whose answer is remembered (about 12 bytes each in the map). */
	public static final int MEMORY_LIMIT = 262_144;

	/** Reads one block of the snapshot. */
	@FunctionalInterface
	public interface Reader<S> {
		S get(int x, int y, int z);
	}

	private final int minY;
	private final int maxY;
	private final Reader<S> reader;
	private final Predicate<S> solid;
	private final Predicate<S> missing;
	private final Long2IntOpenHashMap remembered = new Long2IntOpenHashMap();

	/**
	 * @param minY    lowest y of the build range (inclusive)
	 * @param maxY    highest y of the build range (inclusive)
	 * @param solid   true for blocks that count as ground
	 * @param missing true for the marker that an unloaded chunk reads as
	 */
	public ColumnHeights(int minY, int maxY, Reader<S> reader, Predicate<S> solid, Predicate<S> missing) {
		this.minY = minY;
		this.maxY = maxY;
		this.reader = reader;
		this.solid = solid;
		this.missing = missing;
		remembered.defaultReturnValue(Integer.MIN_VALUE);
	}

	/** The y of the highest solid block in column x, z, or {@code minY - 1} when it has none. */
	public int highest(int x, int z) {
		long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
		int known = remembered.get(key);
		if (known != Integer.MIN_VALUE) {
			return known;
		}
		int answer = minY - 1;
		for (int y = maxY; y >= minY; y--) {
			S state = reader.get(x, y, z);
			if (missing.test(state)) {
				throw new LuaError("getHighestBlockYAt: column " + x + ", " + z + " is not loaded on the client");
			}
			if (solid.test(state)) {
				answer = y;
				break;
			}
		}
		if (remembered.size() < MEMORY_LIMIT) {
			remembered.put(key, answer);
		}
		return answer;
	}

	/** How many columns are remembered (for tests). */
	int rememberedColumns() {
		return remembered.size();
	}
}
