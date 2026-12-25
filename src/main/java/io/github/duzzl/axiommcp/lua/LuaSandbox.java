package io.github.duzzl.axiommcp.lua;

import org.luaj.vm2.Globals;
import org.luaj.vm2.Lua;
import org.luaj.vm2.LuaClosure;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaFunction;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.LibFunction;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.jse.JseMathLib;
import org.luaj.vm2.lib.jse.JseStringLib;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Sandboxed LuaJ interpreter runner for untrusted scripts.
 *
 * <p>Scripts are compiled with LuaJ's {@link LuaC} into interpreted {@link LuaClosure}s (never LuaJC JVM bytecode), so a
 * {@link DebugLib} subclass sees every VM instruction and call. It enforces an instruction budget, a wall-clock
 * deadline, a call-depth limit, string size budgets ({@link SandboxStrings}) and a heap check, and aborts with an
 * {@link Error} that {@code pcall} cannot catch. The {@code debug} table itself stays invisible to scripts.
 *
 * <p>Each run uses a dedicated daemon worker thread. The caller waits with a timeout as a second safety net, for the
 * case that a script blocks inside a Java function where the hook does not fire.
 *
 * <p>LuaJ's string metatable is JVM-wide and shared with Axiom's own script brush; see {@link StringMetatableGuard}.
 */
public final class LuaSandbox {

	/** Globals explicitly cleared from the script-visible environment. */
	public static final List<String> FORBIDDEN_GLOBALS = List.of(
		"dofile",
		"loadfile",
		"load",
		"loadstring",
		"require",
		"collectgarbage",
		"os",
		"io",
		"luajava",
		"debug",
		"package",
		"coroutine"
	);

	/** Bitmask for periodic clock and heap checks (every 1024 VM instructions). */
	private static final int DEADLINE_CHECK_MASK = 0x3FF;
	/** Share of the maximum heap in use (after garbage collection) at which a run is stopped. */
	private static final double HEAP_LIMIT = 0.92;
	/** How long the setup (customizer, compiling) may take before the run is given up. */
	private static final Duration SETUP_TIMEOUT = Duration.ofSeconds(60);
	/** Error messages that already name a source position, e.g. {@code script:3: ...}. */
	private static final Pattern HAS_POSITION = Pattern.compile("^[^\\s:]+:\\d+:.*", Pattern.DOTALL);

	/** LuaJ's debug-library position with the raw chunk name, e.g. {@code =script:3 } or {@code =script:3: }. */
	private static final Pattern RAW_POSITION = Pattern.compile("=?script:(\\d+):? ");

	private static final AtomicInteger WORKER_SEQ = new AtomicInteger(1);

	private final Limits limits;
	private final HeapProbe heap;

	public LuaSandbox() {
		this(Limits.DEFAULT);
	}

	public LuaSandbox(Limits limits) {
		this(limits, HeapProbe.JVM);
	}

	/** With a heap probe of the caller's choice (tests simulate a full heap). */
	LuaSandbox(Limits limits, HeapProbe heap) {
		this.limits = Objects.requireNonNull(limits, "limits");
		this.heap = Objects.requireNonNull(heap, "heap");
	}

	/** Tells whether the heap is so full that a run must stop; returns a description of the use, or null. */
	@FunctionalInterface
	interface HeapProbe {
		/** Raw heap use (garbage included) at which a run stops whatever the last collections left. */
		double RAW_CEILING = 0.97;

		String nearlyFull(double limit);

		/**
		 * The JVM's heap. {@code totalMemory - freeMemory} also counts garbage, so it is only a first filter: above the
		 * limit, the use the last garbage collections left behind (collection usage of the heap pools) decides, so a
		 * harmless script is not stopped just because the game is about to collect.
		 */
		HeapProbe JVM = limit -> {
			Runtime runtime = Runtime.getRuntime();
			long max = runtime.maxMemory();
			long used = runtime.totalMemory() - runtime.freeMemory();
			if (used <= limit * max) {
				return null;
			}
			long live = 0;
			boolean known = false;
			for (java.lang.management.MemoryPoolMXBean pool : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
				if (pool.getType() != java.lang.management.MemoryType.HEAP) {
					continue;
				}
				java.lang.management.MemoryUsage afterCollection = pool.getCollectionUsage();
				if (afterCollection != null) {
					live += afterCollection.getUsed();
					known = true;
				}
			}
			// Collection usage can lag behind a heap that fills with live data; near the very top raw use decides alone.
			if (known && live <= limit * max && used <= RAW_CEILING * max) {
				return null;
			}
			return ((known ? live : used) >> 20) + " of " + (max >> 20) + " MiB in use";
		};
	}

	public Limits limits() {
		return limits;
	}

	/**
	 * Execution resource limits for a sandbox run.
	 *
	 * @param maxStringBytes      longest string a script may build
	 * @param maxTotalStringBytes all strings built by string functions and concatenation over the run together
	 */
	public record Limits(
		long maxInstructions,
		Duration wallTimeout,
		Duration workerGraceTimeout,
		int maxCallDepth,
		int maxStringBytes,
		int maxPrintBytes,
		long maxTotalStringBytes
	) {
		public static final Limits DEFAULT = new Limits(
			5_000_000L,
			Duration.ofSeconds(1),
			Duration.ofMillis(250),
			256,
			1_048_576,
			65_536,
			64L * 1_048_576
		);

		public Limits {
			if (maxInstructions <= 0) {
				throw new IllegalArgumentException("maxInstructions must be positive");
			}
			Objects.requireNonNull(wallTimeout, "wallTimeout");
			if (wallTimeout.isNegative() || wallTimeout.isZero()) {
				throw new IllegalArgumentException("wallTimeout must be positive");
			}
			Objects.requireNonNull(workerGraceTimeout, "workerGraceTimeout");
			if (workerGraceTimeout.isNegative()) {
				throw new IllegalArgumentException("workerGraceTimeout must be non-negative");
			}
			if (maxStringBytes <= 0) {
				throw new IllegalArgumentException("maxStringBytes must be positive");
			}
			if (maxPrintBytes <= 0) {
				throw new IllegalArgumentException("maxPrintBytes must be positive");
			}
			if (maxTotalStringBytes < maxStringBytes) {
				throw new IllegalArgumentException("maxTotalStringBytes must be at least maxStringBytes");
			}
		}

		public Limits withMaxInstructions(long value) {
			return new Limits(value, wallTimeout, workerGraceTimeout, maxCallDepth, maxStringBytes, maxPrintBytes, maxTotalStringBytes);
		}

		public Limits withWallTimeout(Duration value) {
			return new Limits(maxInstructions, value, workerGraceTimeout, maxCallDepth, maxStringBytes, maxPrintBytes, maxTotalStringBytes);
		}

		public Limits withWorkerGraceTimeout(Duration value) {
			return new Limits(maxInstructions, wallTimeout, value, maxCallDepth, maxStringBytes, maxPrintBytes, maxTotalStringBytes);
		}

		public Limits withMaxCallDepth(int value) {
			return new Limits(maxInstructions, wallTimeout, workerGraceTimeout, value, maxStringBytes, maxPrintBytes, maxTotalStringBytes);
		}

		public Limits withMaxStringBytes(int value) {
			return new Limits(maxInstructions, wallTimeout, workerGraceTimeout, maxCallDepth, value, maxPrintBytes,
				Math.max(maxTotalStringBytes, value));
		}

		public Limits withMaxTotalStringBytes(long value) {
			return new Limits(maxInstructions, wallTimeout, workerGraceTimeout, maxCallDepth, maxStringBytes, maxPrintBytes, value);
		}
	}

	/** Outcome classification of a sandboxed Lua run. */
	public enum Status {
		OK,
		SYNTAX_ERROR,
		RUNTIME_ERROR,
		INSTRUCTION_LIMIT,
		TIMEOUT,
		CALL_DEPTH_LIMIT,
		MEMORY_LIMIT,
		CANCELLED,
		/** A host function stopped the run (for example a write limit), see {@link #abort}. */
		ABORTED
	}

	/** Immutable result of a sandboxed Lua run. */
	public record Result(
		Status status,
		LuaValue value,
		String output,
		String error,
		long instructionsExecuted,
		long elapsedNanos
	) {
		public boolean isSuccess() {
			return status == Status.OK;
		}
	}

	/**
	 * Runs the compiled chunk on the worker thread, under the same hook and limits. The default calls it once; a
	 * driver can call it many times (once per block position) and collect results.
	 */
	@FunctionalInterface
	public interface Driver {
		LuaValue run(Globals globals, LuaFunction chunk);
	}

	/** Package-private hook mode for benchmarking overhead in tests. */
	enum HookMode {
		/** Fast hook: enforces limits in onInstruction without synchronized super.onInstruction(). */
		FAST,
		/** Delegates to super.onInstruction() for every instruction (for overhead comparison). */
		WITH_SUPER_CALLSTACK,
		/** No DebugLib installed (baseline for overhead comparison only). */
		NONE
	}

	/**
	 * An error for host functions (registered by a customizer) that must stop the whole run, e.g. when a script writes
	 * more blocks than allowed. Unlike a {@link LuaError}, {@code pcall} cannot catch it.
	 */
	public static Error abort(String message) {
		return new SandboxAbortError(Status.ABORTED, message);
	}

	/** A deep copy of {@code table} that scripts can read but not change (safe to share between runs). */
	public static LuaTable readOnlyCopy(LuaValue table) {
		return StringMetatableGuard.readOnlyView(table);
	}

	public Result execute(String script) {
		return execute(script, null);
	}

	public Result execute(String script, Consumer<Globals> customizer) {
		return execute(script, customizer, null);
	}

	/**
	 * @param customizer runs on the worker before the script is compiled; adds host functions and variables
	 * @param driver     runs the compiled chunk; null calls it once
	 */
	public Result execute(String script, Consumer<Globals> customizer, Driver driver) {
		return executeInternal(script, customizer, driver, HookMode.FAST);
	}

	Result executeInternal(String script, Consumer<Globals> customizer, HookMode hookMode) {
		return executeInternal(script, customizer, null, hookMode);
	}

	private Result executeInternal(String script, Consumer<Globals> customizer, Driver driver, HookMode hookMode) {
		Objects.requireNonNull(script, "script");
		Objects.requireNonNull(hookMode, "hookMode");

		long submitNanos = System.nanoTime();
		BoundedOutputStream outputBuffer = new BoundedOutputStream(limits.maxPrintBytes());
		SandboxStrings strings = new SandboxStrings(limits.maxStringBytes(), limits.maxTotalStringBytes());
		SandboxDebugLib hook = hookMode == HookMode.NONE
			? null
			: new SandboxDebugLib(limits.maxInstructions(), limits.maxCallDepth(), strings, heap,
				hookMode == HookMode.WITH_SUPER_CALLSTACK);

		CompletableFuture<Long> started = new CompletableFuture<>();
		CompletableFuture<Result> future = new CompletableFuture<>();
		Thread worker = Thread.ofPlatform()
			.daemon(true)
			.name("axiommcp-lua-" + WORKER_SEQ.getAndIncrement())
			.unstarted(() -> runOnWorker(script, customizer, driver, hook, strings, outputBuffer, started, future));
		worker.start();

		long startNanos = submitNanos;
		try {
			// Setup (host customizer, compiling) is not part of the script's time budget, but is bounded as well.
			try {
				startNanos = started.get(SETUP_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
			} catch (ExecutionException e) {
				// The run failed or finished during setup; its result is (or will be) in the future.
				startNanos = System.nanoTime();
			}
			long waitNanos = limits.wallTimeout().toNanos() - (System.nanoTime() - startNanos);
			try {
				return future.get(Math.max(1, waitNanos), TimeUnit.NANOSECONDS);
			} catch (TimeoutException e) {
				// The wall limit has passed: tell the hook at once (it reads the flag on every instruction and in every
				// guarded library call), then give the worker the grace time to stop and report it.
				if (hook != null) {
					hook.stop(Status.TIMEOUT);
				}
			}
			return future.get(Math.max(1, limits.workerGraceTimeout().toNanos()), TimeUnit.NANOSECONDS);
		} catch (TimeoutException e) {
			// Signal the Java thread too (if blocked in an interruptible call). A worker stuck in a CPU-bound Java call
			// that ignores interrupts cannot be stopped (Thread.stop is gone); it is a daemon thread, and the pattern,
			// string and table guards keep such calls short.
			worker.interrupt();
			long elapsed = System.nanoTime() - startNanos;
			long instructions = hook != null ? hook.instructionsExecuted() : 0L;
			return new Result(
				Status.TIMEOUT,
				LuaValue.NIL,
				outputBuffer.snapshot(),
				"Lua execution timed out after " + limits.wallTimeout().toMillis()
					+ " ms (worker safety net triggered)",
				instructions,
				elapsed
			);
		} catch (InterruptedException e) {
			if (hook != null) {
				hook.cancel();
			}
			worker.interrupt();
			Thread.currentThread().interrupt();
			long elapsed = System.nanoTime() - startNanos;
			long instructions = hook != null ? hook.instructionsExecuted() : 0L;
			return new Result(
				Status.CANCELLED,
				LuaValue.NIL,
				outputBuffer.snapshot(),
				"Lua execution was cancelled",
				instructions,
				elapsed
			);
		} catch (ExecutionException e) {
			long elapsed = System.nanoTime() - startNanos;
			long instructions = hook != null ? hook.instructionsExecuted() : 0L;
			Throwable cause = e.getCause() != null ? e.getCause() : e;
			return new Result(
				Status.RUNTIME_ERROR,
				LuaValue.NIL,
				outputBuffer.snapshot(),
				"Unexpected sandbox failure: " + cause,
				instructions,
				elapsed
			);
		}
	}

	private void runOnWorker(
		String script,
		Consumer<Globals> customizer,
		Driver driver,
		SandboxDebugLib hook,
		SandboxStrings strings,
		BoundedOutputStream outputBuffer,
		CompletableFuture<Long> started,
		CompletableFuture<Result> future
	) {
		boolean compiling = true;
		long startNanos = System.nanoTime();
		try {
			Globals globals = createSandboxedGlobals(outputBuffer, hook, strings);
			LuaTable stringTable = globals.get("string").checktable();
			if (customizer != null) {
				customizer.accept(globals);
			}
			StringMetatableGuard.activate(stringTable);

			LuaValue chunk = globals.load(script, "=script");
			if (!(chunk instanceof LuaClosure closure)) {
				throw new IllegalStateException("Expected interpreted LuaClosure, got " + chunk.getClass().getName());
			}
			compiling = false;
			startNanos = System.nanoTime();
			if (hook != null) {
				hook.start(startNanos + limits.wallTimeout().toNanos());
			}
			started.complete(startNanos);

			LuaValue result = driver == null ? closure.call() : driver.run(globals, closure);
			future.complete(result(Status.OK, result, outputBuffer, null, hook, startNanos));
		} catch (SandboxAbortError e) {
			future.complete(result(e.status, LuaValue.NIL, outputBuffer, normalize(e.getMessage()), hook, startNanos));
		} catch (StackOverflowError e) {
			future.complete(result(Status.CALL_DEPTH_LIMIT, LuaValue.NIL, outputBuffer,
				"Lua stack overflow (excessive recursion)", hook, startNanos));
		} catch (OutOfMemoryError e) {
			future.complete(result(Status.MEMORY_LIMIT, LuaValue.NIL, outputBuffer,
				"Lua out of memory: " + (e.getMessage() != null ? e.getMessage() : "heap exhausted"), hook, startNanos));
		} catch (LuaError e) {
			Status status = compiling ? Status.SYNTAX_ERROR : Status.RUNTIME_ERROR;
			future.complete(result(status, LuaValue.NIL, outputBuffer, withLine(e.getMessage(), hook, compiling), hook, startNanos));
		} catch (Throwable t) {
			future.complete(result(Status.RUNTIME_ERROR, LuaValue.NIL, outputBuffer,
				withLine(t.getClass().getSimpleName() + ": " + t.getMessage(), hook, compiling), hook, startNanos));
		} finally {
			StringMetatableGuard.deactivate();
			started.complete(System.nanoTime());
		}
	}

	private static Result result(Status status, LuaValue value, BoundedOutputStream output, String error,
								 SandboxDebugLib hook, long startNanos) {
		long elapsed = System.nanoTime() - startNanos;
		long instructions = hook != null ? hook.instructionsExecuted() : 0L;
		return new Result(status, value, output.snapshot(), error, instructions, elapsed);
	}

	/** Prefixes a runtime error with the script line the VM was at, unless LuaJ already named a position. */
	private static String withLine(String message, SandboxDebugLib hook, boolean compiling) {
		String text = normalize(message);
		if (compiling || hook == null || HAS_POSITION.matcher(text).matches()) {
			return text;
		}
		int line = hook.lastLine();
		return line > 0 ? "script:" + line + ": " + text : text;
	}

	/**
	 * Drops LuaJ's Java stack traceback and rewrites its raw chunk position ({@code =script:3 msg}) to the usual
	 * {@code script:3: msg}.
	 */
	static String normalize(String message) {
		if (message == null) {
			return "error";
		}
		String text = message;
		int traceback = text.indexOf("\nstack traceback:");
		if (traceback >= 0) {
			text = text.substring(0, traceback);
		}
		text = RAW_POSITION.matcher(text).replaceAll("script:$1: ");
		return text.strip();
	}

	private Globals createSandboxedGlobals(BoundedOutputStream outputBuffer, SandboxDebugLib hook, SandboxStrings strings) {
		// Before any string library is loaded: LuaJ only installs its string metatable when none exists yet, so a
		// sandbox's own string table can never become the JVM-wide one.
		StringMetatableGuard.ensureInstalled();

		Globals globals = new Globals();
		PrintStream printStream = new PrintStream(outputBuffer, true, StandardCharsets.UTF_8);
		globals.STDIN = InputStream.nullInputStream();
		globals.STDOUT = printStream;
		globals.STDERR = printStream;

		// Load only the allowed pure libraries. Use BaseLib (not JseBaseLib) to avoid filesystem ResourceFinder.
		globals.load(new BaseLib());
		globals.finder = null;
		globals.load(new Bit32Lib());
		globals.load(new TableLib());
		globals.load(new JseStringLib());
		globals.load(new JseMathLib());

		// Install interpreter compiler + loader only (no LuaJC JVM bytecode compilation, no binary LoadState undumper).
		LuaC.install(globals);

		// Remove all forbidden globals.
		for (String name : FORBIDDEN_GLOBALS) {
			globals.set(name, LuaValue.NIL);
		}

		// Restrict getmetatable to Lua tables so scripts cannot inspect or mutate shared static metatables
		// (LuaString.s_metatable, LuaNumber.s_metatable, etc.) or Java userdata metatables.
		globals.set("getmetatable", new TableOnlyGetMetatable());

		// Bounded string and table functions: sizes, total bytes, pattern backtracking, work charged to the budget.
		strings.harden(globals.get("string").checktable());
		strings.hardenTableLib(globals.get("table").checktable());
		new SandboxTables(hook != null ? hook : RunMeter.NONE).harden(globals.get("table").checktable());

		// Install the instruction/deadline/call-depth hook while keeping `debug` invisible to scripts.
		if (hook != null) {
			globals.load(hook);
		}

		return globals;
	}

	/**
	 * DebugLib subclass enforcing instruction budget, wall-clock deadline, call-depth, string and heap limits, and
	 * keeping our string metatable installed.
	 *
	 * <p>Throws {@link SandboxAbortError} (a {@link Error} subclass) so Lua scripts cannot catch or swallow limit
	 * violations via {@code pcall} or {@code xpcall}.
	 */
	private static final class SandboxDebugLib extends DebugLib implements RunMeter {
		private final long maxInstructions;
		private final int maxCallDepth;
		private final SandboxStrings strings;
		private final HeapProbe heap;
		private final boolean delegateSuperOnInstruction;

		private long deadlineNanos = Long.MAX_VALUE;
		private long instructionCount;
		/** Set from outside (cancel, wall limit passed); read on every instruction. Null while the run may go on. */
		private volatile Status stopped;

		/** Interpreted frames (null for pcall/xpcall frames) with their registers, for concatenation checks. */
		private LuaClosure[] closures = new LuaClosure[64];
		private LuaValue[][] stacks = new LuaValue[64][];
		/** Per frame: the register whose concatenation result is still to be counted, plus 1; 0 = none. */
		private int[] uncountedConcat = new int[64];
		private int depth;
		private LuaClosure lastClosure;
		private int lastPc;

		SandboxDebugLib(long maxInstructions, int maxCallDepth, SandboxStrings strings, HeapProbe heap,
						boolean delegateSuperOnInstruction) {
			this.maxInstructions = maxInstructions;
			this.maxCallDepth = maxCallDepth;
			this.strings = strings;
			this.heap = heap;
			this.delegateSuperOnInstruction = delegateSuperOnInstruction;
			strings.setMeter(this);
		}

		/** Aborts when the run was stopped from outside or its wall-clock deadline has passed. */
		void checkDeadline() {
			checkStopped();
			if (System.nanoTime() >= deadlineNanos) {
				throw new SandboxAbortError(Status.TIMEOUT, "Lua wall-clock deadline exceeded");
			}
		}

		private void checkStopped() {
			Status reason = stopped;
			if (reason != null) {
				throw reason == Status.CANCELLED
					? new SandboxAbortError(Status.CANCELLED, "Lua execution cancelled")
					: new SandboxAbortError(reason, "Lua wall-clock deadline exceeded");
			}
		}

		@Override
		public void checkpoint() {
			checkDeadline();
		}

		@Override
		public void charge(long instructions) {
			long count = instructionCount + Math.max(0, instructions);
			instructionCount = count;
			if (count > maxInstructions) {
				throw new SandboxAbortError(Status.INSTRUCTION_LIMIT,
					"Lua instruction budget exceeded (" + maxInstructions + " instructions; large table and string library "
						+ "calls count their size)");
			}
			checkDeadline();
		}

		void start(long deadlineNanos) {
			this.deadlineNanos = deadlineNanos;
		}

		@Override
		public LuaValue call(LuaValue modname, LuaValue env) {
			// super.call wires package-private DebugLib.globals and globals.debuglib = this,
			// then registers the `debug` table on env; immediately clear `debug` so scripts never see it.
			super.call(modname, env);
			env.set("debug", LuaValue.NIL);
			return LuaValue.NIL;
		}

		@Override
		public void onCall(LuaClosure closure, Varargs varargs, LuaValue[] stack) {
			enter(closure, stack);
			if (delegateSuperOnInstruction) {
				super.onCall(closure, varargs, stack);
			}
		}

		@Override
		public void onCall(LuaFunction function) {
			enter(null, null);
			if (delegateSuperOnInstruction) {
				super.onCall(function);
			}
		}

		@Override
		public void onReturn() {
			if (depth > 0) {
				depth--;
				closures[depth] = null;
				stacks[depth] = null;
			}
			if (delegateSuperOnInstruction) {
				super.onReturn();
			}
		}

		@Override
		public void onInstruction(int pc, Varargs v, int top) {
			long count = ++instructionCount;
			if (count > maxInstructions) {
				throw new SandboxAbortError(Status.INSTRUCTION_LIMIT,
					"Lua instruction budget exceeded (" + maxInstructions + " instructions)");
			}
			checkStopped();
			if ((count & DEADLINE_CHECK_MASK) == 0) {
				checkDeadline();
				checkHeap();
			}
			// Another component (Axiom starting a script) may have swapped the JVM-wide string metatable; restore ours
			// before the next instruction can look up a string method.
			if (!StringMetatableGuard.isInstalled()) {
				StringMetatableGuard.ensureInstalled();
			}
			int frame = depth - 1;
			if (frame >= 0) {
				LuaClosure closure = closures[frame];
				if (closure != null) {
					lastClosure = closure;
					lastPc = pc;
					if (uncountedConcat[frame] != 0) {
						LuaValue result = stacks[frame][uncountedConcat[frame] - 1];
						uncountedConcat[frame] = 0;
						strings.chargeResult(result);
					}
					int instruction = closure.p.code[pc];
					if (Lua.GET_OPCODE(instruction) == Lua.OP_CONCAT
							&& strings.checkConcat(stacks[frame], Lua.GETARG_B(instruction), Lua.GETARG_C(instruction))) {
						uncountedConcat[frame] = Lua.GETARG_A(instruction) + 1;
					}
				}
			}
			if (delegateSuperOnInstruction) {
				super.onInstruction(pc, v, top);
			}
		}

		@Override
		public void checkHeap() {
			String use = heap.nearlyFull(HEAP_LIMIT);
			if (use != null) {
				throw new SandboxAbortError(Status.MEMORY_LIMIT, "Lua script stopped: the game is almost out of memory ("
					+ use + "). Build smaller tables.");
			}
		}

		private void enter(LuaClosure closure, LuaValue[] stack) {
			checkStopped();
			if (maxCallDepth > 0 && depth >= maxCallDepth) {
				throw new SandboxAbortError(Status.CALL_DEPTH_LIMIT,
					"Lua call depth limit exceeded (" + maxCallDepth + " frames)");
			}
			if (depth == closures.length) {
				closures = Arrays.copyOf(closures, depth * 2);
				stacks = Arrays.copyOf(stacks, depth * 2);
				uncountedConcat = Arrays.copyOf(uncountedConcat, depth * 2);
			}
			closures[depth] = closure;
			stacks[depth] = stack;
			uncountedConcat[depth] = 0;
			depth++;
		}

		/** Source line of the last instruction executed, or 0. */
		int lastLine() {
			LuaClosure closure = lastClosure;
			if (closure == null || closure.p.lineinfo == null || lastPc < 0 || lastPc >= closure.p.lineinfo.length) {
				return 0;
			}
			return closure.p.lineinfo[lastPc];
		}

		void cancel() {
			stop(Status.CANCELLED);
		}

		/** Stops the run at its next instruction or guarded library call (TIMEOUT or CANCELLED). */
		void stop(Status reason) {
			if (stopped == null) {
				stopped = reason;
			}
		}

		long instructionsExecuted() {
			return instructionCount;
		}
	}

	/**
	 * Uncatchable (from Lua pcall/xpcall) abort signal thrown by {@link SandboxDebugLib} and {@link #abort}.
	 * Extends {@link Error} because LuaJ's {@code BaseLib$pcall} and {@code BaseLib$xpcall} catch {@link LuaError}
	 * and {@link Exception}, but not {@link Error}.
	 */
	private static final class SandboxAbortError extends Error {
		final Status status;

		SandboxAbortError(Status status, String message) {
			super(message);
			this.status = status;
		}

		@Override
		public Throwable fillInStackTrace() {
			return this;
		}
	}

	/** Restricted {@code getmetatable} that hides metatables of non-table values (strings, numbers, functions, etc.). */
	private static final class TableOnlyGetMetatable extends LibFunction {
		@Override
		public LuaValue call() {
			return argerror(1, "value expected");
		}

		@Override
		public LuaValue call(LuaValue arg) {
			if (!arg.istable()) {
				return LuaValue.NIL;
			}
			LuaValue mt = arg.getmetatable();
			return mt != null ? mt.rawget(LuaValue.METATABLE).optvalue(mt) : LuaValue.NIL;
		}
	}

	/** Thread-safe bounded byte buffer for capturing {@code print} output without risking OOM. */
	private static final class BoundedOutputStream extends OutputStream {
		private final int maxBytes;
		private final ByteArrayOutputStream delegate = new ByteArrayOutputStream();
		private boolean truncated;

		BoundedOutputStream(int maxBytes) {
			this.maxBytes = maxBytes;
		}

		@Override
		public synchronized void write(int b) {
			if (delegate.size() < maxBytes) {
				delegate.write(b);
			} else {
				truncated = true;
			}
		}

		@Override
		public synchronized void write(byte[] b, int off, int len) {
			int remaining = maxBytes - delegate.size();
			if (remaining <= 0) {
				truncated = true;
				return;
			}
			int toWrite = Math.min(len, remaining);
			delegate.write(b, off, toWrite);
			if (toWrite < len) {
				truncated = true;
			}
		}

		synchronized String snapshot() {
			String text = delegate.toString(StandardCharsets.UTF_8);
			return truncated ? text + "\n...[output truncated]" : text;
		}
	}
}
