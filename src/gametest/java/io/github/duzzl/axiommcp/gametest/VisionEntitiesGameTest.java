package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.moulberry.axiom.render.annotations.Annotations;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end test: exercises screenshot (single pose, sky comparison, contact sheet, camera/HUD/FOV/clock restoration),
 * top_down_map (known block + water pattern, grid, markers, map & texture modes), spawn_display / list_displays /
 * remove_display (block, item, text + undo), and annotate / clear_annotations over real HTTP JSON-RPC.
 */
public class VisionEntitiesGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP vision/entities test");
	private static final int MAX_TICKS = 3000;

	private TestSingleplayerContext singleplayer;
	private final AtomicInteger requestIds = new AtomicInteger(1000);

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(mc -> mc.options.pauseOnLostFocus = false);
		try (TestSingleplayerContext world = context.worldBuilder()
				.adjustSettings(settings -> {
					settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
					settings.setAllowCommands(true);
				})
				.create();
			 McpTestClient mcp = new McpTestClient(context);
			 HttpClient imageHttp = HttpClient.newHttpClient()) {
			singleplayer = world;
			context.waitTicks(20);
			awaitReady(context, mcp);
			try {
				run(context, mcp, imageHttp);
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			LOGGER.info("VISION & ENTITIES TOOLS OK");
		}
	}

	private static void awaitReady(ClientGameTestContext context, McpTestClient mcp) {
		context.runOnClient(mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.gui.setScreen(null);
		});
		context.waitTicks(5);
		JsonObject info = null;
		for (int attempt = 0; attempt < 60; attempt++) {
			info = mcp.ok("server_info", "{}");
			if (info.getAsJsonObject("readiness").get("ready").getAsBoolean()) {
				break;
			}
			context.waitTicks(10);
		}
		JsonObject readiness = info.getAsJsonObject("readiness");
		check(readiness.get("ready").getAsBoolean(), "never ready: " + readiness);
	}

	private void run(ClientGameTestContext context, McpTestClient mcp, HttpClient imageHttp) throws Exception {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		int cx = feet.get(0).getAsInt() + 12;
		int baseY = Math.max(120, feet.get(1).getAsInt() + 25);
		int cz = feet.get(2).getAsInt() + 12;

		// Clear a floating sky area so world terrain never interferes with screenshot or top_down_map.
		mcp.ok("clear", "{\"target\":{\"box\":" + box(cx - 12, baseY - 2, cz - 14, cx + 12, baseY + 28, cz + 12) + "},\"update_blocks\":false}");

		// 1. screenshot: build a bright red pillar and compare pillar shot vs sky-only shot + contact sheet + restore.
		testScreenshot(context, mcp, imageHttp, cx, baseY, cz);

		// 2. top_down_map: build a known red/gold/water pattern and verify image dimensions & pixel colours.
		testTopDownMap(context, mcp, imageHttp, cx, baseY + 18, cz);

		// 3. spawn_display / list_displays / remove_display + Axiom undo.
		testDisplayEntities(context, mcp, cx, baseY + 15, cz);

		// 4. annotate / clear_annotations.
		testAnnotations(context, mcp, cx, baseY + 14, cz);
	}

	private void testScreenshot(ClientGameTestContext context, McpTestClient mcp, HttpClient imageHttp,
								int cx, int baseY, int cz) throws Exception {
		// Build a 5x12x5 red_concrete wall/pillar centered at (cx, baseY..baseY+11, cz).
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 2, baseY, cz - 2, cx + 2, baseY + 11, cz + 2)
				+ "},\"palette\":\"red_concrete\",\"update_blocks\":false}");
		context.waitTicks(5);

		// Snapshot initial camera, FOV, HUD, and clock rate on the client thread.
		record ClientState(Entity cameraEntity, CameraType cameraType, int fov, boolean hudHidden, float clockRate) {
		}
		AtomicReference<ClientState> beforeRef = new AtomicReference<>();
		context.runOnClient(mc -> {
			Holder<WorldClock> clockHolder = mc.level.dimensionType().defaultClock()
					.or(() -> mc.level.registryAccess().get(WorldClocks.OVERWORLD))
					.orElse(null);
			float rate = clockHolder != null ? mc.level.clockManager().getInstance(clockHolder).rate() : 1f;
			beforeRef.set(new ClientState(mc.getCameraEntity(), mc.options.getCameraType(),
					mc.options.fov().get(), mc.gui.hud.isHidden(), rate));
		});
		ClientState before = beforeRef.get();

		// Shot looking directly at the red pillar at noon.
		String pillarArgs = "{\"poses\":[{\"position\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz - 8.5)
				+ "],\"look_at\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz + 0.5)
				+ "],\"fov\":65,\"label\":\"PILLAR\"}],\"width\":320,\"height\":180,\"hide_hud\":true,\"time_of_day\":6000}";
		ImageCallResult pillarRes = callWithImages(context, imageHttp, "screenshot", pillarArgs);
		check(!pillarRes.error(), "screenshot pillar error: " + pillarRes.text());
		check(pillarRes.images().size() == 1, "expected 1 screenshot image, got " + pillarRes.images().size());
		check("image/jpeg".equals(pillarRes.images().getFirst().mimeType()),
				"expected image/jpeg, got " + pillarRes.images().getFirst().mimeType());
		byte[] pillarBytes = pillarRes.images().getFirst().bytes();
		check(pillarBytes.length > 100 && (pillarBytes[0] & 0xFF) == 0xFF && (pillarBytes[1] & 0xFF) == 0xD8,
				"pillar shot should be a non-empty JPEG");
		BufferedImage pillarImg = ImageIO.read(new ByteArrayInputStream(pillarBytes));
		check(pillarImg != null && pillarImg.getWidth() == 320 && pillarImg.getHeight() == 180,
				"expected 320x180 pillar image, got " + (pillarImg == null ? "null" : pillarImg.getWidth() + "x" + pillarImg.getHeight()));

		// Sky-only shot looking straight up at noon.
		String skyArgs = "{\"poses\":[{\"position\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz - 8.5)
				+ "],\"yaw\":0,\"pitch\":-85,\"fov\":65,\"label\":\"SKY\"}],\"width\":320,\"height\":180,\"hide_hud\":true,\"time_of_day\":6000}";
		ImageCallResult skyRes = callWithImages(context, imageHttp, "screenshot", skyArgs);
		check(!skyRes.error(), "screenshot sky error: " + skyRes.text());
		check(skyRes.images().size() == 1, "expected 1 sky image");
		BufferedImage skyImg = ImageIO.read(new ByteArrayInputStream(skyRes.images().getFirst().bytes()));
		check(skyImg != null && skyImg.getWidth() == 320 && skyImg.getHeight() == 180, "expected 320x180 sky image");

		double[] pillarCenter = averageRgb(pillarImg, 128, 58, 64, 64);
		double[] skyCenter = averageRgb(skyImg, 128, 58, 64, 64);
		double colorDiff = Math.abs(pillarCenter[0] - skyCenter[0])
				+ Math.abs(pillarCenter[1] - skyCenter[1])
				+ Math.abs(pillarCenter[2] - skyCenter[2]);
		LOGGER.info("Screenshot center RGB: pillar=({},{},{}) sky=({},{},{}) diff={}",
				Math.round(pillarCenter[0]), Math.round(pillarCenter[1]), Math.round(pillarCenter[2]),
				Math.round(skyCenter[0]), Math.round(skyCenter[1]), Math.round(skyCenter[2]),
				Math.round(colorDiff));
		check(colorDiff > 40.0, "center region of pillar shot did not differ enough from sky shot (diff=" + colorDiff + ")");

		// Multi-pose contact sheet shot.
		String sheetArgs = "{\"poses\":["
				+ "{\"position\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz - 8.5)
				+ "],\"look_at\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz + 0.5) + "],\"label\":\"P1\"},"
				+ "{\"position\":[" + (cx + 0.5) + "," + (baseY + 6.0) + "," + (cz - 8.5)
				+ "],\"yaw\":0,\"pitch\":-85,\"label\":\"P2\"}"
				+ "],\"width\":320,\"height\":180,\"contact_sheet\":true,\"hide_hud\":true}";
		ImageCallResult sheetRes = callWithImages(context, imageHttp, "screenshot", sheetArgs);
		check(!sheetRes.error(), "contact_sheet error: " + sheetRes.text());
		check(sheetRes.json().get("contact_sheet").getAsBoolean(), "expected contact_sheet=true");
		check(sheetRes.images().size() == 1, "contact_sheet should return 1 tiled image");
		BufferedImage sheetImg = ImageIO.read(new ByteArrayInputStream(sheetRes.images().getFirst().bytes()));
		check(sheetImg != null && sheetImg.getWidth() == 320 && sheetImg.getHeight() == 180,
				"the contact sheet must have the requested size 320x180");
		check(sheetRes.json().get("tile_width").getAsInt() < 160 && sheetRes.json().get("tile_height").getAsInt() < 180,
				"contact sheet tile size: " + sheetRes.json());

		testAnnotationsHiddenAndCameraWarnings(context, imageHttp, mcp, cx, baseY, cz, pillarArgs, pillarImg);

		// Verify camera entity, camera type, FOV, HUD hidden flag, and world clock rate were all restored.
		AtomicReference<ClientState> afterRef = new AtomicReference<>();
		context.runOnClient(mc -> {
			Holder<WorldClock> clockHolder = mc.level.dimensionType().defaultClock()
					.or(() -> mc.level.registryAccess().get(WorldClocks.OVERWORLD))
					.orElse(null);
			float rate = clockHolder != null ? mc.level.clockManager().getInstance(clockHolder).rate() : 1f;
			afterRef.set(new ClientState(mc.getCameraEntity(), mc.options.getCameraType(),
					mc.options.fov().get(), mc.gui.hud.isHidden(), rate));
		});
		ClientState after = afterRef.get();
		check(after.cameraEntity() == before.cameraEntity(), "camera entity was not restored");
		check(after.cameraType() == before.cameraType(), "camera type was not restored");
		check(after.fov() == before.fov(), "FOV was not restored: before=" + before.fov() + " after=" + after.fov());
		check(after.hudHidden() == before.hudHidden(), "HUD visibility was not restored");
		check(Math.abs(after.clockRate() - before.clockRate()) < 1e-4f,
				"clock rate was not restored: before=" + before.clockRate() + " after=" + after.clockRate());

		// A capture cancelled in the middle restores the same state.
		StringBuilder poses = new StringBuilder();
		for (int i = 0; i < 6; i++) {
			poses.append(i == 0 ? "" : ",").append("{\"position\":[").append(cx + 0.5).append(',').append(baseY + 6.0).append(',').append(cz - 8.5 - i)
					.append("],\"look_at\":[").append(cx + 0.5).append(',').append(baseY + 6.0).append(',').append(cz + 0.5).append("],\"fov\":40}");
		}
		JsonObject started = mcp.ok("screenshot", "{\"poses\":[" + poses + "],\"width\":320,\"height\":180,\"hide_hud\":true,"
				+ "\"time_of_day\":18000,\"wait_seconds\":0}");
		String jobId = started.get("job_id").getAsString();
		context.waitTicks(2);
		mcp.ok("cancel_job", "{\"job_id\":\"" + jobId + "\"}");
		JsonObject ended = mcp.ok("job_status", "{\"job_id\":\"" + jobId + "\",\"wait_seconds\":30}");
		check(ended.get("state").getAsString().equals("cancelled"), "the screenshot job should be cancelled: " + ended);
		context.waitTicks(5);
		AtomicReference<ClientState> cancelledRef = new AtomicReference<>();
		context.runOnClient(mc -> {
			Holder<WorldClock> clockHolder = mc.level.dimensionType().defaultClock()
					.or(() -> mc.level.registryAccess().get(WorldClocks.OVERWORLD))
					.orElse(null);
			float rate = clockHolder != null ? mc.level.clockManager().getInstance(clockHolder).rate() : 1f;
			cancelledRef.set(new ClientState(mc.getCameraEntity(), mc.options.getCameraType(),
					mc.options.fov().get(), mc.gui.hud.isHidden(), rate));
		});
		ClientState cancelled = cancelledRef.get();
		check(cancelled.cameraEntity() == before.cameraEntity() && cancelled.cameraType() == before.cameraType()
				&& cancelled.fov() == before.fov() && cancelled.hudHidden() == before.hudHidden()
				&& Math.abs(cancelled.clockRate() - before.clockRate()) < 1e-4f, "a cancelled capture must restore the client: " + cancelled);
	}

	/**
	 * Annotations are hidden in screenshots by default (and drawn with hide_annotations=false), Axiom's setting is put
	 * back, and a camera inside a block is reported.
	 */
	private void testAnnotationsHiddenAndCameraWarnings(ClientGameTestContext context, HttpClient imageHttp, McpTestClient mcp,
														 int cx, int baseY, int cz, String pillarArgs, BufferedImage pillarImg) throws Exception {
		AtomicReference<Boolean> settingBefore = new AtomicReference<>();
		context.runOnClient(mc -> settingBefore.set(com.moulberry.axiom.Axiom.configuration.visuals.showAnnotations));
		JsonObject ann = mcp.ok("annotate", "{\"kind\":\"box\",\"min\":[" + (cx - 3) + "," + (baseY - 1) + "," + (cz - 3)
				+ "],\"max\":[" + (cx + 3) + "," + (baseY + 12) + "," + (cz + 3) + "],\"color\":\"#00ffff\"}");
		try {
			ImageCallResult shown = callWithImages(context, imageHttp, "screenshot",
					pillarArgs.substring(0, pillarArgs.length() - 1) + ",\"hide_annotations\":false}");
			ImageCallResult hidden = callWithImages(context, imageHttp, "screenshot", pillarArgs);
			check(!shown.error() && !hidden.error(), "annotation screenshots failed: " + shown.text() + " / " + hidden.text());
			double[] plain = averageRgb(pillarImg, 128, 58, 64, 64);
			double[] withBox = averageRgb(ImageIO.read(new ByteArrayInputStream(shown.images().getFirst().bytes())), 128, 58, 64, 64);
			double[] without = averageRgb(ImageIO.read(new ByteArrayInputStream(hidden.images().getFirst().bytes())), 128, 58, 64, 64);
			double shownDiff = Math.abs(withBox[0] - plain[0]) + Math.abs(withBox[1] - plain[1]) + Math.abs(withBox[2] - plain[2]);
			double hiddenDiff = Math.abs(without[0] - plain[0]) + Math.abs(without[1] - plain[1]) + Math.abs(without[2] - plain[2]);
			LOGGER.info("Annotation box in screenshots: shown diff {}, hidden diff {}", Math.round(shownDiff), Math.round(hiddenDiff));
			check(shownDiff > 40, "with hide_annotations=false the cyan annotation box should tint the pillar (diff " + shownDiff + ")");
			check(hiddenDiff < 20, "by default the annotation box must not show (diff " + hiddenDiff + ")");
		} finally {
			mcp.ok("clear_annotations", "{\"uuid\":\"" + ann.get("uuid").getAsString() + "\"}");
		}
		AtomicReference<Boolean> settingAfter = new AtomicReference<>();
		context.runOnClient(mc -> settingAfter.set(com.moulberry.axiom.Axiom.configuration.visuals.showAnnotations));
		check(settingAfter.get().equals(settingBefore.get()), "Axiom's show-annotations setting was not restored");

		// A camera inside the pillar is reported.
		ImageCallResult inside = callWithImages(context, imageHttp, "screenshot", "{\"poses\":[{\"position\":[" + (cx + 0.5) + ","
				+ (baseY + 6.5) + "," + (cz + 0.5) + "],\"yaw\":0,\"pitch\":0}],\"width\":160,\"height\":90}");
		check(!inside.error() && inside.json().toString().contains("inside a solid block (") && inside.json().toString().contains("red_concrete"),
				"a camera inside the pillar should be reported: " + inside.text());
	}

	private void testTopDownMap(ClientGameTestContext context, McpTestClient mcp, HttpClient imageHttp,
								int cx, int mapY, int cz) throws Exception {
		// Build a 16x16 platform at mapY: west half red_wool, east half gold_block with a 4x4 water basin in SE.
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 8, mapY, cz - 8, cx - 1, mapY, cz + 7)
				+ "},\"palette\":\"red_wool\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx, mapY, cz - 8, cx + 7, mapY, cz + 7)
				+ "},\"palette\":\"gold_block\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx + 2, mapY - 2, cz + 2, cx + 5, mapY - 2, cz + 5)
				+ "},\"palette\":\"stone\",\"update_blocks\":false}");
		// A 4x4 grass patch in the north-west corner for the biome tint of texture mode.
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 8, mapY, cz - 8, cx - 5, mapY, cz - 5)
				+ "},\"palette\":\"grass_block\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx + 2, mapY - 1, cz + 2, cx + 5, mapY, cz + 5)
				+ "},\"palette\":\"water\",\"update_blocks\":false}");
		context.waitTicks(3);

		String mapArgs = "{\"area\":{\"min\":[" + (cx - 8) + "," + (cz - 8) + "],\"max\":[" + (cx + 7) + "," + (cz + 7)
				+ "]},\"max_size\":256,\"grid_step\":8,\"compass\":true,\"markers\":[{\"x\":" + (cx - 4) + ",\"z\":" + (cz - 4)
				+ ",\"label\":\"M1\",\"color\":\"#00ff00\"},{\"x\":" + (cx + 100) + ",\"z\":" + cz + ",\"label\":\"FAR\"}]}";
		ImageCallResult res = callWithImages(context, imageHttp, "top_down_map", mapArgs);
		check(!res.error(), "top_down_map error: " + res.text());
		check(res.json().has("markers_outside") && res.json().getAsJsonArray("markers_outside").size() == 1
				&& res.json().getAsJsonArray("markers_outside").get(0).getAsJsonObject().get("label").getAsString().equals("FAR"),
				"the marker outside the map should be listed, not drawn: " + res.json());
		check(res.images().size() == 1, "expected 1 map image");
		check("image/png".equals(res.images().getFirst().mimeType()), "expected image/png");
		BufferedImage img = ImageIO.read(new ByteArrayInputStream(res.images().getFirst().bytes()));
		check(img != null && img.getWidth() == 256 && img.getHeight() == 256,
				"expected 256x256 map image, got " + (img == null ? "null" : img.getWidth() + "x" + img.getHeight()));

		// Sample clean interior pixels away from grid lines (scale = 16 px/block).
		int redPixel = img.getRGB(3 * 16 + 8, 12 * 16 + 8); // (cx-5, cz+4) -> red_wool
		int goldPixel = img.getRGB(10 * 16 + 8, 4 * 16 + 8); // (cx+2, cz-4) -> gold_block
		int waterPixel = img.getRGB(12 * 16 + 8, 12 * 16 + 8); // (cx+4, cz+4) -> water
		check(((redPixel >> 16) & 0xFF) > ((redPixel >> 8) & 0xFF) + 30,
				"red_wool pixel should be predominantly red: " + Integer.toHexString(redPixel));
		check(((goldPixel >> 16) & 0xFF) > (goldPixel & 0xFF) + 30 && ((goldPixel >> 8) & 0xFF) > (goldPixel & 0xFF) + 30,
				"gold_block pixel should be predominantly yellow: " + Integer.toHexString(goldPixel));
		check((waterPixel & 0xFF) > ((waterPixel >> 16) & 0xFF) + 30,
				"water pixel should be predominantly blue: " + Integer.toHexString(waterPixel));

		// Also exercise color_mode=texture + jpeg format.
		String texArgs = "{\"area\":{\"min\":[" + (cx - 8) + "," + (cz - 8) + "],\"max\":[" + (cx + 7) + "," + (cz + 7)
				+ "]},\"max_size\":128,\"color_mode\":\"texture\",\"format\":\"jpeg\",\"grid_step\":0,\"compass\":false}";
		ImageCallResult texRes = callWithImages(context, imageHttp, "top_down_map", texArgs);
		check(!texRes.error(), "top_down_map texture mode error: " + texRes.text());
		check("image/jpeg".equals(texRes.images().getFirst().mimeType()), "expected image/jpeg");
		BufferedImage texImg = ImageIO.read(new ByteArrayInputStream(texRes.images().getFirst().bytes()));
		check(texImg != null && texImg.getWidth() == 128 && texImg.getHeight() == 128, "expected 128x128 texture map");
		// 8 px per block: grass (cx-7, cz-7) is biome-tinted green, water (cx+4, cz+4) blue.
		double[] grass = averageRgb(texImg, 9, 9, 6, 6);
		double[] water = averageRgb(texImg, 12 * 8 + 1, 12 * 8 + 1, 6, 6);
		check(grass[1] > grass[0] + 15 && grass[1] > grass[2] + 15, "texture-mode grass should be tinted green: "
				+ java.util.Arrays.toString(grass));
		check(water[2] > water[0] + 30, "texture-mode water should be blue: " + java.util.Arrays.toString(water));
	}

	private void testDisplayEntities(ClientGameTestContext context, McpTestClient mcp, int cx, int y, int cz) {
		JsonObject blockRes = mcp.ok("spawn_display", "{\"kind\":\"block\",\"position\":[" + (cx + 0.5) + "," + y + "," + (cz + 0.5)
				+ "],\"block\":\"gold_block\",\"scale\":[1.5,1.5,1.5],\"rotation\":{\"yaw\":45},"
				+ "\"brightness\":{\"block\":15,\"sky\":15},\"glow\":true,\"glow_color\":\"#ffd700\"}");
		UUID blockId = UUID.fromString(blockRes.get("uuid").getAsString());
		check(blockRes.get("undoable").getAsBoolean(), "spawn_display should report undoable=true");

		JsonObject itemRes = mcp.ok("spawn_display", "{\"kind\":\"item\",\"position\":[" + (cx + 3.5) + "," + y + "," + (cz + 0.5)
				+ "],\"item\":\"diamond_sword\",\"billboard\":\"center\"}");
		UUID itemId = UUID.fromString(itemRes.get("uuid").getAsString());

		JsonObject textRes = mcp.ok("spawn_display", "{\"kind\":\"text\",\"position\":[" + (cx + 6.5) + "," + y + "," + (cz + 0.5)
				+ "],\"text\":\"Test Label\",\"billboard\":\"vertical\",\"shadow\":true}");
		UUID textId = UUID.fromString(textRes.get("uuid").getAsString());

		check(serverHasEntity(blockId), "block_display missing on server");
		check(serverHasEntity(itemId), "item_display missing on server");
		check(serverHasEntity(textId), "text_display missing on server");

		// list_displays should return all 3 with their payloads.
		JsonObject listed = mcp.ok("list_displays", "{\"center\":[" + (cx + 3.5) + "," + y + "," + (cz + 0.5) + "],\"radius\":16}");
		Map<String, JsonObject> byUuid = new HashMap<>();
		for (JsonElement el : listed.getAsJsonArray("displays")) {
			JsonObject d = el.getAsJsonObject();
			byUuid.put(d.get("uuid").getAsString(), d);
		}
		check(byUuid.containsKey(blockId.toString()), "list_displays missing block_display");
		check(byUuid.containsKey(itemId.toString()), "list_displays missing item_display");
		check(byUuid.containsKey(textId.toString()), "list_displays missing text_display");
		check("gold_block".equals(byUuid.get(blockId.toString()).get("block").getAsString()), "unexpected block payload");
		check("minecraft:diamond_sword".equals(byUuid.get(itemId.toString()).get("item").getAsString()), "unexpected item payload");
		check("Test Label".equals(byUuid.get(textId.toString()).get("text").getAsString()), "unexpected text payload");

		// Undo should delete the most recently spawned display (text_display) via DeleteEntityAdditionalUndoOperation.
		mcp.ok("undo", "{\"steps\":1}");
		awaitServerEntityGone(context, textId);
		check(!serverHasEntity(textId), "undo did not delete text_display on server");
		check(serverHasEntity(blockId), "undo should not have deleted earlier block_display");

		// remove_display removes the remaining two.
		JsonObject removed = mcp.ok("remove_display", "{\"uuids\":[\"" + blockId + "\",\"" + itemId + "\"]}");
		check(removed.get("removed_count").getAsInt() == 2, "expected removed_count=2: " + removed);
		check(!serverHasEntity(blockId), "block_display still on server after remove_display");
		check(!serverHasEntity(itemId), "item_display still on server after remove_display");
		check(removed.get("undoable").getAsBoolean() && removed.has("history_index"), "remove_display must be undoable: " + removed);

		// Undo of the removal spawns both again from their saved data (Axiom's own UUIDs are kept).
		JsonObject undoRemove = mcp.ok("undo", "{}");
		check(undoRemove.get("history_index").getAsInt() == removed.get("history_index").getAsInt() - 1, "undo remove index: " + undoRemove);
		awaitServerEntityPresent(context, blockId);
		awaitServerEntityPresent(context, itemId);
		check(serverHasEntity(blockId) && serverHasEntity(itemId), "undo of remove_display should bring both displays back");
		JsonObject relisted = mcp.ok("list_displays", "{\"center\":[" + (cx + 0.5) + "," + y + "," + (cz + 0.5) + "],\"radius\":8}");
		boolean goldBack = false;
		for (var element : relisted.getAsJsonArray("displays")) {
			JsonObject display = element.getAsJsonObject();
			goldBack |= display.get("uuid").getAsString().equals(blockId.toString()) && display.has("block")
					&& "gold_block".equals(display.get("block").getAsString());
		}
		check(goldBack, "the respawned block display should be gold_block again: " + relisted);

		// A display the user made with a command (not through Axiom) can be removed and comes back on undo too.
		int ux = cx + 6;
		singleplayer.getServer().runCommand("summon minecraft:block_display " + ux + " " + y + " " + cz
				+ " {block_state:\"minecraft:emerald_block\"}");
		context.waitTicks(5);
		String userDisplay = null;
		for (int attempt = 0; attempt < 40 && userDisplay == null; attempt++) {
			JsonObject near = mcp.ok("list_displays", "{\"center\":[" + ux + "," + y + "," + cz + "],\"radius\":1.5}");
			for (var element : near.getAsJsonArray("displays")) {
				JsonObject display = element.getAsJsonObject();
				if (display.has("block") && "emerald_block".equals(display.get("block").getAsString())) {
					userDisplay = element.getAsJsonObject().get("uuid").getAsString();
				}
			}
			context.waitTicks(2);
		}
		check(userDisplay != null, "the summoned display should be listed");
		JsonObject removedUser = mcp.ok("remove_display", "{\"uuid\":\"" + userDisplay + "\"}");
		check(removedUser.get("removed_count").getAsInt() == 1, "remove user display: " + removedUser);
		awaitServerEntityGone(context, UUID.fromString(userDisplay));
		check(!serverHasEntity(UUID.fromString(userDisplay)), "user display still on server after remove_display");
		mcp.ok("undo", "{}");
		boolean emeraldBack = false;
		for (int attempt = 0; attempt < 40 && !emeraldBack; attempt++) {
			JsonObject near = mcp.ok("list_displays", "{\"center\":[" + ux + "," + y + "," + cz + "],\"radius\":1.5}");
			for (var element : near.getAsJsonArray("displays")) {
				JsonObject display = element.getAsJsonObject();
				emeraldBack |= display.has("block") && "emerald_block".equals(display.get("block").getAsString());
			}
			context.waitTicks(2);
		}
		check(emeraldBack, "undo should respawn the user's display (with a new UUID)");
	}

	private void testAnnotations(ClientGameTestContext context, McpTestClient mcp, int cx, int y, int cz) {
		// Clear any pre-existing annotations first.
		mcp.ok("clear_annotations", "{}");

		JsonObject textAnn = mcp.ok("annotate", "{\"kind\":\"text\",\"text\":\"Build tower here\",\"position\":["
				+ (cx + 0.5) + "," + y + "," + (cz + 0.5) + "],\"color\":\"#00ff00\",\"scale\":1.5}");
		UUID textUuid = UUID.fromString(textAnn.get("uuid").getAsString());

		JsonObject boxAnn = mcp.ok("annotate", "{\"kind\":\"box\",\"min\":[" + (cx - 2) + "," + y + "," + (cz - 2)
				+ "],\"max\":[" + (cx + 2) + "," + (y + 4) + "," + (cz + 2) + "],\"color\":\"#00e5ff\"}");
		UUID boxUuid = UUID.fromString(boxAnn.get("uuid").getAsString());

		JsonObject lineAnn = mcp.ok("annotate", "{\"kind\":\"line\",\"points\":[[" + (cx - 3) + "," + y + "," + cz
				+ "],[" + (cx + 3) + "," + y + "," + cz + "]],\"color\":\"#ffd700\"}");
		UUID lineUuid = UUID.fromString(lineAnn.get("uuid").getAsString());

		AtomicReference<Boolean> allPresent = new AtomicReference<>(false);
		context.runOnClient(mc -> allPresent.set(
				Annotations.getData(textUuid) != null
						&& Annotations.getData(boxUuid) != null
						&& Annotations.getData(lineUuid) != null
						&& Annotations.totalCount() >= 3));
		check(allPresent.get(), "not all 3 annotations present in Axiom Annotations cache");

		// Remove one by UUID.
		JsonObject clearOne = mcp.ok("clear_annotations", "{\"uuid\":\"" + textUuid + "\"}");
		check(clearOne.get("removed_count").getAsInt() == 1, "expected removed_count=1: " + clearOne);
		check(clearOne.get("remaining_annotations").getAsInt() >= 2, "expected >=2 remaining: " + clearOne);

		// Clear all remaining annotations.
		JsonObject clearAll = mcp.ok("clear_annotations", "{}");
		check(clearAll.get("remaining_annotations").getAsInt() == 0, "expected 0 remaining after clear_annotations: " + clearAll);
		AtomicReference<Integer> countAfter = new AtomicReference<>(-1);
		context.runOnClient(mc -> countAfter.set(Annotations.totalCount()));
		check(countAfter.get() == 0, "Annotations.totalCount() should be 0 after clear_annotations");
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Helpers

	private record DecodedImage(String mimeType, byte[] bytes) {
	}

	private record ImageCallResult(boolean error, String text, JsonObject json, List<DecodedImage> images) {
	}

	private ImageCallResult callWithImages(ClientGameTestContext context, HttpClient http, String tool, String argumentsJson) {
		URI endpoint = URI.create("http://127.0.0.1:" + McpTestClient.port() + "/mcp");
		String body = "{\"jsonrpc\":\"2.0\",\"id\":" + requestIds.incrementAndGet()
				+ ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + argumentsJson + "}}";
		HttpRequest request = HttpRequest.newBuilder(endpoint)
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header("MCP-Protocol-Version", "2025-06-18")
				.timeout(Duration.ofSeconds(150))
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
		CompletableFuture<HttpResponse<String>> future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
		int ticks = 0;
		while (!future.isDone()) {
			if (ticks++ > MAX_TICKS) {
				future.cancel(true);
				throw new AssertionError(tool + " did not answer within " + MAX_TICKS + " ticks");
			}
			context.waitTick();
		}
		HttpResponse<String> response = future.join();
		check(response.statusCode() == 200, tool + ": HTTP " + response.statusCode() + " " + response.body());
		JsonObject envelope = JsonParser.parseString(response.body()).getAsJsonObject();
		check(!envelope.has("error"), tool + ": JSON-RPC error " + envelope.get("error"));
		JsonObject result = envelope.getAsJsonObject("result");
		boolean error = result.has("isError") && result.get("isError").getAsBoolean();
		String text = "";
		JsonObject json = null;
		List<DecodedImage> images = new ArrayList<>();
		for (JsonElement el : result.getAsJsonArray("content")) {
			JsonObject item = el.getAsJsonObject();
			String type = item.get("type").getAsString();
			if ("text".equals(type) && text.isEmpty()) {
				text = item.get("text").getAsString();
				if (text.startsWith("{")) {
					json = JsonParser.parseString(text).getAsJsonObject();
				}
			} else if ("image".equals(type)) {
				String mime = item.get("mimeType").getAsString();
				byte[] bytes = Base64.getDecoder().decode(item.get("data").getAsString());
				images.add(new DecodedImage(mime, bytes));
			}
		}
		return new ImageCallResult(error, text, json, images);
	}

	private boolean serverHasEntity(UUID uuid) {
		return singleplayer.getServer().computeOnServer(server -> {
			for (ServerLevel level : server.getAllLevels()) {
				if (level.getEntity(uuid) != null) {
					return true;
				}
			}
			return false;
		});
	}

	private void awaitServerEntityPresent(ClientGameTestContext context, UUID uuid) {
		for (int i = 0; i < 60; i++) {
			if (serverHasEntity(uuid)) {
				return;
			}
			context.waitTick();
		}
	}

	private void awaitServerEntityGone(ClientGameTestContext context, UUID uuid) {
		for (int i = 0; i < 60; i++) {
			if (!serverHasEntity(uuid)) {
				return;
			}
			context.waitTick();
		}
	}

	private static double[] averageRgb(BufferedImage img, int x0, int y0, int w, int h) {
		long r = 0, g = 0, b = 0;
		int count = 0;
		for (int y = y0; y < Math.min(img.getHeight(), y0 + h); y++) {
			for (int x = x0; x < Math.min(img.getWidth(), x0 + w); x++) {
				int rgb = img.getRGB(x, y);
				r += (rgb >> 16) & 0xFF;
				g += (rgb >> 8) & 0xFF;
				b += rgb & 0xFF;
				count++;
			}
		}
		return count == 0 ? new double[]{0, 0, 0} : new double[]{(double) r / count, (double) g / count, (double) b / count};
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":[" + x0 + "," + y0 + "," + z0 + "],\"max\":[" + x1 + "," + y1 + "," + z1 + "]}";
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
