package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Script errors and output are capped before they reach the model and the job record. */
class LuaTextTest {
	@Test
	void hugeErrorsAreCapped() {
		String message = LuaText.failureMessage("error", "x".repeat(1_000_000), "");
		assertTrue(message.length() < LuaText.MAX_ERROR_CHARS + 200, "length " + message.length());
		assertTrue(message.contains("[... truncated]"));
		assertTrue(message.startsWith("The Lua script failed (error): xxx"));
		assertTrue(message.endsWith("Nothing was changed."));
	}

	@Test
	void outputIsCappedToo() {
		String message = LuaText.failureMessage("instruction limit", "too many instructions.", "line\n".repeat(100_000));
		assertTrue(message.length() < LuaText.MAX_FAILURE_OUTPUT_CHARS + 300, "length " + message.length());
		assertTrue(message.contains("too many instructions. Nothing was changed.\nPrinted output:\nline"));
	}

	@Test
	void shortTextStaysAndSurrogatePairsAreNotSplit() {
		assertEquals("abc", LuaText.truncate("abc", 3));
		assertEquals("", LuaText.truncate(null, 3));
		String emoji = "a😀b";
		assertEquals("a" + LuaText.MARKER, LuaText.truncate(emoji, 2));
	}
}
