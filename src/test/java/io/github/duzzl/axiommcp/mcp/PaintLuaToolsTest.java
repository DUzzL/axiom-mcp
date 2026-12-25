package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.moulberry.axiom.tools.script_brush.ScriptBrushPresets;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.lua.LuaMacros;
import io.github.duzzl.axiommcp.lua.LuaSandbox;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.SchemaValidator;
import io.github.duzzl.mcpcore.tools.Tool;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Registers the paint and Lua tools without a game, checks their schemas and that Axiom's script presets compile. */
class PaintLuaToolsTest {
	private static McpRegistry registry() {
		McpRegistry registry = new McpRegistry();
		AxiomMcpConfig config = new AxiomMcpConfig();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			PaintTools.register(registry, jobs, config);
			LuaTools.register(registry, jobs, config);
		}
		return registry;
	}

	private static List<String> validate(String tool, String arguments) {
		Tool t = registry().tool(tool).orElseThrow();
		JsonObject args = JsonParser.parseString(arguments).getAsJsonObject();
		return SchemaValidator.validate(t.inputSchema(), args);
	}

	@Test
	void allToolsRegister() {
		List<String> names = registry().tools().stream().map(Tool::name).toList();
		assertEquals(List.of("paint", "paint_noise", "paint_gradient", "autoshade", "smooth_snow", "set_biome", "paint_biome",
				"run_lua", "list_lua_presets"), names);
		for (Tool tool : registry().tools()) {
			assertTrue(tool.description().length() > 80, tool.name() + " needs a helpful description");
		}
	}

	@Test
	void documentedExamplesValidate() {
		String box = "{\"box\":{\"min\":[0,64,0],\"max\":[9,68,9]}}";
		assertEquals(List.of(), validate("paint", "{\"target\":" + box + ",\"palette\":[{\"block\":\"stone_bricks\",\"weight\":3},"
				+ "{\"block\":\"cracked_stone_bricks\",\"weight\":1}],\"surface_only\":true}"));
		assertEquals(List.of(), validate("paint_noise", "{\"target\":" + box + ",\"palette\":[{\"block\":\"stone\",\"weight\":5},"
				+ "{\"block\":\"andesite\",\"weight\":3}],\"noise\":\"worley\",\"scale_xyz\":[16,2,16],\"octaves\":3,\"mode\":\"thresholds\"}"));
		assertEquals(List.of(), validate("paint_gradient", "{\"target\":" + box + ",\"from\":[0,64,0],\"to\":[0,90,0],"
				+ "\"palette\":[{\"block\":\"deepslate_bricks\"},{\"block\":\"stone_bricks\"}],\"dither\":\"bezier\",\"shape\":\"sphere\",\"clamp\":false}"));
		assertEquals(List.of(), validate("autoshade", "{\"target\":" + box + ",\"sun_yaw\":-30,\"sun_pitch\":60,\"palette\":\"auto\","
				+ "\"palette_filters\":[\"solid\",\"no_ores\"]}"));
		assertEquals(List.of(), validate("autoshade", "{\"target\":" + box + ",\"point_lights\":[{\"position\":[5,70,5]}],"
				+ "\"palette\":[{\"block\":\"deepslate\"},{\"block\":\"stone\",\"weight\":2}],\"global_illumination\":0.2}"));
		assertEquals(List.of(), validate("autoshade", "{\"target\":" + box + ",\"palette\":[\"deepslate\",\"cobblestone\",\"stone\"]}"));
		assertEquals(List.of(), validate("smooth_snow", "{\"target\":" + box + "}"));
		assertEquals(List.of(), validate("set_biome", "{\"target\":" + box + ",\"biome\":\"cherry_grove\",\"full_height\":true}"));
		assertEquals(List.of(), validate("paint_biome", "{\"points\":[[0,64,0],[20,64,5]],\"radius\":6,\"biome\":\"mushroom_fields\"}"));
		assertEquals(List.of(), validate("run_lua", "{\"target\":" + box + ",\"script\":\"return blocks.stone\",\"args\":{\"r\":[1,2]},"
				+ "\"mask\":\"above=air\",\"dry_run\":true}"));
		assertEquals(List.of(), validate("run_lua", "{\"preset\":\"Heart\",\"mode\":\"once\",\"anchor\":[0,64,0],\"macros\":{\"Size\":5},"
				+ "\"max_seconds\":5}"));
		assertTrue(!validate("autoshade", "{\"target\":" + box + ",\"palette_filters\":[\"shiny\"]}").isEmpty());
		assertTrue(!validate("paint_noise", "{\"target\":" + box + ",\"palette\":\"stone\",\"noise\":\"perlin\"}").isEmpty());
	}

	@Test
	void axiomPresetsExpandAndCompile() {
		Map<String, CompoundTag> presets = ScriptBrushPresets.getDefaultPresets();
		assertEquals(9, presets.size(), presets.keySet()::toString);
		for (Map.Entry<String, CompoundTag> preset : presets.entrySet()) {
			String source = preset.getValue().getStringOr("Script", "");
			assertTrue(!source.isBlank(), preset.getKey());
			String expanded = LuaMacros.expand(source, macro -> switch (macro.kind()) {
				case BOOLEAN -> "true";
				case FLOAT -> "0.5";
				default -> "1";
			});
			// Compile only: wrap the preset in a function that is never called.
			LuaSandbox.Result result = new LuaSandbox().execute("local f = function()\n" + expanded + "\nend\nreturn 1");
			assertEquals(LuaSandbox.Status.OK, result.status(), () -> preset.getKey() + ": " + result.error());
		}
	}

	@Test
	void presetKeysIgnoreCaseAndPunctuation() {
		assertEquals(LuaTools.key("Terrain Plains"), LuaTools.key("terrain_plains"));
	}
}
