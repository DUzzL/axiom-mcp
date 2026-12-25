package io.github.duzzl.axiommcp.lua;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.jse.JseStringLib;

/**
 * Owns LuaJ's JVM-wide string metatable ({@link LuaString#s_metatable}), which decides what {@code ("x"):rep(n)}
 * resolves to on every thread. Axiom's script brush shares it (Axiom wraps the current one read-only when it creates
 * its globals), so it must keep working unchanged for everyone else:
 *
 * <ul>
 *   <li>On a sandbox worker thread (see {@link #activate}), method lookups on strings go to that run's own hardened
 *       {@code string} table, so a script cannot reach unbounded {@code rep} or the pattern functions by colon
 *       syntax, and its changes to its own {@code string} table never leak.</li>
 *   <li>On any other thread they go to the string table that was installed before us (Axiom's read-only copy), or to a
 *       pristine, read-only standard string library when nothing was installed yet. Never to a sandbox's table.</li>
 * </ul>
 *
 * <p>Our metatable is read-only and hides itself behind {@code __metatable}. If another component replaces the global
 * metatable later (Axiom re-wraps it when it starts a script), {@link #ensureInstalled} puts ours back; the sandbox
 * hook calls it before every Lua instruction, so a swap cannot open a window for a running script.
 */
public final class StringMetatableGuard {
	private static final ThreadLocal<LuaTable> ACTIVE = new ThreadLocal<>();
	private static final Object LOCK = new Object();
	/**
	 * Our installed metatable, written once under the lock. Volatile: other threads (Axiom's script brush, the next
	 * sandbox worker) read it without the lock in the per-instruction identity check.
	 */
	private static volatile LuaTable installed;
	/** What lookups resolve to on threads without a sandbox run (kept for {@link #fallbackLookup}). */
	private static volatile LuaValue fallback = LuaValue.NIL;

	/**
	 * The {@code __index} function of our metatable. The fallback is a final field, so any thread that reaches the
	 * dispatcher through the (plainly published) JVM-wide metatable also sees its fallback.
	 */
	private static final class Dispatch extends TwoArgFunction {
		private final LuaValue fallback;

		Dispatch(LuaValue fallback) {
			this.fallback = fallback;
		}

		@Override
		public LuaValue call(LuaValue target, LuaValue key) {
			LuaTable active = ACTIVE.get();
			if (active != null) {
				return active.rawget(key);
			}
			LuaValue index = fallback;
			if (index.istable()) {
				return index.rawget(key);
			}
			if (index.isfunction()) {
				return index.call(target, key);
			}
			return LuaValue.NIL;
		}
	}

	private StringMetatableGuard() {
	}

	/** Cheap check for the instruction hook: true when ours is (still) the global string metatable. */
	static boolean isInstalled() {
		LuaTable ours = installed;
		return ours != null && LuaString.s_metatable == ours;
	}

	/** Installs our dispatcher as the global string metatable, or puts it back after someone replaced it. */
	public static void ensureInstalled() {
		if (isInstalled()) {
			return;
		}
		synchronized (LOCK) {
			LuaValue current = LuaString.s_metatable;
			if (installed == null) {
				LuaValue index = current != null && current.istable() ? current.rawget(LuaValue.INDEX) : LuaValue.NIL;
				LuaValue chosen = index.isnil() || index instanceof Dispatch ? pristineStringTable() : index;
				fallback = chosen;
				LuaTable table = new LuaTable();
				table.rawset(LuaValue.INDEX, new Dispatch(chosen));
				table.rawset(LuaValue.METATABLE, LuaValue.valueOf("string"));
				installed = readOnlyView(table);
			}
			if (LuaString.s_metatable != installed) {
				LuaString.s_metatable = installed;
			}
		}
	}

	/** Routes string method lookups on the current thread to {@code strings} until {@link #deactivate}. */
	static void activate(LuaTable strings) {
		ACTIVE.set(strings);
	}

	static void deactivate() {
		ACTIVE.remove();
	}

	/** What a thread without a sandbox run resolves {@code key} to (for tests). */
	static LuaValue fallbackLookup(String key) {
		LuaValue index = fallback;
		return index.istable() ? index.rawget(key) : LuaValue.NIL;
	}

	/** A fresh standard string library, read-only. Creating it never replaces the installed metatable. */
	private static LuaValue pristineStringTable() {
		LuaValue table = new JseStringLib().call(LuaValue.valueOf("string"), new Globals());
		return readOnlyView(table);
	}

	/**
	 * A read-only view of a Lua table: a frozen deep snapshot ({@link SealedTable}).
	 */
	static LuaTable readOnlyView(LuaValue source) {
		return SealedTable.of(source);
	}
}
