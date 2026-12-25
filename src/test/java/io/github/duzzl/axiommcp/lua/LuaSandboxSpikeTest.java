package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LuaSandboxSpikeTest {

	@Test
	void infiniteLoopStoppedByWallDeadlineWithinOneSecond() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(Long.MAX_VALUE)
			.withWallTimeout(Duration.ofMillis(200))
			.withWorkerGraceTimeout(Duration.ofMillis(200)));

		long before = System.nanoTime();
		LuaSandbox.Result result = sandbox.execute("while true do end");
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before);

		assertEquals(LuaSandbox.Status.TIMEOUT, result.status(), () -> "Unexpected result: " + result);
		assertNotNull(result.error());
		assertTrue(result.error().toLowerCase().contains("deadline") || result.error().toLowerCase().contains("timed out"),
			() -> "Expected clear timeout error, got: " + result.error());
		assertTrue(elapsedMs < 1_000, () -> "Expected stop within 1 s, took " + elapsedMs + " ms");
		assertTrue(result.instructionsExecuted() > 0, "Hook should have counted instructions");
	}

	@Test
	void infiniteLoopStoppedByInstructionBudget() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(50_000L)
			.withWallTimeout(Duration.ofSeconds(5)));

		LuaSandbox.Result result = sandbox.execute("while true do end");

		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, result.status(), () -> "Unexpected result: " + result);
		assertNotNull(result.error());
		assertTrue(result.error().contains("instruction budget"), () -> "Unexpected error: " + result.error());
		assertEquals(50_001L, result.instructionsExecuted());
	}

	@Test
	void pcallCannotSwallowInstructionOrDeadlineAbort() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(50_000L)
			.withWallTimeout(Duration.ofSeconds(2)));

		String script = """
			while true do
				pcall(function()
					while true do end
				end)
			end
			""";
		LuaSandbox.Result result = sandbox.execute(script);
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, result.status(), () -> "Unexpected result: " + result);

		String xpcallScript = """
			while true do
				xpcall(function()
					while true do end
				end, function(err) return err end)
			end
			""";
		LuaSandbox.Result xpcallResult = sandbox.execute(xpcallScript);
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, xpcallResult.status(),
			() -> "Unexpected xpcall result: " + xpcallResult);
	}

	@Test
	void deepRecursionFailsCleanlyViaCallDepthLimit() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxCallDepth(200)
			.withMaxInstructions(1_000_000L));

		LuaSandbox.Result result = sandbox.execute("local function f() return f() + 1 end f()");

		assertEquals(LuaSandbox.Status.CALL_DEPTH_LIMIT, result.status(), () -> "Unexpected result: " + result);
		assertNotNull(result.error());
		assertTrue(result.error().toLowerCase().contains("call depth"), () -> "Unexpected error: " + result.error());
	}

	@Test
	void deepRecursionCatchesJvmStackOverflowErrorCleanlyWhenDepthGuardDisabled() {
		// Disable the hook's call-depth check to verify raw JVM StackOverflowError is still caught and converted.
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxCallDepth(0)
			.withMaxInstructions(10_000_000L)
			.withWallTimeout(Duration.ofSeconds(5)));

		LuaSandbox.Result result = sandbox.execute("local function f() return f() + 1 end f()");

		assertEquals(LuaSandbox.Status.CALL_DEPTH_LIMIT, result.status(), () -> "Unexpected result: " + result);
		assertNotNull(result.error());
		assertTrue(result.error().toLowerCase().contains("stack overflow"), () -> "Unexpected error: " + result.error());
	}

	@Test
	void bigTableAndStringAllocationLoopsStoppedByBudget() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(200_000L)
			.withWallTimeout(Duration.ofSeconds(2)));

		LuaSandbox.Result tableResult = sandbox.execute("""
			local t = {}
			local i = 0
			while true do
				i = i + 1
				t[i] = {i, i * 2, i * 3, "entry_" .. i}
			end
			""");
		assertEquals(LuaSandbox.Status.INSTRUCTION_LIMIT, tableResult.status(),
			() -> "Unexpected table loop result: " + tableResult);

		LuaSandbox.Result stringResult = sandbox.execute("""
			local s = ""
			for i = 1, 10000000 do
				s = s .. "abcdefgh"
			end
			return #s
			""");
		// The cumulative string budget (64 MiB) stops this loop before the instruction budget does.
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, stringResult.status(),
			() -> "Unexpected string loop result: " + stringResult);
		assertTrue(stringResult.error().startsWith("script:3: "), stringResult::error);
		assertTrue(stringResult.error().contains("bytes of strings in total"), stringResult::error);
	}

	@Test
	void normalScriptComputesResultAndCapturesPrintOutput() {
		LuaSandbox sandbox = new LuaSandbox();

		String script = """
			local sum = 0
			local items = {}
			for i = 1, 10 do
				local v = math.floor(math.sqrt(i * i))
				sum = sum + v
				table.insert(items, tostring(v))
			end
			local masked = bit32.band(0xFF, 0x0F)
			print("items:", table.concat(items, ","))
			print("tag:", ("axiom"):upper(), masked)
			return sum + masked
			""";

		LuaSandbox.Result result = sandbox.execute(script);

		assertTrue(result.isSuccess(), () -> "Expected success, got: " + result);
		assertEquals(55 + 15, result.value().checkint());
		assertEquals("items:\t1,2,3,4,5,6,7,8,9,10\ntag:\tAXIOM\t15\n", result.output());
		assertTrue(result.instructionsExecuted() > 0);
	}

	@Test
	void syntaxAndRuntimeErrorsFailCleanly() {
		LuaSandbox sandbox = new LuaSandbox();

		LuaSandbox.Result syntaxErr = sandbox.execute("local x = (");
		assertEquals(LuaSandbox.Status.SYNTAX_ERROR, syntaxErr.status(), () -> "Unexpected: " + syntaxErr);
		assertNotNull(syntaxErr.error());

		LuaSandbox.Result binaryChunk = sandbox.execute("\u001bLuaR\u0000\u0001\u0004\u0004\u0004\u0008\u0000");
		assertEquals(LuaSandbox.Status.SYNTAX_ERROR, binaryChunk.status(), () -> "Binary chunk should be rejected: " + binaryChunk);

		LuaSandbox.Result runtimeErr = sandbox.execute("local t = nil; return t.missing");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, runtimeErr.status(), () -> "Unexpected: " + runtimeErr);
		assertNotNull(runtimeErr.error());
		assertTrue(runtimeErr.error().toLowerCase().contains("index"), () -> "Unexpected error: " + runtimeErr.error());
	}

	@Test
	void forbiddenGlobalsAndPrimitiveMetatablesAreHidden() {
		LuaSandbox sandbox = new LuaSandbox();

		StringBuilder checkScript = new StringBuilder();
		checkScript.append("local failures = {}\n");
		for (String name : LuaSandbox.FORBIDDEN_GLOBALS) {
			checkScript.append("if ").append(name).append(" ~= nil then table.insert(failures, '")
				.append(name).append("') end\n");
			checkScript.append("if _G['").append(name).append("'] ~= nil then table.insert(failures, '_G.")
				.append(name).append("') end\n");
		}
		checkScript.append("""
			if string.dump ~= nil then table.insert(failures, 'string.dump') end
			if getmetatable("") ~= nil then table.insert(failures, 'getmetatable(string)') end
			if getmetatable(123) ~= nil then table.insert(failures, 'getmetatable(number)') end
			if getmetatable(true) ~= nil then table.insert(failures, 'getmetatable(boolean)') end
			if getmetatable(print) ~= nil then table.insert(failures, 'getmetatable(function)') end
			-- Table metatables must still work normally.
			local t = setmetatable({}, { __index = function() return 42 end })
			if t.answer ~= 42 then table.insert(failures, 'table_metatable_broken') end
			if getmetatable(t) == nil then table.insert(failures, 'table_getmetatable_broken') end
			return table.concat(failures, ",")
			""");

		LuaSandbox.Result result = sandbox.execute(checkScript.toString());

		assertTrue(result.isSuccess(), () -> "Unexpected failure: " + result);
		assertEquals("", result.value().checkjstring(),
			() -> "Forbidden globals or metatables leaked: " + result.value().checkjstring());
	}

	@Test
	void stringRepHugeCountsAreLimitedWithoutOomOrOverflow() {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT.withMaxStringBytes(65_536));

		// Normal calls work via both string.rep (with optional Lua 5.2 separator) and string colon syntax.
		LuaSandbox.Result normal = sandbox.execute("return string.rep('ab', 3) .. '|' .. ('xy'):rep(2) .. '|' .. string.rep('a', 3, ',')");
		assertTrue(normal.isSuccess(), () -> "Unexpected failure: " + normal);
		assertEquals("ababab|xyxy|a,a,a", normal.value().checkjstring());

		// Negative and zero counts return empty string (instead of LuaJ's NegativeArraySizeException).
		LuaSandbox.Result nonPositive = sandbox.execute("return string.rep('a', -5) .. string.rep('a', 0)");
		assertTrue(nonPositive.isSuccess(), () -> "Unexpected failure: " + nonPositive);
		assertEquals("", nonPositive.value().checkjstring());

		// Huge count via string.rep is blocked cleanly before allocating.
		LuaSandbox.Result hugeDirect = sandbox.execute("return string.rep('a', 1000000000)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, hugeDirect.status(), () -> "Unexpected: " + hugeDirect);
		assertTrue(hugeDirect.error().contains("maximum allowed length"), () -> "Unexpected error: " + hugeDirect.error());

		// Huge count via colon method ("a"):rep(...) is ALSO blocked via thread-aware LuaString.s_metatable.
		LuaSandbox.Result hugeColon = sandbox.execute("return ('a'):rep(1000000000)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, hugeColon.status(), () -> "Unexpected: " + hugeColon);
		assertTrue(hugeColon.error().contains("maximum allowed length"), () -> "Unexpected error: " + hugeColon.error());

		// Integer multiplication overflow case: 2 * 1_500_000_000 overflows 32-bit int to negative.
		LuaSandbox.Result intOverflow = sandbox.execute("return string.rep('ab', 1500000000)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, intOverflow.status(), () -> "Unexpected: " + intOverflow);
		assertTrue(intOverflow.error().contains("maximum allowed length"), () -> "Unexpected error: " + intOverflow.error());

		// math.huge repeat count is blocked cleanly.
		LuaSandbox.Result infinite = sandbox.execute("return string.rep('a', math.huge)");
		assertEquals(LuaSandbox.Status.RUNTIME_ERROR, infinite.status(), () -> "Unexpected: " + infinite);
		assertTrue(infinite.error().contains("maximum allowed length"), () -> "Unexpected error: " + infinite.error());
	}

	@Test
	void workerThreadTimeoutActsAsSecondSafetyNetWhenHookCannotFire() throws InterruptedException {
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withWallTimeout(Duration.ofMillis(100))
			.withWorkerGraceTimeout(Duration.ofMillis(100)));

		CountDownLatch workerEntered = new CountDownLatch(1);
		AtomicBoolean workerInterrupted = new AtomicBoolean(false);
		CountDownLatch workerExited = new CountDownLatch(1);

		// Simulate a Java host function that blocks without returning to the Lua VM (so onInstruction never fires).
		LuaSandbox.Result result = sandbox.execute("blocking_java_call()", globals ->
			globals.set("blocking_java_call", new ZeroArgFunction() {
				@Override
				public LuaValue call() {
					workerEntered.countDown();
					try {
						Thread.sleep(10_000);
					} catch (InterruptedException e) {
						workerInterrupted.set(true);
					} finally {
						workerExited.countDown();
					}
					return LuaValue.NIL;
				}
			})
		);

		assertTrue(workerEntered.await(1, TimeUnit.SECONDS), "Worker should have entered Java call");
		assertEquals(LuaSandbox.Status.TIMEOUT, result.status(), () -> "Unexpected result: " + result);
		assertTrue(result.error().contains("worker safety net"), () -> "Unexpected error: " + result.error());
		assertTrue(workerExited.await(1, TimeUnit.SECONDS), "Interrupted worker should exit promptly");
		assertTrue(workerInterrupted.get(), "Worker thread should have been interrupted by safety net");
	}

	@Test
	void measureHookOverheadForTenMillionInstructions() {
		// Each numeric-for iteration executes 2 Lua VM instructions (ADD + FORLOOP), so 5,000,000 iterations ~= 10M
		// instructions. Verify the exact count from SandboxDebugLib.
		String loopScript = """
			local s = 0
			for i = 1, 5000000 do
				s = s + i
			end
			return s
			""";

		LuaSandbox benchmarkSandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
			.withMaxInstructions(20_000_000L)
			.withWallTimeout(Duration.ofSeconds(15)));

		// Warm up JIT for all three modes.
		for (int i = 0; i < 3; i++) {
			assertTrue(benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.NONE).isSuccess());
			assertTrue(benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.FAST).isSuccess());
			assertTrue(benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.WITH_SUPER_CALLSTACK).isSuccess());
		}

		// Measure steady-state runs (median of 3 runs each).
		long[] noneNs = new long[3];
		long[] fastNs = new long[3];
		long[] superNs = new long[3];
		long measuredInstructions = 0;

		for (int i = 0; i < 3; i++) {
			LuaSandbox.Result rNone = benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.NONE);
			LuaSandbox.Result rFast = benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.FAST);
			LuaSandbox.Result rSuper = benchmarkSandbox.executeInternal(loopScript, null, LuaSandbox.HookMode.WITH_SUPER_CALLSTACK);

			assertTrue(rNone.isSuccess());
			assertTrue(rFast.isSuccess());
			assertTrue(rSuper.isSuccess());
			assertEquals(rNone.value().todouble(), rFast.value().todouble());
			assertEquals(rNone.value().todouble(), rSuper.value().todouble());

			noneNs[i] = rNone.elapsedNanos();
			fastNs[i] = rFast.elapsedNanos();
			superNs[i] = rSuper.elapsedNanos();
			measuredInstructions = rFast.instructionsExecuted();
		}

		java.util.Arrays.sort(noneNs);
		java.util.Arrays.sort(fastNs);
		java.util.Arrays.sort(superNs);

		double noneMs = noneNs[1] / 1_000_000.0;
		double fastMs = fastNs[1] / 1_000_000.0;
		double superMs = superNs[1] / 1_000_000.0;

		System.out.printf(
			Locale.ROOT,
			"LuaSandbox 10M-instruction benchmark (actual instructions=%d):%n"
				+ "  NONE (no DebugLib):              %.2f ms (%.2f ns/instr)%n"
				+ "  FAST (SandboxDebugLib):          %.2f ms (%.2f ns/instr, +%.1f%% overhead)%n"
				+ "  WITH_SUPER_CALLSTACK (sync):     %.2f ms (%.2f ns/instr, +%.1f%% overhead)%n",
			measuredInstructions,
			noneMs, (double) noneNs[1] / measuredInstructions,
			fastMs, (double) fastNs[1] / measuredInstructions, ((fastMs - noneMs) / noneMs) * 100.0,
			superMs, (double) superNs[1] / measuredInstructions, ((superMs - noneMs) / noneMs) * 100.0
		);

		long totalInstructions = measuredInstructions;
		assertTrue(totalInstructions >= 10_000_000L,
			() -> "Expected at least 10M instructions, executed " + totalInstructions);
		assertFalse(Double.isNaN(fastMs));
	}
}
