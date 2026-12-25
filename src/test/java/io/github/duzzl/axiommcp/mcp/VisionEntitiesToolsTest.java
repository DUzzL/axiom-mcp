package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.vision.TopDownMap;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.ToolResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisionEntitiesToolsTest {
	@Test
	void registersVisionToolsWithExpectedSchemas() {
		McpRegistry registry = new McpRegistry();
		JobManager jobs = new JobManager("test", 4, 10);
		try {
			AxiomMcpConfig config = new AxiomMcpConfig();
			VisionEntitiesTools.register(registry, jobs, config);
			assertTrue(registry.tool("screenshot").isPresent());
			assertTrue(registry.tool("top_down_map").isPresent());
			assertTrue(registry.tool("spawn_display").isPresent());
			assertTrue(registry.tool("list_displays").isPresent());
			assertTrue(registry.tool("remove_display").isPresent());
			assertTrue(registry.tool("annotate").isPresent());
			assertTrue(registry.tool("clear_annotations").isPresent());
			assertTrue(registry.tool("screenshot").get().readOnly());
			assertTrue(registry.tool("top_down_map").get().readOnly());
			assertTrue(registry.tool("list_displays").get().readOnly());
			assertTrue(!registry.tool("spawn_display").get().readOnly());
			assertTrue(!registry.tool("remove_display").get().readOnly());
			assertTrue(!registry.tool("annotate").get().readOnly());
			assertTrue(!registry.tool("clear_annotations").get().readOnly());
		} finally {
			jobs.close();
		}
	}

	@Test
	void screenshotRejectsSizeAboveConfiguredLimit() {
		McpRegistry registry = new McpRegistry();
		JobManager jobs = new JobManager("test", 4, 10);
		try {
			AxiomMcpConfig config = new AxiomMcpConfig();
			config.limits.maxScreenshotSize = new int[]{640, 360};
			VisionEntitiesTools.register(registry, jobs, config);

			JsonObject pose = new JsonObject();
			JsonArray pos = new JsonArray();
			pos.add(0);
			pos.add(64);
			pos.add(0);
			pose.add("position", pos);
			pose.addProperty("yaw", 0);
			pose.addProperty("pitch", 0);
			JsonArray poses = new JsonArray();
			poses.add(pose);
			JsonObject args = new JsonObject();
			args.add("poses", poses);
			args.addProperty("width", 1280);
			args.addProperty("height", 720);

			assertThrows(io.github.duzzl.mcpcore.tools.ToolException.class,
					() -> registry.tool("screenshot").orElseThrow().handler().call(args));
		} finally {
			jobs.close();
		}
	}

	@Test
	void mapBoundsAndMarkersParsing() {
		JsonObject withArea = new JsonObject();
		JsonObject area = new JsonObject();
		JsonArray min = new JsonArray();
		min.add(10);
		min.add(-5);
		JsonArray max = new JsonArray();
		max.add(-2);
		max.add(20);
		area.add("min", min);
		area.add("max", max);
		withArea.add("area", area);
		assertArrayEquals(new int[]{-2, -5, 10, 20}, VisionEntitiesTools.parseMapBounds(withArea));

		JsonObject withCenter = new JsonObject();
		JsonArray center = new JsonArray();
		center.add(100);
		center.add(200);
		withCenter.add("center", center);
		withCenter.addProperty("radius", 32);
		assertArrayEquals(new int[]{68, 168, 132, 232}, VisionEntitiesTools.parseMapBounds(withCenter));

		// Neither area nor center rejected
		assertThrows(InvalidSpecException.class, () -> VisionEntitiesTools.parseMapBounds(new JsonObject()));

		// Markers
		JsonArray markersJson = new JsonArray();
		JsonObject m = new JsonObject();
		m.addProperty("x", 12.5);
		m.addProperty("z", -4.25);
		m.addProperty("label", "Tower");
		m.addProperty("color", "#00ff88");
		markersJson.add(m);
		List<TopDownMap.Marker> markers = VisionEntitiesTools.parseMarkers(markersJson);
		assertEquals(1, markers.size());
		assertEquals(12.5, markers.getFirst().x());
		assertEquals(-4.25, markers.getFirst().z());
		assertEquals(0x00FF88, markers.getFirst().rgb());
		assertEquals("Tower", markers.getFirst().label());
	}

	@Test
	void displayEntityArgumentParsing() {
		JsonObject args = new JsonObject();
		args.addProperty("kind", "block");
		JsonArray pos = new JsonArray();
		pos.add(1.5);
		pos.add(70.0);
		pos.add(-3.5);
		args.add("position", pos);
		args.addProperty("block", "gold_block");
		args.addProperty("scale", 2.0);
		args.addProperty("billboard", "vertical");
		args.addProperty("brightness", 15);
		args.addProperty("glow_color", "#ffd700");

		var spec = VisionEntitiesTools.parseSpawnDisplay(args);
		assertEquals(io.github.duzzl.axiommcp.integration.EntitiesAdapter.Kind.BLOCK, spec.kind());
		assertEquals("gold_block", spec.blockSpec());
		assertArrayEquals(new float[]{2f, 2f, 2f}, spec.scale());
		assertEquals(15, spec.brightnessBlock());
		assertEquals(15, spec.brightnessSky());
		assertEquals(0xFFD700, spec.glowColor());

		// Missing block for kind=block rejected
		JsonObject missingBlock = new JsonObject();
		missingBlock.addProperty("kind", "block");
		missingBlock.add("position", pos);
		assertThrows(InvalidSpecException.class, () -> VisionEntitiesTools.parseSpawnDisplay(missingBlock));

		// UUID parsing
		JsonObject removeArgs = new JsonObject();
		java.util.UUID id = java.util.UUID.randomUUID();
		removeArgs.addProperty("uuid", id.toString());
		assertEquals(List.of(id), VisionEntitiesTools.parseUuidList(removeArgs));
		assertThrows(InvalidSpecException.class, () -> VisionEntitiesTools.parseUuidList(new JsonObject()));

		// ARGB hex parsing
		assertEquals(0xFFFF0088, VisionEntitiesTools.parseArgbHex("#ff0088"));
		assertEquals(0x80112233, VisionEntitiesTools.parseArgbHex("#80112233"));
		assertThrows(InvalidSpecException.class, () -> VisionEntitiesTools.parseArgbHex("nope"));
	}

	@Test
	void annotationHelpersRasterizeAndParse() {
		long[] line = io.github.duzzl.axiommcp.integration.AnnotationsAdapter.rasterizePolyline(
				List.of(new int[]{0, 64, 0}, new int[]{4, 64, 0}, new int[]{4, 64, 3}));
		// 5 blocks along X (0..4) + 3 new blocks along Z (1..3) = 8 unique positions
		assertEquals(8, line.length);
		assertEquals(0, io.github.duzzl.axiommcp.integration.AnnotationsAdapter.parseBillboardMode("fixed"));
		assertEquals(3, io.github.duzzl.axiommcp.integration.AnnotationsAdapter.parseBillboardMode("center"));
		assertEquals(net.minecraft.core.Direction.NORTH,
				io.github.duzzl.axiommcp.integration.AnnotationsAdapter.parseDirection("north"));
		assertThrows(InvalidSpecException.class,
				() -> io.github.duzzl.axiommcp.integration.AnnotationsAdapter.parseBillboardMode("invalid"));
	}
}
