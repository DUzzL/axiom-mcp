package io.github.duzzl.axiommcp.lua;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The {@code $...$} macros of Axiom's script brush, as they appear in its presets:
 *
 * <ul>
 *   <li>directives {@code $once$} (run once at an anchor) and {@code $ignoreMask$};</li>
 *   <li>{@code $category(Label)$} (a heading in Axiom's UI, no effect here);</li>
 *   <li>typed arguments {@code $int(Name, default, min, max)$}, {@code $float(Name, default, min, max)$},
 *       {@code $boolean(Name, default)$} and {@code $blockState(Name, block_id)$}, replaced by a literal value before
 *       the script is compiled.</li>
 * </ul>
 *
 * <p>This class only finds and replaces macros; the values come from the caller (which parses typed arguments with
 * Axiom's {@code ScriptArgument.parse}).
 */
public final class LuaMacros {
	/** Kinds of macro. */
	public enum Kind {
		ONCE, IGNORE_MASK, CATEGORY, INT, FLOAT, BOOLEAN, BLOCK_STATE, UNKNOWN
	}

	/**
	 * One macro occurrence.
	 *
	 * @param id    the identifier as written ({@code int}, {@code blockState}, ...)
	 * @param args  the text between the parentheses, or null when there are none
	 * @param start index of the opening {@code $}
	 * @param end   index after the closing {@code $}
	 */
	public record Macro(String id, String args, int start, int end) {
		public Kind kind() {
			return switch (id.trim().toLowerCase(Locale.ROOT)) {
				case "once" -> Kind.ONCE;
				case "ignoremask" -> Kind.IGNORE_MASK;
				case "category" -> Kind.CATEGORY;
				case "int" -> Kind.INT;
				case "float" -> Kind.FLOAT;
				case "boolean" -> Kind.BOOLEAN;
				case "blockstate" -> Kind.BLOCK_STATE;
				default -> Kind.UNKNOWN;
			};
		}

		/** The argument name (first comma-separated part), or null. */
		public String name() {
			if (args == null) {
				return null;
			}
			String first = args.split(",", -1)[0].trim();
			return first.isEmpty() ? null : first;
		}

		/** The comma-separated parts after the name, trimmed. */
		public List<String> values() {
			List<String> values = new ArrayList<>();
			if (args != null) {
				String[] parts = args.split(",", -1);
				for (int i = 1; i < parts.length; i++) {
					values.add(parts[i].trim());
				}
			}
			return values;
		}

		public boolean isArgument() {
			Kind kind = kind();
			return kind == Kind.INT || kind == Kind.FLOAT || kind == Kind.BOOLEAN || kind == Kind.BLOCK_STATE;
		}

		/** The macro as written. */
		public String text() {
			return "$" + id + (args == null ? "" : "(" + args + ")") + "$";
		}
	}

	private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	private LuaMacros() {
	}

	/**
	 * Finds all macros: {@code $id$} or {@code $id(args)$} where id is an identifier and args contain no {@code $} or
	 * line break.
	 */
	public static List<Macro> find(String source) {
		List<Macro> macros = new ArrayList<>();
		int i = 0;
		while (i < source.length()) {
			int open = source.indexOf('$', i);
			if (open < 0) {
				break;
			}
			Macro macro = at(source, open);
			if (macro == null) {
				i = open + 1;
			} else {
				macros.add(macro);
				i = macro.end();
			}
		}
		return macros;
	}

	private static Macro at(String source, int open) {
		int i = open + 1;
		while (i < source.length()) {
			char c = source.charAt(i);
			if (c == '$' || c == '(' || c == ')' || c == '\n') {
				break;
			}
			i++;
		}
		if (i == open + 1 || i >= source.length()) {
			return null;
		}
		String id = source.substring(open + 1, i);
		// Only identifiers: keeps "$" inside ordinary strings ('$ 5' .. '$') from being read as a macro.
		if (!IDENTIFIER.matcher(id).matches()) {
			return null;
		}
		char c = source.charAt(i);
		if (c == '$') {
			return new Macro(id, null, open, i + 1);
		}
		if (c != '(') {
			return null;
		}
		int close = i + 1;
		while (close < source.length() && source.charAt(close) != '$' && source.charAt(close) != '\n') {
			close++;
		}
		// The args end at the last ')' before the closing '$'.
		if (close >= source.length() || source.charAt(close) != '$' || source.charAt(close - 1) != ')') {
			return null;
		}
		return new Macro(id, source.substring(i + 1, close - 1), open, close + 1);
	}

	/** Whether the source contains the {@code $once$} directive. */
	public static boolean hasOnce(String source) {
		return find(source).stream().anyMatch(macro -> macro.kind() == Kind.ONCE);
	}

	/**
	 * Replaces every macro: directives and categories become blanks (their length, so error line numbers stay the
	 * same), arguments become {@code literal.apply(macro)}.
	 *
	 * @param literal Lua literal for an argument macro; may throw for invalid values
	 * @throws IllegalArgumentException for an unknown macro
	 */
	public static String expand(String source, Function<Macro, String> literal) {
		StringBuilder out = new StringBuilder(source.length());
		int last = 0;
		for (Macro macro : find(source)) {
			out.append(source, last, macro.start());
			switch (macro.kind()) {
				case ONCE, IGNORE_MASK, CATEGORY -> out.append(" ".repeat(macro.end() - macro.start()));
				case UNKNOWN -> throw new IllegalArgumentException("Unknown macro " + macro.text()
						+ ". Known: $once$, $ignoreMask$, $category(...)$, $int(Name, default, min, max)$, "
						+ "$float(Name, default, min, max)$, $boolean(Name, default)$, $blockState(Name, block)$.");
				default -> out.append(literal.apply(macro));
			}
			last = macro.end();
		}
		out.append(source, last, source.length());
		return out.toString();
	}
}
