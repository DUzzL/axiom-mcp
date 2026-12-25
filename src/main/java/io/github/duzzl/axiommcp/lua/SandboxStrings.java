package io.github.duzzl.axiommcp.lua;

import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

/**
 * Memory and time bounds for the string functions of one sandbox run. LuaJ builds strings in Java without returning
 * to the VM, so these checks run before (or, for cheap functions, right after) each call:
 *
 * <ul>
 *   <li>no single string longer than {@code maxStringBytes} ({@code rep}, {@code ..}, {@code table.concat},
 *       {@code gsub}, {@code format});</li>
 *   <li>at most {@code maxTotalBytes} of strings created by these functions over the whole run, so a loop cannot keep
 *       megabyte strings alive until the heap is exhausted;</li>
 *   <li>pattern functions refuse calls whose backtracking could run for long ({@link PatternGuard}).</li>
 * </ul>
 */
final class SandboxStrings {
	private final int maxStringBytes;
	private final long maxTotalBytes;
	private long totalBytes;
	/** Limits of the running sandbox: deadline/stop check before every guarded call, size-proportional charges. */
	private RunMeter meter = RunMeter.NONE;

	SandboxStrings(int maxStringBytes, long maxTotalBytes) {
		this.maxStringBytes = maxStringBytes;
		this.maxTotalBytes = maxTotalBytes;
	}

	/**
	 * Sets the run's limits. A single pattern call may take up to a few hundred milliseconds (see {@link PatternGuard});
	 * checking before each one keeps a loop of such calls from outliving the wall-clock limit, since the instruction
	 * hook only checks the clock every 1024 instructions.
	 */
	void setMeter(RunMeter meter) {
		this.meter = meter;
	}

	/** Throws a Lua error when a string of {@code length} bytes may not be created; counts it otherwise. */
	void allocate(long length, String what) {
		if (length > maxStringBytes) {
			throw new LuaError(what + ": result would be " + length + " bytes, more than the maximum string length of "
					+ maxStringBytes + " bytes");
		}
		totalBytes += length;
		if (totalBytes > maxTotalBytes) {
			throw new LuaError(what + ": the script created more than " + maxTotalBytes + " bytes of strings in total; "
					+ "build fewer or shorter strings");
		}
	}

	/** Replaces the functions of a fresh {@code string} table with bounded versions. */
	void harden(LuaTable strings) {
		strings.set("dump", LuaValue.NIL);
		strings.set("rep", new Rep());
		strings.set("find", new Pattern("string.find", strings.get("find"), true));
		strings.set("match", new Pattern("string.match", strings.get("match"), false));
		strings.set("gmatch", new Pattern("string.gmatch", strings.get("gmatch"), false));
		strings.set("byte", new Byte());
		strings.set("gsub", new GSub(strings.get("gsub")));
		strings.set("format", new Format(strings.get("format")));
		for (String name : new String[]{"upper", "lower", "reverse", "sub", "char"}) {
			strings.set(name, new Counted("string." + name, strings.get(name)));
		}
	}

	/** Replaces {@code table.concat} with a bounded version. */
	void hardenTableLib(LuaTable tables) {
		tables.set("concat", new TableConcat());
	}

	/**
	 * Called by the hook before a {@code ..} instruction with the operand registers {@code [from, to]}.
	 *
	 * @return true when the result can hold a string this check could not see: one a {@code __concat} metamethod returns
	 *         in the middle of a longer chain. The hook then passes the result to {@link #chargeResult}.
	 */
	boolean checkConcat(LuaValue[] stack, int from, int to) {
		long length = 0;
		boolean metamethod = false;
		for (int r = from; r <= to && r < stack.length; r++) {
			LuaValue value = stack[r];
			if (value instanceof LuaString string) {
				length += string.length();
			} else if (value != null && value.isnumber()) {
				length += 24;
			} else {
				metamethod = true;
			}
		}
		allocate(length, "string concatenation");
		// With two operands the metamethod's own string is the result; nothing new is created.
		return metamethod && to - from >= 2;
	}

	/** Counts the result of a {@code ..} chain with a metamethod, once it is known. */
	void chargeResult(LuaValue result) {
		if (result instanceof LuaString string) {
			allocate(string.length(), "string concatenation");
		}
	}

	private final class Rep extends VarArgFunction {
		@Override
		public Varargs invoke(Varargs args) {
			LuaString unit = args.checkstring(1);
			double rawCount = args.checkdouble(2);
			LuaString sep = args.optstring(3, LuaValue.EMPTYSTRING);
			if (Double.isNaN(rawCount) || rawCount < 1) {
				return LuaValue.EMPTYSTRING;
			}
			if (unit.length() == 0 && sep.length() == 0) {
				return LuaValue.EMPTYSTRING;
			}
			double total = unit.length() * Math.floor(rawCount) + sep.length() * (Math.floor(rawCount) - 1);
			if (!(total <= maxStringBytes)) {
				throw new LuaError("string.rep: result exceeds the maximum allowed length of " + maxStringBytes + " bytes");
			}
			int count = (int) rawCount;
			allocate((long) total, "string.rep");
			byte[] bytes = new byte[(int) total];
			int offset = 0;
			for (int i = 0; i < count; i++) {
				if (i > 0 && sep.length() > 0) {
					sep.copyInto(0, bytes, offset, sep.length());
					offset += sep.length();
				}
				unit.copyInto(0, bytes, offset, unit.length());
				offset += unit.length();
			}
			return LuaString.valueUsing(bytes);
		}
	}

	private static int start(Varargs args, int index, int length) {
		int init = args.optint(index, 1);
		int position = init > 0 ? init - 1 : init < 0 ? length + init : 0;
		return Math.max(0, Math.min(length, position));
	}

	private final class Pattern extends VarArgFunction {
		private final String name;
		private final LuaValue delegate;
		private final boolean find;

		Pattern(String name, LuaValue delegate, boolean find) {
			this.name = name;
			this.delegate = delegate;
			this.find = find;
		}

		@Override
		public Varargs invoke(Varargs args) {
			meter.checkpoint();
			LuaString subject = args.checkstring(1);
			LuaString pattern = args.checkstring(2);
			boolean gmatch = name.equals("string.gmatch");
			int init = gmatch ? 0 : start(args, 3, subject.length());
			if (find && args.arg(4).toboolean()) {
				double work = (double) (subject.length() - init + 1) * Math.max(1, pattern.length());
				if (work > PatternGuard.MAX_WORK) {
					throw new LuaError(name + ": plain search of a " + pattern.length() + "-byte text in a " + subject.length()
							+ "-byte string is too large");
				}
			} else {
				byte[] bytes = new byte[pattern.length()];
				pattern.copyInto(0, bytes, 0, bytes.length);
				// LuaJ's gmatch reads a leading '^' as a literal and tries every start position.
				String verdict = PatternGuard.check(name, subject.length(), bytes, init, !gmatch);
				if (verdict != null) {
					throw new LuaError(verdict);
				}
			}
			return delegate.invoke(args);
		}
	}

	private final class GSub extends VarArgFunction {
		private final LuaValue delegate;

		GSub(LuaValue delegate) {
			this.delegate = delegate;
		}

		@Override
		public Varargs invoke(Varargs args) {
			meter.checkpoint();
			LuaString subject = args.checkstring(1);
			LuaString pattern = args.checkstring(2);
			byte[] bytes = new byte[pattern.length()];
			pattern.copyInto(0, bytes, 0, bytes.length);
			String verdict = PatternGuard.check("string.gsub", subject.length(), bytes, 0, true);
			if (verdict != null) {
				throw new LuaError(verdict);
			}
			LuaValue replacement = args.arg(3);
			int length = subject.length();
			if (replacement.isstring()) {
				LuaString text = replacement.strvalue();
				int escapes = 0;
				for (int i = 0; i < text.length(); i++) {
					if (text.luaByte(i) == '%') {
						escapes++;
					}
				}
				// Each of up to n+1 matches inserts the replacement; %0-%9 copy at most the whole subject each time.
				double worst = length + (length + 1d) * text.length() + (double) length * escapes;
				if (worst > maxStringBytes) {
					throw new LuaError("string.gsub: the result could exceed the maximum string length of " + maxStringBytes
							+ " bytes; use a shorter string or replacement");
				}
				Varargs result = delegate.invoke(args);
				allocate(result.arg1().strvalue().length(), "string.gsub");
				return result;
			}
			if (replacement.istable() || replacement.isfunction()) {
				BoundedReplacement bounded = new BoundedReplacement(replacement, length);
				Varargs result = delegate.invoke(LuaValue.varargsOf(new LuaValue[]{subject, pattern, bounded}, args.subargs(4)));
				allocate(result.arg1().strvalue().length(), "string.gsub");
				return result;
			}
			return delegate.invoke(args);
		}
	}

	/**
	 * Wraps a table or function replacement of {@code gsub}: same results (a function gets all captures, a table is
	 * indexed with the first one, which gsub passes first), but the produced text is counted and bounded.
	 */
	private final class BoundedReplacement extends VarArgFunction {
		private final LuaValue replacement;
		private long produced;

		BoundedReplacement(LuaValue replacement, int subjectLength) {
			this.replacement = replacement;
			this.produced = subjectLength;
		}

		@Override
		public Varargs invoke(Varargs args) {
			LuaValue value = replacement.istable() ? replacement.get(args.arg1()) : replacement.invoke(args).arg1();
			if (value.isstring()) {
				produced += value.strvalue().length();
				if (produced > maxStringBytes) {
					throw new LuaError("string.gsub: the result would exceed the maximum string length of " + maxStringBytes + " bytes");
				}
			}
			return value;
		}
	}

	private final class Format extends VarArgFunction {
		private final LuaValue delegate;

		Format(LuaValue delegate) {
			this.delegate = delegate;
		}

		@Override
		public Varargs invoke(Varargs args) {
			long worst = args.checkstring(1).length();
			for (int i = 2; i <= args.narg(); i++) {
				LuaValue value = args.arg(i);
				// %q may double a string; numbers are short (LuaJ caps widths at two digits).
				worst += value instanceof LuaString s ? 2L * s.length() + 2 : 128;
			}
			if (worst > maxStringBytes) {
				throw new LuaError("string.format: the result could exceed the maximum string length of " + maxStringBytes + " bytes");
			}
			Varargs result = delegate.invoke(args);
			allocate(result.arg1().strvalue().length(), "string.format");
			return result;
		}
	}

	private final class Counted extends VarArgFunction {
		private final String name;
		private final LuaValue delegate;

		Counted(String name, LuaValue delegate) {
			this.name = name;
			this.delegate = delegate;
		}

		@Override
		public Varargs invoke(Varargs args) {
			Varargs result = delegate.invoke(args);
			if (result.arg1() instanceof LuaString string) {
				allocate(string.length(), name);
			}
			return result;
		}
	}

	/** {@code string.byte} done here, with a bounded number of results and the bounds read once. */
	private final class Byte extends VarArgFunction {
		@Override
		public Varargs invoke(Varargs args) {
			LuaString subject = args.checkstring(1);
			int length = subject.length();
			long from = SandboxTables.index(args, 2, 1);
			long to = SandboxTables.index(args, 3, from);
			if (from < 0) {
				from = length + from + 1;
			}
			if (to < 0) {
				to = length + to + 1;
			}
			from = Math.max(1, from);
			to = Math.min(length, to);
			if (from > to) {
				return LuaValue.NONE;
			}
			SandboxTables.chargeResults(meter, "string.byte", to - from + 1);
			LuaValue[] values = new LuaValue[(int) (to - from + 1)];
			for (int i = 0; i < values.length; i++) {
				values[i] = LuaValue.valueOf(subject.luaByte((int) from - 1 + i));
			}
			return LuaValue.varargsOf(values);
		}
	}

	/**
	 * {@code table.concat} built here: every element is read exactly once (through {@code __index} like LuaJ does), so a
	 * table cannot report short strings for the size check and long ones for the copy; the result is assembled from
	 * those same values.
	 */
	private final class TableConcat extends VarArgFunction {
		@Override
		public Varargs invoke(Varargs args) {
			LuaTable table = args.checktable(1);
			LuaString sep = args.optstring(2, LuaValue.EMPTYSTRING);
			long from = args.optlong(3, 1);
			long to = args.isnoneornil(4) ? table.length() : args.checklong(4);
			if (to < from) {
				return LuaValue.EMPTYSTRING;
			}
			// The difference of two longs can overflow; it is negative then, as to >= from.
			long last = to - from;
			if (last < 0 || last > maxStringBytes) {
				throw new LuaError("table.concat: too many elements (at most " + (maxStringBytes + 1L) + ")");
			}
			long count = last + 1;
			meter.charge(count);
			LuaString[] parts = new LuaString[(int) count];
			long length = 0;
			for (int k = 0; k < count; k++) {
				long index = from + k;
				LuaValue value = index >= Integer.MIN_VALUE && index <= Integer.MAX_VALUE
						? table.get((int) index) : table.get(LuaValue.valueOf((double) index));
				if (!value.isstring()) {
					throw new LuaError("invalid value (at index " + index + ") in table for 'concat'");
				}
				LuaString part = value.strvalue();
				parts[k] = part;
				length += part.length() + (k > 0 ? sep.length() : 0);
				if (length > maxStringBytes) {
					allocate(length, "table.concat");
				}
			}
			allocate(length, "table.concat");
			byte[] bytes = new byte[(int) length];
			int offset = 0;
			for (int k = 0; k < parts.length; k++) {
				if (k > 0 && sep.length() > 0) {
					sep.copyInto(0, bytes, offset, sep.length());
					offset += sep.length();
				}
				parts[k].copyInto(0, bytes, offset, parts[k].length());
				offset += parts[k].length();
			}
			return LuaString.valueUsing(bytes);
		}
	}
}
