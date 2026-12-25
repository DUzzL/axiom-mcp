package io.github.duzzl.axiommcp.lua;

/**
 * Bounds the work of Lua pattern matching before it starts. LuaJ's matcher ({@code string.find/match/gmatch/gsub})
 * runs in Java and backtracks without returning to the VM, so the instruction hook cannot interrupt it. A pattern with
 * {@code k} variable-length items ({@code * + - ?} and {@code %b}) can need about {@code (n+1)^k} steps per start
 * position on a subject of length {@code n}, and an unanchored search tries {@code n+1} start positions. Calls whose
 * worst case exceeds {@link #MAX_WORK} are refused with an explanation instead of risking a stuck thread.
 *
 * <p>The estimate is deliberately pessimistic: it counts every quantifier character outside a set, also ones Lua
 * would read literally.
 */
public final class PatternGuard {
	/** Longest accepted pattern, in bytes. */
	public static final int MAX_PATTERN_LENGTH = 256;
	/** Upper bound for the estimated matcher steps of one call (well below one second of Java work). */
	public static final double MAX_WORK = 100_000_000d;

	private PatternGuard() {
	}

	/** The verdict for a call that honours a leading {@code ^} (find, match, gsub). */
	public static String check(String function, int subjectLength, byte[] pattern, int init) {
		return check(function, subjectLength, pattern, init, true);
	}

	/**
	 * The verdict for one call: null when allowed, else a message for the script author.
	 *
	 * @param honoursAnchor false for {@code gmatch}, where LuaJ reads a leading {@code ^} as a literal character and
	 *                      tries every start position
	 */
	public static String check(String function, int subjectLength, byte[] pattern, int init, boolean honoursAnchor) {
		if (pattern.length > MAX_PATTERN_LENGTH) {
			return function + ": pattern is longer than " + MAX_PATTERN_LENGTH + " bytes";
		}
		int remaining = Math.max(0, subjectLength - Math.max(0, init));
		boolean anchored = honoursAnchor && pattern.length > 0 && pattern[0] == '^';
		int quantifiers = quantifiers(pattern);
		double n = remaining + 1d;
		double starts = anchored ? 1 : n;
		double work;
		if (quantifiers == 0) {
			work = starts * Math.max(1, pattern.length);
		} else {
			// Backtracking over k repetition items tries at most C(r + k, k) splits of the r remaining bytes per start
			// position; the start position of an unanchored search counts like one more item (measured: ~0.3 s at 1e8
			// with LuaJ).
			work = splits(remaining, anchored ? quantifiers : quantifiers + 1);
		}
		if (!(work <= MAX_WORK)) {
			return function + ": pattern with " + quantifiers + " repetition item(s) on a " + remaining
					+ "-byte string could take too long (pattern matching cannot be interrupted). Use a shorter string, "
					+ (honoursAnchor ? "anchor the pattern with ^, " : "") + "or use fewer of * + - ?";
		}
		return null;
	}

	/** The binomial coefficient C(remaining + k, k); grows with both arguments, so more items never look cheaper. */
	private static double splits(int remaining, int k) {
		double result = 1;
		for (int i = 1; i <= k && result <= MAX_WORK; i++) {
			// Every factor is at least 1, so the loop may stop as soon as the limit is passed.
			result *= ((double) remaining + i) / i;
		}
		return result;
	}

	/** Counts the variable-length items of a Lua pattern: quantifiers outside sets, and {@code %b}. */
	public static int quantifiers(byte[] pattern) {
		int count = 0;
		int i = 0;
		while (i < pattern.length) {
			byte c = pattern[i];
			if (c == '%') {
				if (i + 1 < pattern.length && pattern[i + 1] == 'b') {
					count++;
					i += 4;
					continue;
				}
				if (i + 1 < pattern.length && pattern[i + 1] == 'f') {
					i = skipSet(pattern, i + 2);
					continue;
				}
				i += 2;
				continue;
			}
			if (c == '[') {
				i = skipSet(pattern, i);
				continue;
			}
			if ((c == '*' || c == '+' || c == '-' || c == '?') && i > 0) {
				count++;
			}
			i++;
		}
		return count;
	}

	/** Index after the set starting at {@code start} ('['), or the pattern length when it is not closed. */
	private static int skipSet(byte[] pattern, int start) {
		int i = start;
		if (i >= pattern.length || pattern[i] != '[') {
			return i;
		}
		i++;
		if (i < pattern.length && pattern[i] == '^') {
			i++;
		}
		// A ']' right after '[' or '[^' is a literal member.
		if (i < pattern.length && pattern[i] == ']') {
			i++;
		}
		while (i < pattern.length && pattern[i] != ']') {
			i += pattern[i] == '%' ? 2 : 1;
		}
		return Math.min(pattern.length, i + 1);
	}
}
