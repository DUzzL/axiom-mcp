package io.github.duzzl.axiommcp.lua;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LuaArgsTest {
	@Test
	void convertsNestedJson() {
		JsonObject json = JsonParser.parseString("{\"radius\":5,\"scale\":0.5,\"name\":\"a\",\"on\":true,\"list\":[1,2,3],"
				+ "\"nested\":{\"k\":null}}").getAsJsonObject();
		LuaTable table = LuaArgs.toLua(json);
		assertTrue(table.get("radius").isinttype());
		assertEquals(5, table.get("radius").toint());
		assertEquals(0.5, table.get("scale").todouble());
		assertEquals("a", table.get("name").tojstring());
		assertTrue(table.get("on").toboolean());
		assertEquals(3, table.get("list").length());
		assertEquals(2, table.get("list").get(2).toint());
		assertTrue(table.get("nested").get("k").isnil());
	}

	@Test
	void argsAreUsableFromASandboxScript() {
		JsonObject json = JsonParser.parseString("{\"radius\":4,\"blocks\":[\"a\",\"b\"]}").getAsJsonObject();
		LuaSandbox.Result result = new LuaSandbox().execute("return args.radius * 2 .. #args.blocks",
				globals -> globals.set("args", LuaArgs.toLua(json)));
		assertEquals(LuaSandbox.Status.OK, result.status(), result::toString);
		assertEquals("82", result.value().tojstring());
	}

	@Test
	void deepNestingIsRefused() {
		String deep = "{\"a\":".repeat(20) + "1" + "}".repeat(20);
		assertThrows(IllegalArgumentException.class, () -> LuaArgs.toLua(JsonParser.parseString(deep).getAsJsonObject()));
	}
}
