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

/** Registers the selection, clipboard, blueprint and schematic tools without a game and checks their schemas accept the documented examples. */
class SelectionToolsRegistrationTest {
	private static McpRegistry registry() {
		McpRegistry registry = new McpRegistry();
		AxiomMcpConfig config = new AxiomMcpConfig();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			SelectionTools.register(registry, jobs, config);
			ClipboardTools.register(registry, jobs, config);
			BlueprintTools.register(registry, jobs, config);
			SchematicTools.register(registry, jobs, config);
		}
		return registry;
	}

	@Test
	void allToolsRegister() {
		List<String> names = registry().tools().stream().map(Tool::name).toList();
		assertEquals(List.of("select", "modify_selection", "run_operation", "copy", "paste", "transform_clipboard", "list_blueprints",
				"save_blueprint", "load_blueprint", "stamp", "import_schematic", "export_schematic"), names);
		for (Tool tool : registry().tools()) {
			assertTrue(tool.description().length() > 120, tool.name() + " needs a helpful description");
		}
		assertTrue(registry().tool("list_blueprints").orElseThrow().readOnly());
		assertTrue(!registry().tool("paste").orElseThrow().readOnly());
	}

	private static List<String> validate(String tool, String arguments) {
		Tool t = registry().tool(tool).orElseThrow();
		JsonObject args = JsonParser.parseString(arguments).getAsJsonObject();
		return SchemaValidator.validate(t.inputSchema(), args);
	}

	@Test
	void documentedExamplesValidate() {
		assertEquals(List.of(), validate("select", "{\"boxes\":[{\"min\":[0,64,0],\"max\":[9,70,9]}]}"));
		assertEquals(List.of(), validate("select", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,70,9]}},\"mask\":\"block=#minecraft:logs\"}"));
		assertEquals(List.of(), validate("select", "{\"magic\":{\"seed\":[5,66,5],\"compare\":\"non_air\",\"range\":2}}"));
		assertEquals(List.of(), validate("select", "{\"mode\":\"add\",\"target\":{\"sphere\":{\"center\":[0,70,0],\"radius\":6}}}"));
		assertEquals(List.of(), validate("select", "{\"clear\":true}"));
		assertEquals(List.of(), validate("copy", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[1,64,1]}},\"cut\":true,"
				+ "\"description\":\"chimney: lift cap\"}"));
		assertEquals(List.of(), validate("paste", "{\"position\":[0,67,0],\"description\":\"chimney: cap back on\"}"));
		assertTrue(!validate("select", "{\"mode\":\"xor\",\"clear\":true}").isEmpty());
		assertTrue(!validate("select", "{\"target\":{\"selection\":true}}").isEmpty(), "select must not take the selection as target");
		assertEquals(List.of(), validate("modify_selection", "{\"operation\":\"expand\",\"amount\":3}"));
		assertEquals(List.of(), validate("modify_selection", "{\"operation\":\"mask\",\"mask\":\"!block=air\"}"));
		assertEquals(List.of(), validate("modify_selection", "{\"operation\":\"move\",\"offset\":[0,10,0]}"));
		assertTrue(!validate("modify_selection", "{\"operation\":\"rotate\"}").isEmpty());
		assertEquals(List.of(), validate("run_operation", "{\"operation\":\"hollow\",\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[4,4,4]}}}"));
		assertEquals(List.of(), validate("run_operation", "{\"operation\":\"fill_gaps\",\"block\":\"stone\"}"));
		assertEquals(List.of(), validate("run_operation", "{\"operation\":\"drain\"}"));
		assertEquals(List.of(), validate("copy", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,70,9]}},\"include_entities\":true}"));
		assertEquals(List.of(), validate("copy", "{\"target\":{\"selection\":true},\"cut\":true}"));
		assertEquals(List.of(), validate("paste", "{\"position\":[20,64,0]}"));
		assertEquals(List.of(), validate("paste", "{\"position\":[20,64,0],\"rotate\":90,\"flip\":[\"x\"]}"));
		assertEquals(List.of(), validate("paste", "{\"position\":[5,70,5],\"anchor\":\"bottom_center\",\"snap_to_ground\":true}"));
		assertTrue(!validate("paste", "{\"position\":[0,0,0],\"mask\":\"sky\"}").isEmpty(), "paste has no mask");
		assertEquals(List.of(), validate("transform_clipboard", "{\"rotate\":{\"y\":30}}"));
		assertEquals(List.of(), validate("transform_clipboard", "{\"scale\":2}"));
		assertEquals(List.of(), validate("list_blueprints", "{}"));
		assertEquals(List.of(), validate("list_blueprints", "{\"query\":\"oak\",\"thumbnails\":3}"));
		assertEquals(List.of(), validate("list_blueprints", "{\"folder\":\"trees\"}"));
		assertEquals(List.of(), validate("save_blueprint", "{\"name\":\"Oak tree large\",\"file\":\"trees/oak_large\",\"tags\":[\"tree\"]}"));
		assertEquals(List.of(), validate("load_blueprint", "{\"file\":\"trees/oak_large.bp\"}"));
		assertEquals(List.of(), validate("stamp", "{\"blueprints\":[{\"file\":\"trees/oak_large.bp\",\"weight\":3},{\"file\":\"trees/birch.bp\"}],"
				+ "\"points\":[[10,12],[18,9],[25,64,15]],\"random_yaw\":true,\"random_flip\":true,\"min_spacing\":5,\"seed\":42}"));
		assertTrue(!validate("stamp", "{\"blueprints\":[],\"points\":[[1,2]]}").isEmpty());
		assertTrue(!validate("stamp", "{\"blueprints\":[{\"file\":\"a.bp\"}],\"points\":[[1]]}").isEmpty());
		assertEquals(List.of(), validate("import_schematic", "{\"file\":\"castle.schem\"}"));
		assertEquals(List.of(), validate("import_schematic", "{}"));
		assertEquals(List.of(), validate("export_schematic", "{\"file\":\"tower.schem\",\"name\":\"Tower\"}"));
		assertTrue(!validate("export_schematic", "{}").isEmpty());
	}
}
