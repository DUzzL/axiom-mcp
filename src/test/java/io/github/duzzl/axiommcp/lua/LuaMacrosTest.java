package io.github.duzzl.axiommcp.lua;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LuaMacrosTest {
	@Test
	void findsDirectivesAndArguments() {
		String source = "$once$\n$category(Shape)$\nlocal r = $int(Radius, 5, 1, 20)$\nlocal b = $blockState(Block, stone)$";
		List<LuaMacros.Macro> macros = LuaMacros.find(source);
		assertEquals(4, macros.size());
		assertEquals(LuaMacros.Kind.ONCE, macros.get(0).kind());
		assertEquals(LuaMacros.Kind.CATEGORY, macros.get(1).kind());
		assertEquals(LuaMacros.Kind.INT, macros.get(2).kind());
		assertEquals("Radius", macros.get(2).name());
		assertEquals(List.of("5", "1", "20"), macros.get(2).values());
		assertEquals(LuaMacros.Kind.BLOCK_STATE, macros.get(3).kind());
		assertTrue(LuaMacros.hasOnce(source));
	}

	@Test
	void ignoresDollarSignsThatAreNotMacros() {
		assertTrue(LuaMacros.find("local s = '$ 5' .. '$'").isEmpty());
		assertTrue(LuaMacros.find("price $5\n$").isEmpty());
		assertTrue(LuaMacros.find("a $b(c\n)$").isEmpty());
		assertFalse(LuaMacros.hasOnce("return 1"));
	}

	@Test
	void expandKeepsLineNumbersAndReplacesArguments() {
		String source = "$once$\nlocal r = $int(Radius, 5, 1, 20)$\nreturn r";
		String expanded = LuaMacros.expand(source, macro -> "7");
		assertEquals("      \nlocal r = 7\nreturn r", expanded);
	}

	@Test
	void unknownMacroIsAnError() {
		assertThrows(IllegalArgumentException.class, () -> LuaMacros.expand("$foo$", macro -> "1"));
	}
}
