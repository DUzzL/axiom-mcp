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

/** Registers geometry tools without a running game and validates their schemas and documented examples. */
class GeometryToolsTest {
	private static McpRegistry registry() {
		McpRegistry registry = new McpRegistry();
		AxiomMcpConfig config = new AxiomMcpConfig();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			GeometryTools.register(registry, jobs, config);
		}
		return registry;
	}

	private static List<String> validate(String tool, String arguments) {
		Tool t = registry().tool(tool).orElseThrow();
		JsonObject args = JsonParser.parseString(arguments).getAsJsonObject();
		return SchemaValidator.validate(t.inputSchema(), args);
	}

	@Test
	void placeShapeSchemaValidates() {
		assertEquals(List.of(), validate("place_shape",
				"{\"shape\":\"sphere\",\"center\":[0,64,0],\"size\":[15,15,15],\"hollow\":true,\"cutoff\":0.5,"
						+ "\"pivot_from_base\":true,\"palette\":\"stone_bricks\"}"));
		assertEquals(List.of(), validate("place_shape",
				"{\"shape\":\"torus\",\"center\":[0,70,0],\"size\":{\"x\":20,\"y\":1,\"z\":20},\"ring_horizontal\":4,"
						+ "\"ring_vertical\":4,\"rotation\":{\"yaw\":45,\"pitch\":30,\"roll\":0},"
						+ "\"palette\":[{\"block\":\"stone\",\"weight\":2},{\"block\":\"andesite\",\"weight\":1}],\"seed\":5}"));
		assertEquals(List.of(), validate("place_shape",
				"{\"shape\":\"spiral\",\"center\":[0,64,0],\"size\":[25,1,25],\"loops\":4,\"palette\":\"gold_block\"}"));
		assertFalse(validate("place_shape",
				"{\"shape\":\"hexagon\",\"center\":[0,64,0],\"size\":[10,10,10],\"palette\":\"stone\"}").isEmpty());
		assertTrue(registry().tool("place_shape").orElseThrow().description().length() > 100);
	}

	@Test
	void placeShapeAcceptsScalarSizeAndPlainPaletteLists() {
		assertEquals(List.of(), validate("place_shape",
				"{\"shape\":\"sphere\",\"center\":[0,64,0],\"size\":9,\"palette\":[\"stone\",\"andesite\"]}"));
		assertEquals(List.of(), validate("place_shape",
				"{\"shape\":\"cuboid\",\"center\":[0,64,0],\"size\":4,"
						+ "\"palette\":[\"stone\",{\"block\":\"cobblestone\",\"weight\":2}]}"));
		assertFalse(validate("place_shape",
				"{\"shape\":\"sphere\",\"center\":[0,64,0],\"size\":9,\"palette\":[3]}").isEmpty());
		float[] uniform = GeometryTools.readFloatTriple(JsonParser.parseString("7"), "size", 1f, 512f);
		assertEquals(7f, uniform[0]);
		assertEquals(7f, uniform[1]);
		assertEquals(7f, uniform[2]);
	}

	@Test
	void drawPathSchemaValidates() {
		assertEquals(List.of(), validate("draw_path",
				"{\"points\":[{\"pos\":[0,64,0]},{\"pos\":[20,64,0]}],\"curve\":\"catenary\",\"inverted\":true,\"slack\":15,"
						+ "\"profile\":\"flat\",\"radius\":2,\"stairs_and_slabs\":true,\"palette\":\"stone_bricks\"}"));
		assertEquals(List.of(), validate("draw_path",
				"{\"points\":[{\"pos\":[0,64,0],\"block\":\"oak_log\",\"radius\":2,\"easing\":\"quad\",\"easing_type\":\"in_out\",\"roll\":15},"
						+ "{\"pos\":[10,72,5],\"block\":\"spruce_log\",\"radius\":1},{\"pos\":[20,68,10]}],\"curve\":\"catmull_rom\","
						+ "\"profile\":\"round\",\"palette\":\"oak_planks\",\"extend_to_ground\":true}"));
		assertEquals(List.of(), validate("draw_path",
				"{\"points\":[{\"pos\":[0,64,0]},{\"pos\":[10,70,0]}],\"profile\":\"clipboard\",\"curve\":\"dda\"}"));
		assertEquals(List.of(), validate("draw_path",
				"{\"points\":[[0,64,0],{\"pos\":[10,66,0],\"radius\":2},[20,64,0]],\"palette\":\"oak_planks\"}"));
		assertFalse(validate("draw_path", "{\"points\":[[0,64]],\"palette\":\"stone\"}").isEmpty());
		assertFalse(validate("draw_path", "{\"points\":[]}").isEmpty());
		assertTrue(registry().tool("draw_path").orElseThrow().description().length() > 100);
	}

	@Test
	void drawSurfaceSchemaValidates() {
		assertEquals(List.of(), validate("draw_surface",
				"{\"mode\":\"bezier\",\"grid\":[[[0,64,0],[8,68,0]],[[0,64,10],[8,66,10]]],\"thickness\":1,\"palette\":\"white_wool\"}"));
		assertEquals(List.of(), validate("draw_surface",
				"{\"mode\":\"hull\",\"points\":[[0,64,0],[10,64,0],[5,64,10],[5,72,5]],\"palette\":\"stone\"}"));
		assertEquals(List.of(), validate("draw_surface",
				"{\"mode\":\"smart_surface\",\"points\":[[0,64,0],[10,64,0],[10,64,10],[0,64,10],[5,68,5]],\"thickness\":2,\"palette\":\"cobblestone\"}"));
		assertFalse(validate("draw_surface", "{\"mode\":\"nurbs\",\"palette\":\"stone\"}").isEmpty());
		assertTrue(registry().tool("draw_surface").orElseThrow().description().length() > 100);
	}

	@Test
	void drawLineSchemaValidates() {
		assertEquals(List.of(), validate("draw_line",
				"{\"points\":[[0,64,0],[12,72,0]],\"mode\":\"dda\",\"radius\":1,\"brush_shape\":\"sphere\",\"palette\":\"oak_log\"}"));
		assertEquals(List.of(), validate("draw_line",
				"{\"points\":[[0,64,0],[10,64,0],[5,70,5]],\"mode\":\"triangles\",\"palette\":\"stone\"}"));
		assertFalse(validate("draw_line", "{\"points\":[[0,64,0]],\"palette\":\"stone\"}").isEmpty());
		assertTrue(registry().tool("draw_line").orElseThrow().description().length() > 100);
	}

	@Test
	void drawTextSchemaValidates() {
		assertEquals(List.of(), validate("draw_text",
				"{\"origin\":[0,70,0],\"text\":\"AXIOM\",\"direction\":\"east\",\"size\":12,\"fancy\":true,\"palette\":\"stone_bricks\"}"));
		assertEquals(List.of(), validate("draw_text",
				"{\"origin\":[0,70,0],\"text\":\"HI\",\"direction\":\"south\",\"size\":10,\"font\":\"custom.ttf\",\"palette\":\"gold_block\"}"));
		assertFalse(validate("draw_text", "{\"origin\":[0,70,0],\"text\":\"\",\"palette\":\"stone\"}").isEmpty());
		assertTrue(registry().tool("draw_text").orElseThrow().description().length() > 100);
	}

	@Test
	void revolveSchemaValidates() {
		assertEquals(List.of(), validate("revolve",
				"{\"target\":{\"box\":{\"min\":[4,64,0],\"max\":[8,70,0]}},\"pivot\":[0,64,0],\"axis\":\"y\",\"angle\":360}"));
		assertEquals(List.of(), validate("revolve",
				"{\"target\":{\"selection\":true},\"pivot\":[0,64,0],\"axis\":\"x\",\"angle\":180,\"translation\":[0,4,0]}"));
		assertFalse(validate("revolve", "{\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[1,1,1]}},\"pivot\":[0,0,0],\"axis\":\"w\"}").isEmpty());
		assertTrue(registry().tool("revolve").orElseThrow().description().length() > 100);
	}

	@Test
	void twistSchemaValidates() {
		assertEquals(List.of(), validate("twist",
				"{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[6,84,6]}},\"angle\":90,\"axis\":\"y\"}"));
		assertEquals(List.of(), validate("twist",
				"{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[6,84,6]}},\"angle\":180,\"axis\":[1,1,0]}"));
		assertFalse(validate("twist", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[6,84,6]}},\"angle\":90,\"axis\":\"diagonal\"}").isEmpty());
		assertFalse(validate("twist", "{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[6,84,6]}},\"angle\":90,\"axis\":[1,0]}").isEmpty());
		assertTrue(registry().tool("twist").orElseThrow().description().length() > 100);
	}

	@Test
	void arraySchemaValidates() {
		assertEquals(List.of(), validate("array",
				"{\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[2,72,2]}},\"mode\":\"translate\",\"count\":5,\"step\":[6,0,0]}"));
		assertEquals(List.of(), validate("array",
				"{\"target\":{\"box\":{\"min\":[4,64,0],\"max\":[6,70,2]}},\"mode\":\"rotate\",\"count\":3,\"pivot\":[0,64,0],"
						+ "\"rotation\":{\"yaw\":90,\"pitch\":0,\"roll\":0},\"translation\":[0,6,0]}"));
		assertFalse(validate("array", "{\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[1,1,1]}},\"mode\":\"mirror\",\"count\":2}").isEmpty());
		assertTrue(registry().tool("array").orElseThrow().description().length() > 100);
	}

	@Test
	void allEightGeometryToolsRegistered() {
		McpRegistry reg = registry();
		List<String> expected = List.of("place_shape", "draw_path", "draw_surface", "draw_line", "draw_text", "revolve", "twist", "array");
		for (String name : expected) {
			assertTrue(reg.tool(name).isPresent(), "Missing tool: " + name);
		}
		assertEquals(8, reg.tools().size());
	}
}
