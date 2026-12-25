package io.github.duzzl.axiommcp.lua;

/**
 * Text from a script run that goes back to the model: the error and the printed output are capped,
 * because a script can make either as long as the sandbox's string limit (about 1 MiB), and the text also lands in
 * the job record.
 */
public final class LuaText {
	/** Most characters of a script error shown to the model. */
	public static final int MAX_ERROR_CHARS = 2_000;
	/** Most characters of printed output shown with a failed run. */
	public static final int MAX_FAILURE_OUTPUT_CHARS = 4_000;
	static final String MARKER = "\n[... truncated]";

	private LuaText() {
	}

	/** The text cut to {@code max} characters (plus a marker when it was cut); null becomes "". */
	public static String truncate(String text, int max) {
		if (text == null) {
			return "";
		}
		if (text.length() <= max) {
			return text;
		}
		int end = max;
		// Never split a surrogate pair.
		if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(0, end) + MARKER;
	}

	/** The tool error for a failed run: status, the capped error, and the capped printed output if any. */
	public static String failureMessage(String status, String error, String output) {
		StringBuilder message = new StringBuilder("The Lua script failed (").append(status).append("): ")
				.append(truncate(error, MAX_ERROR_CHARS).replaceAll("[.\\s]+$", "")).append(". Nothing was changed.");
		if (output != null && !output.isEmpty()) {
			message.append("\nPrinted output:\n").append(truncate(output, MAX_FAILURE_OUTPUT_CHARS));
		}
		return message.toString();
	}
}
