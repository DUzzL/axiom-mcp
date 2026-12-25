package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaError;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** getHighestBlockYAt over a snapshot, with strings standing in for block states. */
class ColumnHeightsTest {
	private static final int MIN_Y = -64;
	private static final int MAX_Y = 319;

	/** Column 0,0: stone up to 63, grass at 64, a flower at 65. Column 5,5: empty. Column 99,0: not loaded. */
	private static String block(int x, int y, int z) {
		if (x == 99) {
			return "void_air";
		}
		if (x == 5 && z == 5) {
			return "air";
		}
		if (y <= 63) {
			return "stone";
		}
		if (y == 64) {
			return "grass_block";
		}
		if (y == 65) {
			return "poppy";
		}
		return "air";
	}

	private static ColumnHeights<String> heights(AtomicInteger reads) {
		return new ColumnHeights<>(MIN_Y, MAX_Y, (x, y, z) -> {
			reads.incrementAndGet();
			return block(x, y, z);
		}, state -> state.equals("stone") || state.equals("grass_block"), state -> state.equals("void_air"));
	}

	@Test
	void plantOnTopIsSkipped() {
		assertEquals(64, heights(new AtomicInteger()).highest(0, 0));
	}

	@Test
	void flatColumnWithoutPlant() {
		ColumnHeights<String> heights = new ColumnHeights<>(MIN_Y, MAX_Y, (x, y, z) -> y <= 10 ? "stone" : "air",
				"stone"::equals, "void_air"::equals);
		assertEquals(10, heights.highest(3, -7));
	}

	@Test
	void emptyColumnAnswersBelowTheBuildRange() {
		assertEquals(MIN_Y - 1, heights(new AtomicInteger()).highest(5, 5));
	}

	@Test
	void unloadedColumnIsALuaError() {
		LuaError error = assertThrows(LuaError.class, () -> heights(new AtomicInteger()).highest(99, 0));
		assertTrue(error.getMessage().contains("getHighestBlockYAt: column 99, 0 is not loaded on the client"), error.getMessage());
	}

	@Test
	void secondCallIsServedFromMemory() {
		AtomicInteger reads = new AtomicInteger();
		ColumnHeights<String> heights = heights(reads);
		assertEquals(64, heights.highest(0, 0));
		int first = reads.get();
		assertTrue(first > 0);
		assertEquals(64, heights.highest(0, 0));
		assertEquals(MIN_Y - 1, heights.highest(5, 5));
		int afterEmpty = reads.get();
		assertEquals(MIN_Y - 1, heights.highest(5, 5));
		assertEquals(afterEmpty, reads.get(), "remembered columns are not read again");
		assertEquals(first + (MAX_Y - MIN_Y + 1), afterEmpty);
		assertEquals(2, heights.rememberedColumns());
	}

	@Test
	void columnsAreKeptApart() {
		AtomicInteger reads = new AtomicInteger();
		ColumnHeights<String> heights = new ColumnHeights<>(0, 15, (x, y, z) -> y <= x + z ? "stone" : "air", "stone"::equals,
				"void_air"::equals);
		assertEquals(3, heights.highest(1, 2));
		assertEquals(3, heights.highest(2, 1));
		assertEquals(15, heights.highest(-1, 30));
		assertEquals(-1, heights.highest(-20, 1));
	}

	@Test
	void scriptCanCatchTheUnloadedError() {
		AtomicInteger reads = new AtomicInteger();
		ColumnHeights<String> heights = heights(reads);
		LuaSandbox.Result result = new LuaSandbox().execute("""
			local ok, err = pcall(getHighestBlockYAt, 99, 0)
			return tostring(ok) .. "|" .. getHighestBlockYAt(0, 0)
			""", globals -> globals.set("getHighestBlockYAt", new org.luaj.vm2.lib.TwoArgFunction() {
			@Override
			public org.luaj.vm2.LuaValue call(org.luaj.vm2.LuaValue x, org.luaj.vm2.LuaValue z) {
				return org.luaj.vm2.LuaValue.valueOf(heights.highest(x.toint(), z.toint()));
			}
		}));
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals("false|64", result.value().tojstring());
	}
}
