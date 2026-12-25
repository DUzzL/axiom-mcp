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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Registers the 14 terrain tools without a game and checks schemas accept valid calls and reject invalid ones. */
class TerrainToolsTest {
	private static McpRegistry registry() {
		McpRegistry registry = new McpRegistry();
		AxiomMcpConfig config = new AxiomMcpConfig();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			TerrainTools.register(registry, jobs, config);
		}
		return registry;
	}

	@Test
	void allTerrainToolsRegisterWithHelpfulDescriptions() {
		McpRegistry reg = registry();
		List<String> names = reg.tools().stream().map(Tool::name).toList();
		assertEquals(List.of(
				"sculpt", "smooth", "roughen", "distort", "elevation", "slope", "rock",
				"weld", "melt", "blend", "shatter", "extrude", "floodfill", "fluid_ball"
		), names);
		for (Tool tool : reg.tools()) {
			assertTrue(tool.description().length() > 120, tool.name() + " needs a thorough description");
			assertFalse(tool.readOnly(), tool.name() + " should be mutating");
		}
	}

	private static List<String> validate(String tool, String arguments) {
		Tool t = registry().tool(tool).orElseThrow();
		JsonObject args = JsonParser.parseString(arguments).getAsJsonObject();
		return SchemaValidator.validate(t.inputSchema(), args);
	}

	@Test
	void documentedExamplesAndValidInputsValidate() {
		assertEquals(List.of(), validate("sculpt",
				"{\"target\":{\"stroke\":{\"points\":[[0,64,0],[12,64,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":6}}},\"mode\":\"add\",\"strength\":0.6}"));
		assertEquals(List.of(), validate("smooth", "{\"target\":{\"box\":{\"min\":[0,60,0],\"max\":[20,70,20]}},"
				+ "\"fill_palette\":[{\"block\":\"dirt\",\"weight\":3},\"coarse_dirt\"],\"mask\":\"block=dirt | (block=air & sky)\"}"));
		for (String tool : List.of("smooth", "roughen", "distort", "elevation", "slope")) {
			assertTrue(registry().tool(tool).orElseThrow().inputSchema().getAsJsonObject("properties").has("fill_palette"), tool);
		}
		assertTrue(!registry().tool("melt").orElseThrow().inputSchema().getAsJsonObject("properties").has("fill_palette"));
		assertEquals(List.of(), validate("smooth",
				"{\"target\":{\"stroke\":{\"points\":[[0,68,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":8}}},\"strength\":2.5,\"mode\":\"normal\",\"fix_edges\":true}"));
		assertEquals(List.of(), validate("roughen",
				"{\"target\":{\"stroke\":{\"points\":[[0,68,0]],\"brush\":{\"shape\":\"octahedron\",\"radius\":7}}},\"ratio\":0.25,\"min_faces\":1}"));
		assertEquals(List.of(), validate("distort",
				"{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[10,74,10]}},\"scale\":12,\"strength\":2.5,\"iterations\":2}"));
		assertEquals(List.of(), validate("elevation",
				"{\"points\":[[0,64,0]],\"mode\":\"raise\",\"radius\":10,\"amount\":8,\"falloff\":\"smooth\",\"heightmap\":\"realworld/matterhorn\",\"rotation\":45}"));
		assertEquals(List.of(), validate("slope",
				"{\"from\":[0,64,0],\"to\":[12,72,0],\"shape\":\"plane\",\"radius\":6,\"falloff\":\"linear\"}"));
		assertEquals(List.of(), validate("rock",
				"{\"target\":{\"stroke\":{\"points\":[[0,66,0],[6,69,4]],\"brush\":{\"shape\":\"capsule\",\"radius\":5,\"height\":4}}},\"palette\":\"stone\",\"noisiness\":0.6,\"meld\":2.0,\"extend_to_ground\":true}"));
		assertEquals(List.of(), validate("weld",
				"{\"target\":{\"stroke\":{\"points\":[[0,65,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"palette\":\"cobblestone\"}"));
		assertEquals(List.of(), validate("melt",
				"{\"target\":{\"stroke\":{\"points\":[[0,70,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":5}}}}"));
		assertEquals(List.of(), validate("blend",
				"{\"target\":{\"stroke\":{\"points\":[[0,64,0],[10,64,0]],\"brush\":{\"shape\":\"sphere\",\"radius\":5}}},\"mode\":\"warp\",\"distance\":4,\"scale\":6}"));
		assertEquals(List.of(), validate("shatter",
				"{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[16,74,16]}},\"mode\":\"replace\",\"palette\":\"gold_ore\",\"scale\":8,\"width\":1,\"axis\":\"y\"}"));
		assertEquals(List.of(), validate("extrude",
				"{\"start\":[5,65,5],\"direction\":\"up\",\"count\":2,\"shrink\":false,\"displace\":false,\"compare\":\"block\",\"limit\":1000}"));
		assertEquals(List.of(), validate("floodfill",
				"{\"start\":[5,65,5],\"water\":true,\"up\":false,\"down\":true,\"horizontal\":true,\"corners\":false,\"detect_leaks\":true,\"limit\":5000}"));
		assertEquals(List.of(), validate("fluid_ball",
				"{\"points\":[[5,70,5]],\"fluid\":\"snow\",\"brush\":{\"shape\":\"sphere\",\"radius\":3},\"quality\":8,\"max_time_ms\":1500,\"require_support\":true}"));
	}

	@Test
	void invalidInputsAreRejectedBySchema() {
		assertFalse(validate("smooth", "{\"target\":{\"stroke\":{\"points\":[[0,64,0]],\"brush\":{\"radius\":5}}},\"strength\":0.1}").isEmpty());
		assertFalse(validate("smooth", "{\"target\":{\"stroke\":{\"points\":[[0,64,0]],\"brush\":{\"radius\":5}}},\"mode\":\"erode\"}").isEmpty());
		assertFalse(validate("elevation", "{\"points\":[[0,64,0]],\"heightmap\":\"nonexistent/map\"}").isEmpty());
		assertFalse(validate("slope", "{\"from\":[0,64,0],\"to\":[5,70,0],\"shape\":\"pyramid\"}").isEmpty());
		assertFalse(validate("extrude", "{\"start\":[0,64,0],\"direction\":\"diagonal\"}").isEmpty());
		assertFalse(validate("fluid_ball", "{\"points\":[[0,64,0]],\"fluid\":\"obsidian\"}").isEmpty());
		assertFalse(validate("fluid_ball", "{\"points\":[[0,64,0]],\"max_time_ms\":60000}").isEmpty());
		assertFalse(validate("shatter", "{\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[2,2,2]}},\"scale\":0}").isEmpty());
		// sculpt follows a stroke only; roughen has no seed (Axiom's roughen is random each call); no set_height mode
		assertFalse(validate("sculpt", "{\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[2,2,2]}}}").isEmpty());
		assertFalse(validate("roughen", "{\"target\":{\"stroke\":{\"points\":[[0,64,0]],\"brush\":{\"radius\":5}}},\"seed\":1}").isEmpty());
		assertFalse(validate("elevation", "{\"points\":[[0,64,0]],\"mode\":\"set_height\"}").isEmpty());
	}
}
