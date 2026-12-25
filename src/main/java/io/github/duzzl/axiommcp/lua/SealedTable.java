package io.github.duzzl.axiommcp.lua;

import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;

import java.lang.invoke.VarHandle;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * A frozen snapshot of a Lua table.
 *
 * <p>The snapshot is an ordinary {@link LuaTable} filled once with the raw contents of the source (no metatable, so
 * {@code getmetatable} returns nil). Because the entries live in the table itself, raw reads, {@code next},
 * {@code pairs}, {@code ipairs} and {@code #} work exactly as on any table, and LuaJ's own lookups of metatable
 * entries (which use {@code rawget}) see them too. Nested tables are frozen the same way; a table that appears several
 * times in the source (or contains itself) becomes one frozen table, and a value that is already frozen is reused.
 *
 * <p>After construction every mutator throws a {@link LuaError}: assignment, {@code rawset}, {@code table.insert},
 * {@code table.remove}, {@code table.sort} and {@code setmetatable}. A frozen table never changes, so it can be shared
 * between runs and threads once it has been published safely (through a final or volatile field, or a lock); the
 * constructor ends with a release fence so that its contents are complete before the reference can escape.
 */
final class SealedTable extends LuaTable {
	private static final String READ_ONLY = "attempt to modify a read-only table";

	/** False while the constructor fills the table, then true for the rest of the table's life. */
	private boolean sealed;

	private SealedTable(int arraySize, int hashSize) {
		super(arraySize, hashSize);
	}

	/** The frozen form of {@code source}: {@code source} itself when it already is frozen, else a deep snapshot. */
	static LuaTable of(LuaValue source) {
		if (source instanceof SealedTable frozen) {
			return frozen;
		}
		return freeze(source.checktable(), new IdentityHashMap<>());
	}

	private static SealedTable freeze(LuaTable source, Map<LuaTable, SealedTable> done) {
		SealedTable existing = done.get(source);
		if (existing != null) {
			return existing;
		}
		int arrayLength = source.rawlen();
		SealedTable copy = new SealedTable(arrayLength, Math.max(0, source.keyCount() - arrayLength));
		done.put(source, copy);
		// The sequence 1..n first and in order, so the copy keeps the same border for '#'.
		for (int i = 1; i <= arrayLength; i++) {
			copy.fill(LuaValue.valueOf(i), frozenValue(source.rawget(i), done));
		}
		LuaValue key = LuaValue.NIL;
		while (true) {
			Varargs entry = source.next(key);
			key = entry.arg1();
			if (key.isnil()) {
				break;
			}
			if (key.isinttype() && key.toint() >= 1 && key.toint() <= arrayLength) {
				continue;
			}
			copy.fill(key, frozenValue(entry.arg(2), done));
		}
		copy.sealed = true;
		VarHandle.releaseFence();
		return copy;
	}

	private static LuaValue frozenValue(LuaValue value, Map<LuaTable, SealedTable> done) {
		if (value instanceof SealedTable) {
			return value;
		}
		if (value instanceof LuaTable table) {
			return freeze(table, done);
		}
		return value;
	}

	private void fill(LuaValue key, LuaValue value) {
		super.rawset(key, value);
	}

	private void refuse() {
		if (sealed) {
			throw new LuaError(READ_ONLY);
		}
	}

	@Override
	public void set(int key, LuaValue value) {
		refuse();
		super.set(key, value);
	}

	@Override
	public void set(LuaValue key, LuaValue value) {
		refuse();
		super.set(key, value);
	}

	@Override
	public void rawset(int key, LuaValue value) {
		refuse();
		super.rawset(key, value);
	}

	@Override
	public void rawset(LuaValue key, LuaValue value) {
		refuse();
		super.rawset(key, value);
	}

	@Override
	public void hashset(LuaValue key, LuaValue value) {
		refuse();
		super.hashset(key, value);
	}

	@Override
	public LuaValue remove(int pos) {
		refuse();
		return super.remove(pos);
	}

	@Override
	public void insert(int pos, LuaValue value) {
		refuse();
		super.insert(pos, value);
	}

	@Override
	public void sort(LuaValue comparator) {
		refuse();
		super.sort(comparator);
	}

	@Override
	public void presize(int narray) {
		refuse();
		super.presize(narray);
	}

	@Override
	public void presize(int narray, int nhash) {
		refuse();
		super.presize(narray, nhash);
	}

	@Override
	public LuaValue setmetatable(LuaValue metatable) {
		if (sealed) {
			throw new LuaError("cannot change the metatable of a read-only table");
		}
		return super.setmetatable(metatable);
	}
}
