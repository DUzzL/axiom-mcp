package io.github.duzzl.axiommcp.lua;

import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

/**
 * Bounded versions of the {@code table} functions whose work or allocation grows with the table: {@code unpack} (one
 * instruction can otherwise build millions of values), {@code sort}, {@code insert} and {@code remove} (they shift or
 * reorder the whole array in Java). Each charges its size to the instruction budget before it starts, which also checks
 * the deadline, the stop flag and (for large calls) the heap. {@code table.concat} is bounded in {@link SandboxStrings}.
 */
final class SandboxTables {
	/** Most values one {@code table.unpack} or {@code string.byte} call may return. */
	static final int MAX_RESULTS = 65_536;
	/** Longest array {@code table.sort} accepts (sorting runs in Java and cannot be interrupted). */
	static final int MAX_SORT_LENGTH = 1_000_000;
	/** Calls touching more values than this look at the heap first. */
	static final int HEAP_CHECK_SIZE = 1_024;

	private final RunMeter meter;

	SandboxTables(RunMeter meter) {
		this.meter = meter;
	}

	/** Replaces the size-dependent functions of a fresh {@code table} table. */
	void harden(LuaTable tables) {
		tables.set("unpack", new Unpack());
		tables.set("sort", new Sort(tables.get("sort")));
		tables.set("insert", new Shift("table.insert", tables.get("insert")));
		tables.set("remove", new Shift("table.remove", tables.get("remove")));
	}

	/** Charges a call that produces {@code count} values; refuses more than {@link #MAX_RESULTS}. */
	static void chargeResults(RunMeter meter, String function, long count) {
		if (count > MAX_RESULTS) {
			throw new LuaError(function + ": " + count + " results are too many (at most " + MAX_RESULTS + "); use a loop instead");
		}
		if (count > 0) {
			meter.charge(count);
			if (count > HEAP_CHECK_SIZE) {
				meter.checkHeap();
			}
		}
	}

	/**
	 * A whole-number argument as a long, read once. The callers convert it to the int they pass on themselves, so LuaJ
	 * never reads the argument a second time in its own way (a double such as 2^32 + 1 would wrap to 1 there).
	 */
	static long index(Varargs args, int position, long fallback) {
		return args.isnoneornil(position) ? fallback : args.checklong(position);
	}

	/** Number of entries a call may touch: the larger of {@code #t} and the raw array border. */
	static long extent(LuaTable table) {
		return Math.max(table.length(), table.rawlen());
	}

	/** {@code table.unpack} done here with the checked bounds. */
	private final class Unpack extends VarArgFunction {
		@Override
		public Varargs invoke(Varargs args) {
			LuaTable table = args.checktable(1);
			long from = index(args, 2, 1);
			long to = index(args, 3, table.length());
			if (from > to) {
				return LuaValue.NONE;
			}
			chargeResults(meter, "table.unpack", to - from + 1);
			if (from < Integer.MIN_VALUE || to > Integer.MAX_VALUE) {
				throw new LuaError("table.unpack: index out of range");
			}
			return table.unpack((int) from, (int) to);
		}
	}

	private final class Sort extends VarArgFunction {
		private final LuaValue delegate;

		Sort(LuaValue delegate) {
			this.delegate = delegate;
		}

		@Override
		public Varargs invoke(Varargs args) {
			LuaTable table = args.checktable(1);
			long length = extent(table);
			if (length > MAX_SORT_LENGTH) {
				throw new LuaError("table.sort: the table has " + length + " entries; at most " + MAX_SORT_LENGTH + " can be sorted");
			}
			// About n log2 n comparisons.
			long cost = length * (64 - Long.numberOfLeadingZeros(Math.max(1, length)));
			meter.charge(cost);
			return delegate.invoke(args);
		}
	}

	/**
	 * {@code table.insert} / {@code table.remove}: charges the elements that move. Appending ({@code insert(t, v)}) and
	 * popping ({@code remove(t)}) move none; with a position, everything from there to the end moves. A position
	 * outside 1 .. n+1 is charged the whole table (whatever LuaJ makes of it).
	 */
	private final class Shift extends VarArgFunction {
		private final String name;
		private final LuaValue delegate;
		private final boolean insert;

		Shift(String name, LuaValue delegate) {
			this.name = name;
			this.delegate = delegate;
			this.insert = name.equals("table.insert");
		}

		@Override
		public Varargs invoke(Varargs args) {
			LuaTable table = args.checktable(1);
			boolean positioned = insert ? args.narg() >= 3 : !args.isnoneornil(2);
			long cost = 1;
			if (positioned) {
				long length = extent(table);
				long position = args.checklong(2);
				cost = position >= 1 && position <= length + 1 ? length - position + 1 : length;
			}
			meter.charge(Math.max(1, cost));
			return delegate.invoke(args);
		}
	}
}
