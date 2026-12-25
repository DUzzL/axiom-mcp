package io.github.duzzl.axiommcp.vision;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisionPureTest {
	private static JsonArray vec3(double x, double y, double z) {
		JsonArray arr = new JsonArray();
		arr.add(x);
		arr.add(y);
		arr.add(z);
		return arr;
	}

	private static BufferedImage solid(int width, int height, int rgb) {
		BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				img.setRGB(x, y, rgb);
			}
		}
		return img;
	}

	@Test
	void cameraPoseLookAnglesMatchMinecraftConvention() {
		// Looking south (+Z) -> yaw 0, pitch 0
		float[] south = CameraPose.lookAngles(0, 64, 0, 0, 64, 10);
		assertEquals(0f, south[0], 0.1f);
		assertEquals(0f, south[1], 0.1f);

		// Looking west (-X) -> yaw +90
		float[] west = CameraPose.lookAngles(0, 64, 0, -10, 64, 0);
		assertEquals(90f, west[0], 0.1f);
		assertEquals(0f, west[1], 0.1f);

		// Looking east (+X) -> yaw -90
		float[] east = CameraPose.lookAngles(0, 64, 0, 10, 64, 0);
		assertEquals(-90f, east[0], 0.1f);
		assertEquals(0f, east[1], 0.1f);

		// Looking straight up -> pitch -90; straight down -> pitch +90
		assertEquals(-90f, CameraPose.lookAngles(0, 64, 0, 0, 74, 0)[1], 0.1f);
		assertEquals(90f, CameraPose.lookAngles(0, 64, 0, 0, 54, 0)[1], 0.1f);
	}

	@Test
	void cameraPoseParsesLookAtAndYawPitchAndRejectsInvalid() {
		JsonObject withLookAt = new JsonObject();
		withLookAt.add("position", vec3(10, 70, 20));
		withLookAt.add("look_at", vec3(10, 70, 30));
		withLookAt.addProperty("fov", 80);
		withLookAt.addProperty("label", "Front");
		CameraPose pose = CameraPose.parse(withLookAt, null);
		assertEquals(10.0, pose.x());
		assertEquals(70.0, pose.y());
		assertEquals(20.0, pose.z());
		assertEquals(0f, pose.yaw(), 0.1f);
		assertEquals(0f, pose.pitch(), 0.1f);
		assertEquals(80, pose.fov());
		assertEquals("Front", pose.label());

		JsonObject withAngles = new JsonObject();
		withAngles.add("position", vec3(0, 64, 0));
		withAngles.addProperty("yaw", 450.0);
		withAngles.addProperty("pitch", -30.0);
		CameraPose wrapped = CameraPose.parse(withAngles, 70);
		assertEquals(90f, wrapped.yaw(), 0.1f);
		assertEquals(-30f, wrapped.pitch(), 0.1f);
		assertEquals(70, wrapped.fov());

		// Both look_at and yaw/pitch rejected
		JsonObject both = new JsonObject();
		both.add("position", vec3(0, 0, 0));
		both.add("look_at", vec3(1, 0, 0));
		both.addProperty("yaw", 0);
		both.addProperty("pitch", 0);
		assertThrows(InvalidSpecException.class, () -> CameraPose.parse(both, null));

		// Same point rejected
		JsonObject same = new JsonObject();
		same.add("position", vec3(5, 5, 5));
		same.add("look_at", vec3(5, 5, 5));
		assertThrows(InvalidSpecException.class, () -> CameraPose.parse(same, null));

		// Out of range FOV rejected
		JsonObject badFov = new JsonObject();
		badFov.add("position", vec3(0, 0, 0));
		badFov.addProperty("yaw", 0);
		badFov.addProperty("pitch", 0);
		badFov.addProperty("fov", 150);
		assertThrows(InvalidSpecException.class, () -> CameraPose.parse(badFov, null));
	}

	@Test
	void imagesResizeToCenterCropsAndMatchesTargetDimensions() {
		BufferedImage wide = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 100; y++) {
			for (int x = 0; x < 200; x++) {
				wide.setRGB(x, y, x >= 50 && x < 150 ? 0xFF0000 : 0x0000FF);
			}
		}
		// Target 1:1 should center-crop the red middle 100x100 square.
		BufferedImage square = Images.resizeTo(wide, 64, 64);
		assertEquals(64, square.getWidth());
		assertEquals(64, square.getHeight());
		assertEquals(0xFFFF0000, square.getRGB(32, 32));
		assertEquals(0xFFFF0000, square.getRGB(4, 32));
	}

	@Test
	void imagesContactSheetHasExactlyTheRequestedSize() {
		List<BufferedImage> frames = List.of(
				solid(320, 180, 0xCC2222),
				solid(320, 180, 0x22CC22),
				solid(320, 180, 0x2222CC));
		BufferedImage sheet = Images.contactSheet(frames, List.of("A", "B", "C"), Images.sheetColumns(3), 800, 600);
		assertEquals(800, sheet.getWidth());
		assertEquals(600, sheet.getHeight());
		assertEquals(2, Images.sheetColumns(3));
		assertEquals(3, Images.sheetColumns(5));
		Images.SheetLayout layout = Images.sheetLayout(3, 2, 320, 180, 800, 600);
		// The top-left tile is centred in its cell: label backing box at its corner, red inside.
		int x = Images.SHEET_GAP + (layout.cellWidth() - layout.tileWidth()) / 2;
		int y = Images.SHEET_GAP + (layout.cellHeight() - layout.tileHeight()) / 2;
		assertEquals(0xFF000000, sheet.getRGB(x + 4, y + 4));
		assertEquals(0xFFCC2222, sheet.getRGB(x + layout.tileWidth() / 2, y + layout.tileHeight() / 2));
		int midY = y + layout.tileHeight() / 2;
		assertNotEquals(sheet.getRGB(x + 50, midY), sheet.getRGB(sheet.getWidth() - x - 50, midY));
	}

	@Test
	void markersOutsideTheMapAreDetected() {
		MapGrid grid = new MapGrid(40, 40, 1, 201, 201, new int[201 * 201], new int[201 * 201], new int[201 * 201],
				new boolean[201 * 201]);
		assertTrue(TopDownMap.onMap(grid, new TopDownMap.Marker(40, 40, 0, null)));
		assertTrue(TopDownMap.onMap(grid, new TopDownMap.Marker(240.9, 240.9, 0, null)));
		assertFalse(TopDownMap.onMap(grid, new TopDownMap.Marker(-7, 8, 0, "player")));
		assertFalse(TopDownMap.onMap(grid, new TopDownMap.Marker(241, 100, 0, null)));
		assertFalse(TopDownMap.onMap(grid, new TopDownMap.Marker(100, 39.5, 0, null)));
	}

	@Test
	void contactSheetSizesFor2To6PosesMatchTheRequest() {
		for (int count : new int[]{2, 3, 4, 5, 6}) {
			List<BufferedImage> frames = new java.util.ArrayList<>();
			for (int i = 0; i < count; i++) {
				frames.add(solid(1280, 720, 0x336699));
			}
			BufferedImage sheet = Images.contactSheet(frames, null, Images.sheetColumns(count), 1280, 720);
			assertEquals(1280, sheet.getWidth(), "width for " + count);
			assertEquals(720, sheet.getHeight(), "height for " + count);
			Images.SheetLayout layout = Images.sheetLayout(count, Images.sheetColumns(count), 1280, 720, 1280, 720);
			// 16:9 tiles keep their aspect ratio
			assertEquals(16.0 / 9.0, (double) layout.tileWidth() / layout.tileHeight(), 0.02, "aspect for " + count);
			assertTrue(layout.tileWidth() <= layout.cellWidth() && layout.tileHeight() <= layout.cellHeight());
		}
		// 2x2 grid of a 16:9 sheet: cells of 634x354, tiles of 629x354
		Images.SheetLayout four = Images.sheetLayout(4, 2, 1280, 720, 1280, 720);
		assertEquals(629, four.tileWidth());
		assertEquals(354, four.tileHeight());
	}

	@Test
	void topDownMapAppliesHillshadingWaterDepthGridAndMarkers() {
		int w = 32;
		int h = 32;
		int[] heights = new int[w * h];
		int[] colors = new int[w * h];
		int[] waterDepth = new int[w * h];
		boolean[] loaded = new boolean[w * h];
		Arrays.fill(loaded, true);
		for (int iz = 0; iz < h; iz++) {
			for (int ix = 0; ix < w; ix++) {
				int idx = iz * w + ix;
				if (ix < 16) {
					heights[idx] = iz >= 16 ? 70 : 64; // ridge step at z = 16
					colors[idx] = 0x7FB238; // grass green
					waterDepth[idx] = 0;
				} else {
					heights[idx] = 62;
					colors[idx] = 0x4040FF; // water blue
					waterDepth[idx] = ix < 24 ? 1 : 12; // shallow vs deep water
				}
			}
		}
		MapGrid grid = new MapGrid(0, 0, 1, w, h, heights, colors, waterDepth, loaded);
		// Render without grid/compass first to verify raw hillshade & water depth.
		BufferedImage plain = TopDownMap.render(grid, 256, List.of(), null, false);
		assertEquals(256, plain.getWidth());
		assertEquals(256, plain.getHeight());
		int scale = 256 / w;

		// Ridge row (iz=16) should be brighter than flat grass (iz=10) because it rises above north neighbor.
		int flatRgb = plain.getRGB(4 * scale + 2, 10 * scale + 2);
		int ridgeRgb = plain.getRGB(4 * scale + 2, 16 * scale + 2);
		assertTrue(((ridgeRgb >> 8) & 0xFF) > ((flatRgb >> 8) & 0xFF),
				"ridge should be brighter than flat terrain");

		// Shallow water (ix=18) should be lighter than deep water (ix=28).
		int shallowRgb = plain.getRGB(18 * scale + 2, 10 * scale + 2);
		int deepRgb = plain.getRGB(28 * scale + 2, 10 * scale + 2);
		assertTrue((shallowRgb & 0xFF) > (deepRgb & 0xFF) || ((shallowRgb >> 8) & 0xFF) > ((deepRgb >> 8) & 0xFF),
				"shallow water should be lighter than deep water");

		// Render with grid, compass, and marker.
		BufferedImage annotated = TopDownMap.render(
				grid, 256, List.of(new TopDownMap.Marker(10.5, 10.5, 0xFF2222, "P1")), 8, true);
		assertEquals(256, annotated.getWidth());
		assertEquals(256, annotated.getHeight());
		// Marker center pixel should be bright red.
		int mpx = TopDownMap.edgePixelX(grid, scale, 10.5);
		int mpy = TopDownMap.edgePixelY(grid, scale, 10.5);
		assertEquals(0xFFFF2222, annotated.getRGB(mpx, mpy));
	}
}
