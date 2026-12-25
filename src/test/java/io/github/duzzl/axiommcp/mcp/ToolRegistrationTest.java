package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.SchemaValidator;
import io.github.duzzl.mcpcore.tools.Tool;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Registers the basic world, block, edit and history tools without a game and checks their schemas accept the documented examples. */
class ToolRegistrationTest {
	private static McpRegistry registry() {
		McpRegistry registry = new McpRegistry();
		AxiomMcpConfig config = new AxiomMcpConfig();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			WorldTools.register(registry, config);
			BlockTools.register(registry);
			EditTools.register(registry, jobs, config);
			HistoryTools.register(registry);
		}
		return registry;
	}

	@Test
	void allToolsRegister() {
		List<String> names = registry().tools().stream().map(Tool::name).toList();
		assertEquals(List.of("get_context", "teleport", "set_world_conditions", "read_blocks", "get_heightmap", "analyze_blocks", "find_blocks", "get_biomes",
				"block_info", "find_blocks_by_color", "make_gradient", "set_blocks", "fill", "replace", "clear",
				"list_history", "undo", "redo", "revert_to"), names);
		for (Tool tool : registry().tools()) {
			assertTrue(tool.description().length() > 80, tool.name() + " needs a helpful description");
		}
	}

	private static List<String> validate(String tool, String arguments) {
		Tool t = registry().tool(tool).orElseThrow();
		JsonObject args = JsonParser.parseString(arguments).getAsJsonObject();
		return SchemaValidator.validate(t.inputSchema(), args);
	}

	@Test
	void documentedExamplesValidate() {
		assertEquals(List.of(), validate("fill", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,68,9]}},\"palette\":\"stone\"}"));
		assertEquals(List.of(), validate("fill", "{\"target\":{\"sphere\":{\"center\":[0,64,0],\"radius\":4.5}},\"mode\":\"outline\","
				+ "\"palette\":[{\"block\":\"stone_bricks\",\"weight\":6},{\"block\":\"mossy_stone_bricks\",\"weight\":1}],\"seed\":7}"));
		assertEquals(List.of(), validate("replace", "{\"target\":{\"selection\":true},\"from\":[\"dirt\"],\"mask\":\"above=air\","
				+ "\"palette\":\"grass_block\"}"));
		assertEquals(List.of(), validate("set_blocks", "{\"blocks\":[{\"pos\":[1,2,3],\"block\":\"oak_door[half=lower]\"}]}"));
		assertEquals(List.of(), validate("set_blocks", "{\"blocks\":[{\"pos\":[1,2,3],\"block\":\"oak_sign\","
				+ "\"nbt\":\"{front_text:{messages:['Mill','','','']}}\"}],\"allow_active_block_entities\":false}"));
		assertEquals(List.of(), validate("teleport", "{\"position\":[250,72,-40],\"yaw\":90,\"chunk_radius\":2}"));
		assertTrue(!validate("teleport", "{\"position\":[250,72,-40],\"chunk_radius\":20}").isEmpty());
		assertEquals(List.of(), validate("revert_to", "{\"history_index\":-1}"));
		assertEquals(List.of(), validate("set_world_conditions", "{\"weather\":\"clear\",\"time_of_day\":6000,\"game_rules\":"
				+ "{\"advance_weather\":false,\"advance_time\":false}}"));
		assertEquals(List.of(), validate("set_world_conditions", "{\"weather\":\"rain\",\"weather_duration_ticks\":6000,\"difficulty\":\"peaceful\"}"));
		assertTrue(!validate("set_world_conditions", "{\"weather\":\"snow\"}").isEmpty());
		assertTrue(!validate("set_world_conditions", "{\"time_of_day\":24000}").isEmpty());
		assertEquals(List.of(), validate("get_heightmap", "{\"area\":{\"min\":[0,0],\"max\":[31,31]},\"ignore\":[\"leaves\",\"fluids\"]}"));
		assertTrue(!validate("fill", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,68,9]}},\"palette\":\"stone\",\"mode\":\"hollow\"}").isEmpty());
		assertTrue(!validate("fill", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,68,9]}},\"palette\":\"stone\",\"bogus\":1}").isEmpty());
	}
}
