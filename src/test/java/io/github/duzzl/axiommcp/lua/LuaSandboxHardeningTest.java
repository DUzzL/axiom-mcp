package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaBoolean;
import org.luaj.vm2.LuaFunction;
import org.luaj.vm2.LuaNil;
import org.luaj.vm2.LuaNumber;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaThread;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LuaSandboxHardeningTest {
	private static LuaSandbox.Result run(String script) {
		return new LuaSandbox().execute(script);
	}

	private static void assertError(LuaSandbox.Result result, String fragment) {
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, result.status(), result::toString);
		assertTrue(result.error().contains(fragment), () -> "Expected '" + fragment + "' in: " + result.error());
	}

	@Test
	void patternGuardCountsRepetitionItems() {
		assertEquals(0, PatternGuard.quantifiers(bytes("abc")));
		assertEquals(1, PatternGuard.quantifiers(bytes("a*")));
		assertEquals(4, PatternGuard.quantifiers(bytes("a-a-a-a-b")));
		assertEquals(0, PatternGuard.quantifiers(bytes("[*+-?]")));
		assertEquals(0, PatternGuard.quantifiers(bytes("%*%+")));
		assertEquals(1, PatternGuard.quantifiers(bytes("%b()")));
		assertEquals(1, PatternGuard.quantifiers(bytes("%f[%w]%w+")));
		assertEquals(1, PatternGuard.quantifiers(bytes("^(%d+)")));
	}

	@Test
	void patternGuardAllowsCommonPatternsAndRejectsBacktrackingBombs() {
		assertNull(PatternGuard.check("find", 10_000, bytes("%d+"), 0));
		assertNull(PatternGuard.check("match", 64, bytes("^(%w+)=(%w+)$"), 0));
		assertNull(PatternGuard.check("gsub", 1_000_000, bytes("foo"), 0));
		assertNotNull(PatternGuard.check("find", 2_000, bytes("a-a-a-a-a-b"), 0));
		assertNull(PatternGuard.check("match", 80, bytes("(%a+)%s*=%s*(%d+)"), 0));
		assertNotNull(PatternGuard.check("find", 1_000_000, bytes("a*b"), 0));
		assertNotNull(PatternGuard.check("find", 10, bytes("x".repeat(PatternGuard.MAX_PATTERN_LENGTH + 1)), 0));
	}

	@Test
	void backtrackingPatternIsRefusedQuickly() {
		long start = System.nanoTime();
		LuaSandbox.Result result = run("return (\"a\"):rep(2000):find(\"a-a-a-a-a-b\")");
		long millis = (System.nanoTime() - start) / 1_000_000;
		assertError(result, "could take too long");
		assertTrue(millis < 2_000, "took " + millis + " ms");
	}

	@Test
	void ordinaryStringFunctionsStillWork() {
		LuaSandbox.Result result = run("""
			local s = "Hello World"
			local a, b = s:find("World")
			local words = {}
			for w in s:gmatch("%a+") do words[#words + 1] = w end
			local replaced, n = s:gsub("o", "0")
			return table.concat({a, b, #words, replaced, n, s:upper(), ("x"):rep(3, ","),
				string.format("%d-%s", 7, "q"), s:match("^(%a+)"), s:sub(1, 5):reverse()}, "|")
			""");
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals("7|11|2|Hell0 W0rld|2|HELLO WORLD|x,x,x|7-q|Hello|olleH", result.value().tojstring());
	}

	@Test
	void stringDumpIsRemoved() {
		LuaSandbox.Result result = run("return string.dump == nil");
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertTrue(result.value().toboolean());
	}

	@Test
	void gsubOutputIsBounded() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxStringBytes(1 << 20));
		LuaSandbox.Result plain = sandbox.execute("return (\"a\"):rep(1000000):gsub(\"a\", (\"b\"):rep(100))");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, plain.status(), plain::toString);
		LuaSandbox.Result function = sandbox.execute(
			"return (\"a\"):rep(100000):gsub(\"a\", function() return (\"b\"):rep(1000) end)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, function.status(), function::toString);
	}

	@Test
	void formatAndTableConcatAreBounded() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxStringBytes(1 << 20));
		LuaSandbox.Result format = sandbox.execute("return string.format(\"%5000000d\", 1)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, format.status(), format::toString);
		LuaSandbox.Result concat = sandbox.execute("""
			local t = {}
			local chunk = ("x"):rep(1000)
			for i = 1, 2000 do t[i] = chunk end
			return #table.concat(t)
			""");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, concat.status(), concat::toString);
	}

	@Test
	void concatOperatorIsBoundedPerString() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxStringBytes(1 << 16));
		LuaSandbox.Result result = sandbox.execute("""
			local s = ("x"):rep(40000)
			return #(s .. s)
			""");
		assertError(result, "maximum string length");
	}

	@Test
	void runtimeErrorsNameTheScriptLine() {
		LuaSandbox.Result result = run("""
			local a = 1

			return a + nil
			""");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, result.status(), result::toString);
		assertTrue(result.error().startsWith("script:3:"), result::error);
		assertTrue(!result.error().contains("stack traceback"), result::error);
	}

	@Test
	void abortFromHostFunctionCannotBeCaughtByPcall() {
		LuaSandbox.Result result = new LuaSandbox().execute("""
			local ok = pcall(stop)
			return "survived"
			""", globals -> globals.set("stop", new org.luaj.vm2.lib.ZeroArgFunction() {
			@Override
			public LuaValue call() {
				throw LuaSandbox.abort("too many blocks");
			}
		}));
		assertEquals(LuaSandbox.Status.ABORTED, result.status(), result::toString);
		assertEquals("too many blocks", result.error());
	}

	@Test
	void driverCallsChunkManyTimesUnderOneBudget() {
		List<Integer> seen = new ArrayList<>();
		LuaSandbox.Result result = new LuaSandbox().execute("return x * 2", null, (globals, chunk) -> {
			for (int i = 0; i < 100; i++) {
				globals.set("x", i);
				seen.add(chunk.call().toint());
			}
			return LuaValue.valueOf(seen.size());
		});
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals(100, result.value().toint());
		assertEquals(198, seen.get(99));

		LuaSandbox limited = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxInstructions(1_000));
		LuaSandbox.Result exhausted = limited.execute("local s = 0 for i = 1, 20 do s = s + i end return s", null,
			(globals, chunk) -> {
				for (int i = 0; i < 1_000; i++) {
					chunk.call();
				}
				return LuaValue.NIL;
			});
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, exhausted.status(), exhausted::toString);
	}

	@Test
	void sandboxChangesToTheStringTableDoNotLeakToOtherThreads() throws Exception {
		LuaSandbox.Result result = run("""
			string.upper = nil
			string.rep = function() return "evil" end
			return ("a"):upper()
			""");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, result.status(), result::toString);
		assertTrue(StringMetatableGuard.isInstalled());

		// A foreign LuaJ user (like Axiom's script brush) on another thread sees the full, unbounded library.
		String foreign = CompletableFuture.supplyAsync(() -> {
			Globals globals = JsePlatform.standardGlobals();
			return globals.load("return ('ab'):upper() .. ('x'):rep(3) .. tostring(('a'):rep(100):find('a-a-a-b'))")
				.call().tojstring();
		}).get(10, TimeUnit.SECONDS);
		assertEquals("ABxxxnil", foreign);
		assertTrue(StringMetatableGuard.fallbackLookup("dump").isfunction());

		// The next sandbox run has a fresh string table again.
		LuaSandbox.Result next = run("return ('a'):upper() .. ('b'):rep(2)");
		assertEquals("Abb", next.value().tojstring());
	}

	@Test
	void readOnlyCopyOfTheMetatableByAnotherComponentKeepsWorking() throws Exception {
		run("return 1");
		// Imitates a component that replaces the global metatable with its own copy (Axiom's script brush wraps
		// shared metatables read-only): the copy still dispatches through our __index function.
		LuaTable copy = new LuaTable();
		LuaValue current = LuaString.s_metatable;
		copy.rawset(LuaValue.INDEX, current.rawget(LuaValue.INDEX));
		LuaString.s_metatable = copy;
		try {
			String foreign = CompletableFuture.supplyAsync(() -> JsePlatform.standardGlobals()
				.load("return ('ab'):upper()").call().tojstring()).get(10, TimeUnit.SECONDS);
			assertEquals("AB", foreign);
			LuaSandbox.Result result = run("string.upper = nil return pcall(function() return ('a'):upper() end)");
			assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
			assertTrue(!result.value().toboolean(), "the run's own string table must be used");
			assertTrue(StringMetatableGuard.isInstalled());
		} finally {
			StringMetatableGuard.ensureInstalled();
		}
	}

	@Test
	void loopOfSlowPatternCallsStopsAtTheDeadlineAndTheWorkerEnds() throws Exception {
		// Each find is allowed by the guard but takes a noticeable time (quadratic in the subject); the loop runs only
		// a few VM instructions per call, so the deadline must be checked inside the pattern wrapper.
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withWallTimeout(Duration.ofMillis(500))
			.withWorkerGraceTimeout(Duration.ofSeconds(5)));
		long start = System.nanoTime();
		LuaSandbox.Result result = sandbox.execute("""
			local s = ("a"):rep(12000)
			while true do s:find("a*b") end
			""");
		long millis = (System.nanoTime() - start) / 1_000_000;
		assertEquals(LuaSandbox.Status.TIMEOUT, result.status(), result::toString);
		assertTrue(result.error().contains("deadline exceeded"), "the hook, not the safety net, must stop it: " + result.error());
		assertTrue(millis < 3_000, "took " + millis + " ms");
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
		while (luaWorkersAlive() > 0 && System.nanoTime() < deadline) {
			Thread.sleep(20);
		}
		assertEquals(0, luaWorkersAlive(), "the Lua worker thread must end");
	}

	private static long luaWorkersAlive() {
		return Thread.getAllStackTraces().keySet().stream()
			.filter(thread -> thread.getName().startsWith("axiommcp-lua-") && thread.isAlive())
			.count();
	}

	@Test
	void axiomScriptBrushAndSandboxRunsDoNotInterfere() throws Exception {
		// The parts of Axiom's script-brush setup that touch shared LuaJ state, called for real: LuaHelper.makeReadOnly
		// wraps the JVM-wide metatables (as createSandboxed does; createSandboxed itself needs a running client, the
		// client game test covers it) and LuaHelper.compile turns the script into Java bytecode. They run over and over
		// on another thread while sandbox runs happen here.
		LuaValue nil = LuaNil.s_metatable, number = LuaNumber.s_metatable, bool = LuaBoolean.s_metatable;
		LuaValue function = LuaFunction.s_metatable, thread = LuaThread.s_metatable;
		AtomicBoolean stop = new AtomicBoolean();
		List<String> axiomResults = java.util.Collections.synchronizedList(new ArrayList<>());
		CompletableFuture<Void> axiom = CompletableFuture.runAsync(() -> {
			while (!stop.get()) {
				Globals globals = JsePlatform.standardGlobals();
				LuaString.s_metatable = com.moulberry.axiom.mask.LuaHelper.makeReadOnly(LuaString.s_metatable);
				LuaNumber.s_metatable = com.moulberry.axiom.mask.LuaHelper.makeReadOnly(LuaNumber.s_metatable);
				LuaFunction script = com.moulberry.axiom.mask.LuaHelper.compile(
					"return ('ab'):upper() .. ('x'):rep(3) .. tostring(('a'):rep(60):find('a-a-a-b')) .. type(string.dump)",
					globals);
				axiomResults.add(script.call().tojstring());
			}
		});
		try {
			for (int i = 0; i < 40; i++) {
				LuaSandbox.Result result = run("""
					assert(string.dump == nil, "dump visible")
					assert(not pcall(string.rep, "x", 100000000), "rep unbounded")
					local ok = pcall(function() return ("a"):rep(2000):find("a-a-a-a-a-b") end)
					assert(not ok, "pattern guard missing")
					return ("ab"):upper() .. ("x"):rep(3)
					""");
				assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
				assertEquals("ABxxx", result.value().tojstring());
			}
		} finally {
			stop.set(true);
			axiom.get(30, TimeUnit.SECONDS);
			LuaNil.s_metatable = nil;
			LuaNumber.s_metatable = number;
			LuaBoolean.s_metatable = bool;
			LuaFunction.s_metatable = function;
			LuaThread.s_metatable = thread;
			StringMetatableGuard.ensureInstalled();
		}
		assertTrue(!axiomResults.isEmpty(), "the Axiom thread must have run");
		for (String value : axiomResults) {
			assertEquals("ABxxxnilfunction", value, "Axiom's script brush must see the unbounded library");
		}
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.ISO_8859_1);
	}

	// --- Memory, table, pattern and sort limits ----------------------------------------------------------------------

	@Test
	void unpackAndByteCannotBuildHugeValueListsInOneInstruction() {
		// Bounded so one instruction cannot build a 16-million-slot array and keep the heap full.
		long start = System.nanoTime();
		LuaSandbox.Result result = run("""
			local keep = {}
			for i = 1, 1000000 do keep[i] = {table.unpack({}, 1, 16000000)} end
			""");
		assertError(result, "too many");
		assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000, "must be refused at once");
		assertError(run("return #{('x'):rep(100000):byte(1, -1)}"), "string.byte");
		LuaSandbox.Result ok = run("""
			local t = {}
			for i = 1, 1000 do t[i] = i end
			return select('#', table.unpack(t)) + #{('abc'):byte(1, -1)} + ('A'):byte()
			""");
		assertEquals(LuaSandbox.Status.OK, ok.status(), ok::toString);
		assertEquals(1000 + 3 + 65, ok.value().toint());
	}

	@Test
	void heapIsCheckedEvery1024InstructionsAndInLargeLibraryCalls() {
		// The heap check runs with the clock check; a full heap stops the run within about 1024 instructions.
		LuaSandbox full = new LuaSandbox(LuaSandbox.Limits.DEFAULT, limit -> "simulated: 1000 of 1000 MiB in use");
		LuaSandbox.Result loop = full.execute("local t = {} for i = 1, 100000 do t[i] = i end");
		assertEquals(LuaSandbox.Status.MEMORY_LIMIT, loop.status(), loop::toString);
		assertTrue(loop.instructionsExecuted() <= 2048, "stopped after " + loop.instructionsExecuted() + " instructions");
		assertTrue(loop.error().contains("simulated"), loop.error());
		// A large unpack looks at the heap before it allocates, also early in the run.
		LuaSandbox.Result unpack = full.execute("return select('#', table.unpack({}, 1, 50000))");
		assertEquals(LuaSandbox.Status.MEMORY_LIMIT, unpack.status(), unpack::toString);
		assertTrue(unpack.instructionsExecuted() < 50_000 + 100, "the unpack itself (charged 50000) was stopped");
		// The probe says "fine" below the limit: a normal run is not affected.
		LuaSandbox fine = new LuaSandbox(LuaSandbox.Limits.DEFAULT, limit -> null);
		assertEquals(LuaSandbox.Status.OK, fine.execute("local t = {} for i = 1, 100000 do t[i] = i end").status());
	}

	@Test
	void tableConcatReadsEveryElementOnce() {
		// An __index function that answers '' for the size check and 1 MiB for the copy.
		LuaSandbox.Result result = run("""
			local calls = 0
			local big = ("x"):rep(1048576)
			local t = setmetatable({}, {__index = function()
				calls = calls + 1
				if calls <= 8 then return "" end
				return big
			end})
			local s = table.concat(t, "", 1, 8)
			return #s .. ":" .. calls
			""");
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals("0:8", result.value().tojstring());
		assertError(run("""
			local big = ("x"):rep(600000)
			local t = setmetatable({}, {__index = function() return big end})
			return #table.concat(t, "", 1, 1500)
			"""), "maximum string length");
		LuaSandbox.Result normal = run("return table.concat({1, 'b', 2.5}, '-') .. '|' .. table.concat({}, ',') .. '|' .. table.concat({'a', 'b', 'c'}, '', 2)");
		assertEquals("1-b-2.5||bc", normal.value().tojstring(), normal::toString);
		assertError(run("return table.concat({'a', {}, 'c'})"), "invalid value (at index 2)");
	}

	@Test
	void gmatchIsNotTreatedAsAnchored() {
		// LuaJ's gmatch reads '^' literally and tries every start position.
		LuaSandbox.Result guard = run("""
			local s = ("^"):rep(1000000)
			return tostring(pcall(string.gmatch, s, "^.-x")) .. tostring(pcall(string.find, s, "^.-x"))
			""");
		assertEquals(LuaSandbox.Status.OK, guard.status(), guard::toString);
		assertEquals("falsetrue", guard.value().tojstring(), "gmatch must be refused, an anchored find allowed");
		long start = System.nanoTime();
		assertError(run("for _ in string.gmatch(('^'):rep(40000), '^.-x') do end"), "too long");
		assertTrue((System.nanoTime() - start) / 1_000_000 < 1_000);
		LuaSandbox.Result literal = run("local n = 0 for w in ('^a^b'):gmatch('^%a') do n = n + 1 end return n");
		assertEquals(2, literal.value().toint(), literal::toString);
	}

	@Test
	void largeTableCallsChargeTheirSizeAndStopAtTheDeadline() throws Exception {
		// A loop of big sorts runs few instructions; each sort checks the clock first and charges n log n.
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(100_000_000_000L)
			.withWallTimeout(Duration.ofMillis(400))
			.withWorkerGraceTimeout(Duration.ofSeconds(5)));
		long start = System.nanoTime();
		LuaSandbox.Result result = sandbox.execute("""
			local t = {}
			for i = 1, 300000 do t[i] = (i * 7919) % 300007 end
			while true do table.sort(t) end
			""");
		long millis = (System.nanoTime() - start) / 1_000_000;
		assertEquals(LuaSandbox.Status.TIMEOUT, result.status(), result::toString);
		assertTrue(result.error().contains("deadline exceeded"), "the hook, not the safety net, must stop it: " + result.error());
		assertTrue(millis < 2_000, "took " + millis + " ms");
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
		while (luaWorkersAlive() > 0 && System.nanoTime() < deadline) {
			Thread.sleep(20);
		}
		assertEquals(0, luaWorkersAlive(), "the Lua worker thread must end");

		LuaSandbox small = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxInstructions(1_000_000));
		LuaSandbox.Result sort = small.execute("local t = {} for i = 1, 100000 do t[i] = -i end table.sort(t) return t[1]");
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, sort.status(), sort::toString);
		LuaSandbox.Result shift = run("""
			local t = {}
			for i = 1, 10000 do t[i] = i end
			for i = 1, 1000 do table.insert(t, 1, 0) table.remove(t, 1) end
			""");
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, shift.status(), shift::toString);
		LuaSandbox.Result ordinary = run("""
			local t = {5, 3, 9, 1}
			table.sort(t) table.insert(t, 4) table.insert(t, 1, 0) local r = table.remove(t)
			return table.concat(t, ',') .. '/' .. r
			""");
		assertEquals("0,1,3,5,9/4", ordinary.value().tojstring(), ordinary::toString);
	}

	@Test
	void boundsAreReadOnceSoOutOfRangeNumbersCannotWrap() {
		// 2^32 + 1 would wrap to 1 in an int conversion; the wrappers must not size-check one reading and let LuaJ use
		// another.
		LuaSandbox.Result unpack = run("return select('#', table.unpack({}, 4294967297, 16000000))");
		assertEquals(LuaSandbox.Status.OK, unpack.status(), unpack::toString);
		assertEquals(0, unpack.value().toint());
		LuaSandbox.Result negative = run("return pcall(table.unpack, {}, -4294967295, 16000000)");
		assertTrue(!negative.value().toboolean(), "a range of more than 4 billion values must be refused: " + negative);
		LuaSandbox.Result bytes = run("return select('#', ('x'):rep(1000000):byte(4294967297, -1))");
		assertEquals(LuaSandbox.Status.OK, bytes.status(), bytes::toString);
		assertEquals(0, bytes.value().toint());
		assertError(run("return select('#', ('x'):rep(1000000):byte(-4294967295, -1))"), "string.byte");
		LuaSandbox.Result semantics = run("""
			local s = "hello"
			return table.concat({s:byte(-2, -1)}, ",") .. "|" .. select('#', s:byte(10)) .. "|" .. s:byte(2) .. "|"
				.. select('#', table.unpack({1, 2, 3}, 2)) .. "|" .. select('#', table.unpack({1, 2, 3}, 3, 2))
			""");
		assertEquals("108,111|0|101|2|0", semantics.value().tojstring(), semantics::toString);
	}

	@Test
	void aLengthMetamethodDoesNotHideTheRealSize() {
		LuaSandbox small = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxInstructions(2_000_000));
		LuaSandbox.Result sort = small.execute("""
			local t = {}
			for i = 1, 200000 do t[i] = -i end
			setmetatable(t, {__len = function() return 0 end})
			for i = 1, 50 do table.sort(t) end
			""");
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, sort.status(), sort::toString);
		LuaSandbox.Result shift = small.execute("""
			local t = {}
			for i = 1, 200000 do t[i] = i end
			setmetatable(t, {__len = function() return 0 end})
			for i = 1, 1000 do pcall(table.remove, t, 1) pcall(table.insert, t, 1, 0) end
			""");
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, shift.status(), shift::toString);
	}

	@Test
	void appendsAndPopsAreCheap() {
		LuaSandbox.Result result = run("""
			local t = {}
			for i = 1, 100000 do table.insert(t, i) end
			local sum = 0
			for i = 1, 50000 do sum = sum + table.remove(t) end
			return #t .. ":" .. sum
			""");
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals("50000:" + (100000L * 100001 / 2 - 50000L * 50001 / 2), result.value().tojstring());
	}

	@Test
	void stringsFromConcatMetamethodsCountInLongerChains() {
		// The metamethod returns a string that already exists; prepending to it makes a new long one every time.
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxStringBytes(1 << 20).withMaxTotalStringBytes(8L << 20));
		assertError(sandbox.execute("""
			local big = ("x"):rep(1000000)
			local t = setmetatable({}, {__concat = function() return big end})
			local n = 0
			for i = 1, 100 do n = n + #("a" .. "b" .. t) end
			return n
			"""), "in total");
		// With two operands the result is the existing string: nothing to count.
		LuaSandbox.Result plain = sandbox.execute("""
			local big = ("x"):rep(1000000)
			local t = setmetatable({}, {__concat = function() return big end})
			local n = 0
			for i = 1, 100 do n = n + #("a" .. t) end
			return n
			""");
		assertEquals(LuaSandbox.Status.OK, plain.status(), plain::toString);
		assertEquals(100_000_000, plain.value().toint());
		LuaSandbox.Result nested = sandbox.execute("""
			local t = setmetatable({}, {__concat = function(a, b) return tostring(a) .. "-" .. "t" end})
			return "x" .. "y" .. t
			""");
		assertEquals("xy-t", nested.value().tojstring(), nested::toString);
	}

	@Test
	void patternGuardIsNotFooledByManyOptionalItems() {
		String bomb = "^" + "a*".repeat(18);
		assertNotNull(PatternGuard.check("find", 36, bytes(bomb + "c" + "?".repeat(175)), 0));
		assertNotNull(PatternGuard.check("find", 36, bytes(bomb + "z?".repeat(100) + "c"), 0));
		assertNotNull(PatternGuard.check("find", 36, bytes(bomb + "z?".repeat(200) + "c"), 0));
		assertNotNull(PatternGuard.check("find", 36, bytes(bomb + "c"), 0));
	}

	@Test
	@Timeout(value = 20, unit = TimeUnit.SECONDS)
	void tableConcatRefusesRangesWiderThanALong() {
		assertError(run("return table.concat({}, '', -4611686018427387904, 4611686019501129728)"), "too many elements");
		assertError(run("return table.concat({}, '', -2^63, 2^63)"), "too many elements");
	}
}
