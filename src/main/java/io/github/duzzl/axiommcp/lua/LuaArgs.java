package io.github.duzzl.axiommcp.lua;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.Map;

/**
 * Converts the {@code args} object of run_lua into a Lua table: objects become tables with string keys, arrays become
 * 1-based sequences, numbers stay numbers (integers when integral), null becomes nil.
 */
public final class LuaArgs {
	public static final int MAX_DEPTH = 8;
	public static final int MAX_ENTRIES = 10_000;

	private LuaArgs() {
	}

	public static LuaTable toLua(JsonObject args) {
		int[] entries = {0};
		return args == null ? new LuaTable() : (LuaTable) convert(args, 0, entries);
	}

	private static LuaValue convert(JsonElement element, int depth, int[] entries) {
		if (++entries[0] > MAX_ENTRIES) {
			throw new IllegalArgumentException("args has more than " + MAX_ENTRIES + " values");
		}
		if (element == null || element.isJsonNull()) {
			return LuaValue.NIL;
		}
		if (element.isJsonPrimitive()) {
			JsonPrimitive primitive = element.getAsJsonPrimitive();
			if (primitive.isBoolean()) {
				return LuaValue.valueOf(primitive.getAsBoolean());
			}
			if (primitive.isNumber()) {
				double value = primitive.getAsDouble();
				if (value == Math.rint(value) && Math.abs(value) <= Integer.MAX_VALUE) {
					return LuaValue.valueOf((int) value);
				}
				return LuaValue.valueOf(value);
			}
			return LuaValue.valueOf(primitive.getAsString());
		}
		if (depth >= MAX_DEPTH) {
			throw new IllegalArgumentException("args is nested more than " + MAX_DEPTH + " levels deep");
		}
		LuaTable table = new LuaTable();
		if (element.isJsonArray()) {
			JsonArray array = element.getAsJsonArray();
			for (int i = 0; i < array.size(); i++) {
				table.set(i + 1, convert(array.get(i), depth + 1, entries));
			}
		} else {
			for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
				table.set(entry.getKey(), convert(entry.getValue(), depth + 1, entries));
			}
		}
		return table;
	}
}
