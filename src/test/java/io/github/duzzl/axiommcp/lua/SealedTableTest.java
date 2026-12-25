package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Read-only views of Lua tables. */
class SealedTableTest {
	private static LuaTable source() {
		LuaTable inner = new LuaTable();
		inner.set("deep", LuaValue.valueOf(42));
		LuaTable table = new LuaTable();
		table.set(1, LuaValue.valueOf("a"));
		table.set(2, LuaValue.valueOf("b"));
		table.set(3, LuaValue.valueOf("c"));
		table.set("stone", LuaValue.valueOf(1));
		table.set("nested", inner);
		table.set("again", inner);
		return table;
	}

	private static LuaSandbox.Result run(LuaTable view, String script) {
		return new LuaSandbox().execute(script, globals -> globals.set("ro", view));
	}

	private static void assertOk(LuaSandbox.Result result, String expected) {
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals(expected, result.value().tojstring());
	}

	@Test
	void readsAndNestedReadsMatchTheSource() {
		LuaTable view = LuaSandbox.readOnlyCopy(source());
		assertOk(run(view, "return ro[1] .. ro[3] .. ro.stone .. ro.nested.deep .. tostring(ro.missing)"), "ac142nil");
		assertOk(run(view, "return tostring(ro.nested == ro.again)"), "true");
	}

	@Test
	void iterationAndLengthBehaveAsOnTheSource() {
		LuaTable view = LuaSandbox.readOnlyCopy(source());
		assertOk(run(view, """
			local keys = 0
			for k, v in pairs(ro) do keys = keys + 1 end
			local seq = ""
			for i, v in ipairs(ro) do seq = seq .. v end
			local k, v = next(ro)
			return #ro .. ":" .. keys .. ":" .. seq .. ":" .. tostring(k ~= nil)
			"""), "3:6:abc:true");
		assertOk(run(view, "return table.concat(ro, ',') .. ' ' .. select('#', table.unpack(ro))"), "a,b,c 3");
	}

	@Test
	void everyMutationPathRaisesALuaError() {
		LuaTable view = LuaSandbox.readOnlyCopy(source());
		String[] mutations = {
			"ro.stone = 2",
			"ro[4] = 'd'",
			"ro.nested.deep = 0",
			"rawset(ro, 'x', 1)",
			"rawset(ro.nested, 'x', 1)",
			"table.insert(ro, 'd')",
			"table.insert(ro, 1, 'd')",
			"table.remove(ro)",
			"table.remove(ro, 1)",
			"table.sort(ro)",
			"table.sort(ro, function(a, b) return a > b end)",
			"setmetatable(ro, {})",
			"setmetatable(ro.nested, {__index = function() return 1 end})",
		};
		for (String mutation : mutations) {
			LuaSandbox.Result result = run(view, "local ok, err = pcall(function() " + mutation + " end) return tostring(ok) .. ' ' .. tostring(err)");
			assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
			assertTrue(result.value().tojstring().startsWith("false "), mutation + " must fail: " + result.value());
		}
		assertOk(run(view, "return ro[1] .. #ro .. ro.stone .. ro.nested.deep .. tostring(getmetatable(ro))"), "a3142nil");
		// From Java as well.
		assertThrows(LuaError.class, () -> view.set("stone", LuaValue.valueOf(5)));
		assertThrows(LuaError.class, () -> view.rawset(9, LuaValue.valueOf(5)));
		assertThrows(LuaError.class, () -> view.hashset(LuaValue.valueOf("k"), LuaValue.TRUE));
	}

	@Test
	void getmetatableRevealsNothingMutable() {
		LuaTable view = LuaSandbox.readOnlyCopy(source());
		assertOk(run(view, "return tostring(getmetatable(ro)) .. tostring(getmetatable(ro.nested))"), "nilnil");
	}

	@Test
	void viewsAreNotWrappedTwiceAndAreSnapshots() {
		LuaTable table = source();
		LuaTable view = LuaSandbox.readOnlyCopy(table);
		assertSame(view, LuaSandbox.readOnlyCopy(view));
		assertSame(view.get("nested"), LuaSandbox.readOnlyCopy(view.get("nested")));
		// A source that already contains a view keeps it as is.
		LuaTable outer = new LuaTable();
		outer.set("inner", view);
		assertSame(view, LuaSandbox.readOnlyCopy(outer).get("inner"));
		// A table that contains itself freezes into one table that contains itself.
		LuaTable loop = new LuaTable();
		loop.set("self", loop);
		LuaTable frozenLoop = LuaSandbox.readOnlyCopy(loop);
		assertSame(frozenLoop, frozenLoop.get("self"));
		// Later changes of the source do not reach the view.
		table.set("stone", LuaValue.valueOf(99));
		assertEquals(1, view.get("stone").toint());
	}

	@Test
	void sharedBetweenThreads() throws Exception {
		LuaTable view = LuaSandbox.readOnlyCopy(source());
		CompletableFuture<LuaSandbox.Result> other = CompletableFuture.supplyAsync(() -> run(view, "return ro.nested.deep + #ro"));
		assertOk(run(view, "return ro.nested.deep + #ro"), "45");
		assertEquals("45", other.get(10, TimeUnit.SECONDS).value().tojstring());
	}

	@Test
	void stringMetatableIsFrozen() {
		assertOk(run(LuaSandbox.readOnlyCopy(new LuaTable()), """
			local ok = pcall(function() local mt = getmetatable("") ; mt.__index = nil end)
			return tostring(getmetatable("")) .. ("x"):upper()
			"""), "nilX");
		StringMetatableGuard.ensureInstalled();
		assertThrows(LuaError.class, () -> org.luaj.vm2.LuaString.s_metatable.set(LuaValue.INDEX, LuaValue.NIL));
	}
}
