package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * End-to-end test: builds a test hill, wall, and basin in singleplayer, exercises the stroke target and all 14 terrain
 * tools over real HTTP JSON-RPC, checks plausible effects on the integrated server, and verifies undo for every tool.
 */
public class TerrainGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP terrain test");

	private TestSingleplayerContext singleplayer;

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(mc -> mc.options.pauseOnLostFocus = false);
		try (TestSingleplayerContext world = context.worldBuilder()
				.adjustSettings(settings -> {
					settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
					settings.setAllowCommands(true);
				})
				.create();
			 McpTestClient mcp = new McpTestClient(context)) {
			singleplayer = world;
			context.waitTicks(20);
			awaitReady(context, mcp);
			run(mcp);
			LOGGER.info("TERRAIN TOOLS OK");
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

	private void run(McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		int cx = feet.get(0).getAsInt() + 20;
		int baseY = Math.max(80, feet.get(1).getAsInt() + 12);
		int cz = feet.get(2).getAsInt() + 20;

		// Build a clean floating test arena (37x37 slab with stone/dirt/grass) so spawn terrain never interferes.
		mcp.ok("clear", "{\"target\":{\"box\":" + box(cx - 18, baseY + 1, cz - 18, cx + 18, baseY + 26, cz + 18) + "},\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 18, baseY - 3, cz - 18, cx + 18, baseY - 2, cz + 18) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 18, baseY - 1, cz - 18, cx + 18, baseY - 1, cz + 18) + "},\"palette\":\"dirt\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 18, baseY, cz - 18, cx + 18, baseY, cz + 18) + "},\"palette\":\"moss_block\",\"update_blocks\":false}");

		// Build a stepped hill at (cx, baseY+1..baseY+7, cz)
		mcp.ok("fill", "{\"target\":{\"cylinder\":{\"center\":[" + cx + "," + (baseY + 1) + "," + cz + "],\"radius\":8,\"height\":2}},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"cylinder\":{\"center\":[" + cx + "," + (baseY + 3) + "," + cz + "],\"radius\":5,\"height\":2}},\"palette\":\"dirt\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"cylinder\":{\"center\":[" + cx + "," + (baseY + 5) + "," + cz + "],\"radius\":3,\"height\":2}},\"palette\":\"moss_block\",\"update_blocks\":false}");
		// Add a sharp 1x3 protrusion on top of the hill for melt/smooth testing
		mcp.ok("set_blocks", "{\"blocks\":["
				+ "{\"pos\":[" + cx + "," + (baseY + 7) + "," + cz + "],\"block\":\"stone\"},"
				+ "{\"pos\":[" + cx + "," + (baseY + 8) + "," + cz + "],\"block\":\"stone\"},"
				+ "{\"pos\":[" + cx + "," + (baseY + 9) + "," + cz + "],\"block\":\"stone\"}"
				+ "],\"update_blocks\":false}");

		BoxBounds hillBox = new BoxBounds(cx - 14, baseY - 3, cz - 14, cx + 14, baseY + 20, cz + 14);
		Map<BlockPos, BlockState> hillBefore = serverStates(hillBox);
		int hillSolidBefore = countSolid(hillBefore);

		// 1. sculpt (add + undo, subtract + undo)
		JsonObject sculptAdd = mcp.ok("sculpt", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 6, cz) + "," + pt(cx + 3, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"mode\":\"add\",\"strength\":0.8,\"update_blocks\":false}");
		check(sculptAdd.get("changed_blocks").getAsInt() > 0, "sculpt add changed nothing: " + sculptAdd);
		check(countSolid(serverStates(hillBox)) > hillSolidBefore, "sculpt add should increase solid blocks");
		undoAndVerify(mcp, hillBox, hillBefore, "sculpt add");

		JsonObject sculptSub = mcp.ok("sculpt", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"mode\":\"subtract\",\"strength\":0.8,\"update_blocks\":false}");
		check(sculptSub.get("changed_blocks").getAsInt() > 0, "sculpt subtract changed nothing: " + sculptSub);
		check(countSolid(serverStates(hillBox)) < hillSolidBefore, "sculpt subtract should decrease solid blocks");
		undoAndVerify(mcp, hillBox, hillBefore, "sculpt subtract");

		// sculpt follows a stroke with a sphere brush only; region targets and other shapes are refused
		McpTestClient.Result sculptBox = mcp.call("sculpt", "{\"target\":{\"box\":" + box(cx - 2, baseY + 1, cz - 2, cx + 2, baseY + 3, cz + 2)
				+ "},\"update_blocks\":false}");
		check(sculptBox.error(), "sculpt with a box target must be refused: " + sculptBox.text());
		McpTestClient.Result sculptCube = mcp.call("sculpt", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"cube\",\"radius\":3}}},\"update_blocks\":false}");
		check(sculptCube.error() && sculptCube.text().contains("sphere"), "sculpt with a cube brush must be refused: " + sculptCube.text());

		// Polyline limits (checked when the arguments are parsed, before any work)
		McpTestClient.Result wideStroke = mcp.call("smooth", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 5, cz) + ","
				+ pt(cx + 1500, baseY + 5, cz) + "],\"brush\":{\"shape\":\"sphere\",\"radius\":2}}},\"update_blocks\":false}");
		check(wideStroke.error() && wideStroke.text().contains("spans"), "a stroke spanning 1500 blocks must be refused: " + wideStroke.text());
		StringBuilder zigzag = new StringBuilder();
		for (int i = 0; i < 40; i++) {
			if (i > 0) {
				zigzag.append(',');
			}
			zigzag.append(pt(cx + (i % 2 == 0 ? 0 : 600), baseY + 5, cz));
		}
		McpTestClient.Result longPath = mcp.call("elevation", "{\"points\":[" + zigzag + "],\"update_blocks\":false}");
		check(longPath.error() && longPath.text().contains("long"), "a 23,400-block polyline must be refused: " + longPath.text());
		McpTestClient.Result wideSlope = mcp.call("slope", "{\"from\":" + pt(cx, baseY, cz) + ",\"to\":" + pt(cx + 2000, baseY + 5, cz)
				+ ",\"update_blocks\":false}");
		check(wideSlope.error(), "a slope spanning 2000 blocks must be refused: " + wideSlope.text());

		// 2. smooth (stroke and box target, both through Axiom's smooth tool)
		JsonObject smoothStroke = mcp.ok("smooth", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":6}}},\"strength\":2.0,\"mode\":\"normal\",\"fix_edges\":true,\"update_blocks\":false}");
		check(smoothStroke.get("changed_blocks").getAsInt() > 0, "smooth stroke changed nothing: " + smoothStroke);
		McpTestClient.Result smoothHuge = mcp.call("smooth", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":40}}},\"dry_run\":true}");
		check(smoothHuge.error() && smoothHuge.text().contains("limited to radius"), "smooth radius 40 should be refused: " + smoothHuge.text());
		int afterSmoothSolid = countSolid(serverStates(hillBox));
		int diffSolid = Math.abs(afterSmoothSolid - hillSolidBefore);
		check(diffSolid <= Math.max(25, hillSolidBefore / 10),
				"smooth should roughly preserve solid block count: before=" + hillSolidBefore + " after=" + afterSmoothSolid);
		undoAndVerify(mcp, hillBox, hillBefore, "smooth stroke");

		JsonObject smoothBox = mcp.ok("smooth", "{\"target\":{\"box\":" + box(cx - 5, baseY + 1, cz - 5, cx + 5, baseY + 9, cz + 5)
				+ "},\"strength\":2.0,\"mode\":\"normal\",\"iterations\":2,\"update_blocks\":false}");
		check(smoothBox.get("changed_blocks").getAsInt() > 0, "smooth box changed nothing: " + smoothBox);
		int smoothEntries = smoothBox.get("history_entries").getAsInt();
		check(smoothEntries >= 1 && smoothEntries <= 2, "smooth box with 2 iterations should make 1 or 2 entries: " + smoothBox);
		if (smoothEntries == 2) {
			mcp.ok("undo", "{}");
		}
		undoAndVerify(mcp, hillBox, hillBefore, "smooth box");

		// 3. roughen
		JsonObject roughen = mcp.ok("roughen", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 4, cz)
				+ "],\"brush\":{\"shape\":\"octahedron\",\"radius\":6}}},\"ratio\":0.25,\"min_faces\":1,\"update_blocks\":false}");
		check(roughen.get("changed_blocks").getAsInt() > 0, "roughen changed nothing: " + roughen);
		undoAndVerify(mcp, hillBox, hillBefore, "roughen");

		// 4. distort
		JsonObject distort = mcp.ok("distort", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 4, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":7}}},\"scale\":8,\"strength\":2.0,\"iterations\":2,\"seed\":11,\"update_blocks\":false}");
		check(distort.get("changed_blocks").getAsInt() > 0, "distort changed nothing: " + distort);
		undoAndVerify(mcp, hillBox, hillBefore, "distort");

		// 5. elevation (raise with falloff + bundled Axiom heightmap)
		int topBefore = serverTopY(cx + 1, cz, baseY - 2, baseY + 20);
		JsonObject elev = mcp.ok("elevation", "{\"points\":[" + pt(cx, baseY + 6, cz)
				+ "],\"mode\":\"raise\",\"radius\":6,\"amount\":5,\"falloff\":\"smooth\",\"update_blocks\":false}");
		check(elev.get("changed_blocks").getAsInt() > 0, "elevation changed nothing: " + elev);
		int topAfter = serverTopY(cx + 1, cz, baseY - 2, baseY + 22);
		check(topAfter >= topBefore + 3, "elevation should raise hill height: before=" + topBefore + " after=" + topAfter);
		undoAndVerify(mcp, hillBox, hillBefore, "elevation raise");

		JsonObject elevMap = mcp.ok("elevation", "{\"points\":[" + pt(cx, baseY + 6, cz)
				+ "],\"mode\":\"raise\",\"radius\":8,\"amount\":6,\"heightmap\":\"dunes/simple_50\",\"rotation\":30,\"update_blocks\":false}");
		check(elevMap.get("changed_blocks").getAsInt() > 0, "elevation heightmap changed nothing: " + elevMap);
		undoAndVerify(mcp, hillBox, hillBefore, "elevation heightmap");

		// 6. slope (plane + cone)
		JsonObject slopePlane = mcp.ok("slope", "{\"from\":" + pt(cx - 8, baseY, cz - 10) + ",\"to\":" + pt(cx + 8, baseY + 6, cz - 10)
				+ ",\"shape\":\"plane\",\"radius\":4,\"falloff\":\"linear\",\"update_blocks\":false}");
		check(slopePlane.get("changed_blocks").getAsInt() > 0, "slope plane changed nothing: " + slopePlane);
		int lowSide = serverTopY(cx - 6, cz - 10, baseY - 2, baseY + 15);
		int highSide = serverTopY(cx + 6, cz - 10, baseY - 2, baseY + 15);
		check(highSide > lowSide + 2, "slope plane should incline upward: low=" + lowSide + " high=" + highSide);
		undoAndVerify(mcp, hillBox, hillBefore, "slope plane");

		JsonObject slopeCone = mcp.ok("slope", "{\"from\":" + pt(cx, baseY + 10, cz - 10) + ",\"to\":" + pt(cx + 5, baseY, cz - 10)
				+ ",\"shape\":\"cone\",\"radius\":5,\"falloff\":\"circular\",\"update_blocks\":false}");
		check(slopeCone.get("changed_blocks").getAsInt() > 0, "slope cone changed nothing: " + slopeCone);
		undoAndVerify(mcp, hillBox, hillBefore, "slope cone");

		// 7. rock (with extend_to_ground + capsule brush)
		JsonObject rock = mcp.ok("rock", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx + 10, baseY + 5, cz)
				+ "],\"brush\":{\"shape\":\"capsule\",\"radius\":3,\"height\":2}}},\"palette\":\"cobblestone\","
				+ "\"noisiness\":0.5,\"smoothing\":1.5,\"meld\":2.0,\"extend_to_ground\":true,\"seed\":5,\"update_blocks\":false}");
		check(rock.get("changed_blocks").getAsInt() > 0, "rock changed nothing: " + rock);
		check(serverBlock(cx + 10, baseY + 1, cz).equals("cobblestone"), "rock extend_to_ground should reach ground");
		undoAndVerify(mcp, hillBox, hillBefore, "rock");

		// 8. weld (concave seam at base of hill)
		JsonObject weld = mcp.ok("weld", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx + 6, baseY + 2, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"palette\":\"bricks\",\"update_blocks\":false}");
		check(weld.get("changed_blocks").getAsInt() > 0, "weld changed nothing: " + weld);
		undoAndVerify(mcp, hillBox, hillBefore, "weld");

		// 9. melt (erode sharp 1x3 spire on top of hill)
		JsonObject melt = mcp.ok("melt", "{\"target\":{\"stroke\":{\"points\":[" + pt(cx, baseY + 8, cz)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"update_blocks\":false}");
		check(melt.get("changed_blocks").getAsInt() > 0, "melt changed nothing: " + melt);
		check(serverBlock(cx, baseY + 9, cz).equals("air"), "melt should erode the top of the spire");
		undoAndVerify(mcp, hillBox, hillBefore, "melt");

		// 10. shatter (carve & replace)
		JsonObject shatterCarve = mcp.ok("shatter", "{\"target\":{\"box\":" + box(cx - 5, baseY + 1, cz - 5, cx + 5, baseY + 4, cz + 5)
				+ "},\"mode\":\"carve\",\"scale\":4,\"width\":1,\"axis\":\"y\",\"seed\":2,\"update_blocks\":false}");
		check(shatterCarve.get("changed_blocks").getAsInt() > 0, "shatter carve changed nothing: " + shatterCarve);
		check(countSolid(serverStates(hillBox)) < hillSolidBefore, "shatter carve should remove blocks");
		undoAndVerify(mcp, hillBox, hillBefore, "shatter carve");

		JsonObject shatterReplace = mcp.ok("shatter", "{\"target\":{\"box\":" + box(cx - 5, baseY + 1, cz - 5, cx + 5, baseY + 4, cz + 5)
				+ "},\"mode\":\"replace\",\"palette\":\"gold_block\",\"scale\":4,\"width\":1,\"axis\":\"3d\",\"seed\":2,\"update_blocks\":false}");
		check(shatterReplace.get("changed_blocks").getAsInt() > 0, "shatter replace changed nothing: " + shatterReplace);
		undoAndVerify(mcp, hillBox, hillBefore, "shatter replace");

		// 11. fluid_ball (snow on hill)
		JsonObject fluidSnow = mcp.ok("fluid_ball", "{\"points\":[" + pt(cx, baseY + 9, cz)
				+ "],\"fluid\":\"snow\",\"brush\":{\"shape\":\"sphere\",\"radius\":2},\"quality\":4,\"max_time_ms\":1500,\"require_support\":true}");
		check(fluidSnow.get("changed_blocks").getAsInt() > 0, "fluid_ball snow changed nothing: " + fluidSnow);
		undoAndVerify(mcp, hillBox, hillBefore, "fluid_ball snow");

		// 12. blend (spread & warp on a two-material granite/diorite patch)
		int bx = cx - 12, bz = cz + 8;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx, baseY, bz, bx + 3, baseY, bz + 7) + "},\"palette\":\"granite\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx + 4, baseY, bz, bx + 7, baseY, bz + 7) + "},\"palette\":\"diorite\",\"update_blocks\":false}");
		BoxBounds blendBox = new BoxBounds(bx - 1, baseY - 1, bz - 1, bx + 8, baseY + 1, bz + 8);
		Map<BlockPos, BlockState> blendBefore = serverStates(blendBox);

		JsonObject blendSpread = mcp.ok("blend", "{\"target\":{\"box\":" + box(bx, baseY, bz, bx + 7, baseY, bz + 7)
				+ "},\"mode\":\"spread\",\"distance\":3,\"spread_power\":0.8,\"seed\":3,\"update_blocks\":false}");
		check(blendSpread.get("changed_blocks").getAsInt() > 0, "blend spread changed nothing: " + blendSpread);
		undoAndVerify(mcp, blendBox, blendBefore, "blend spread");

		JsonObject blendWarp = mcp.ok("blend", "{\"target\":{\"box\":" + box(bx, baseY, bz, bx + 7, baseY, bz + 7)
				+ "},\"mode\":\"warp\",\"distance\":4,\"scale\":4,\"seed\":9,\"update_blocks\":false}");
		check(blendWarp.get("changed_blocks").getAsInt() > 0, "blend warp changed nothing: " + blendWarp);
		undoAndVerify(mcp, blendBox, blendBefore, "blend warp");

		// 13. extrude (expand & shrink on a 5x5 vertical wall)
		int wx = cx + 12, wz = cz - 12;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(wx, baseY + 1, wz, wx, baseY + 5, wz + 4) + "},\"palette\":\"andesite\",\"update_blocks\":false}");
		BoxBounds wallBox = new BoxBounds(wx - 2, baseY + 1, wz - 1, wx + 4, baseY + 6, wz + 5);
		Map<BlockPos, BlockState> wallBefore = serverStates(wallBox);

		JsonObject extrudeExp = mcp.ok("extrude", "{\"start\":" + pt(wx, baseY + 3, wz + 2)
				+ ",\"direction\":\"east\",\"count\":2,\"shrink\":false,\"compare\":\"block\",\"limit\":500,\"update_blocks\":false}");
		check(extrudeExp.get("changed_blocks").getAsInt() == 50, "extrude expand expected 50 blocks: " + extrudeExp);
		check(serverBlock(wx + 2, baseY + 3, wz + 2).equals("andesite"), "extrude expand layer missing");
		undoAndVerify(mcp, wallBox, wallBefore, "extrude expand");

		JsonObject extrudeShrink = mcp.ok("extrude", "{\"start\":" + pt(wx, baseY + 3, wz + 2)
				+ ",\"direction\":\"east\",\"count\":1,\"shrink\":true,\"compare\":\"block\",\"limit\":500,\"update_blocks\":false}");
		check(extrudeShrink.get("changed_blocks").getAsInt() == 25, "extrude shrink expected 25 blocks: " + extrudeShrink);
		check(serverBlock(wx, baseY + 3, wz + 2).equals("air"), "extrude shrink should clear wall");
		undoAndVerify(mcp, wallBox, wallBefore, "extrude shrink");

		// 14. floodfill (leak detection on gapped basin -> seal -> water fill with waterlogging + undo)
		int fx = cx - 15, fz = cz - 15;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(fx, baseY + 1, fz, fx + 6, baseY + 4, fz + 6)
				+ "},\"mode\":\"walls\",\"palette\":\"stone_bricks\",\"update_blocks\":false}");
		// Put a waterloggable slab on the interior floor and punch a 1-block leak gap in the east wall
		mcp.ok("set_blocks", "{\"blocks\":["
				+ "{\"pos\":[" + (fx + 3) + "," + (baseY + 1) + "," + (fz + 3) + "],\"block\":\"oak_slab[type=bottom]\"},"
				+ "{\"pos\":[" + (fx + 6) + "," + (baseY + 1) + "," + (fz + 3) + "],\"block\":\"air\"}"
				+ "],\"update_blocks\":false}");
		BoxBounds basinBox = new BoxBounds(fx, baseY + 1, fz, fx + 6, baseY + 5, fz + 6);

		JsonObject leak = mcp.ok("floodfill", "{\"start\":" + pt(fx + 2, baseY + 2, fz + 2)
				+ ",\"water\":true,\"detect_leaks\":true,\"limit\":500,\"update_blocks\":false}");
		check(leak.get("leaked").getAsBoolean(), "floodfill should detect leak in gapped basin: " + leak);
		check(leak.get("changed_blocks").getAsInt() == 0, "leaked floodfill must change 0 blocks: " + leak);
		check(leak.getAsJsonArray("leak_path").size() >= 2, "leak_path should be populated: " + leak);

		// Without leak detection a fill that stops at its limit says so (and is partial)
		JsonObject partial = mcp.ok("floodfill", "{\"start\":" + pt(fx + 2, baseY + 2, fz + 2)
				+ ",\"water\":true,\"limit\":60,\"dry_run\":true}");
		check(partial.get("limit_reached").getAsBoolean(), "a fill cut off by its limit must report limit_reached: " + partial);
		check(partial.has("warning"), "a partial fill must carry a warning: " + partial);

		// Seal the gap and floodfill with water
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + (fx + 6) + "," + (baseY + 1) + "," + (fz + 3) + "],\"block\":\"stone_bricks\"}],\"update_blocks\":false}");
		Map<BlockPos, BlockState> basinSealed = serverStates(basinBox);

		JsonObject filled = mcp.ok("floodfill", "{\"start\":" + pt(fx + 2, baseY + 2, fz + 2)
				+ ",\"water\":true,\"detect_leaks\":true,\"limit\":500,\"update_blocks\":false}");
		check(!filled.get("leaked").getAsBoolean(), "sealed basin must not leak: " + filled);
		check(!filled.get("limit_reached").getAsBoolean(), "sealed basin fill must be complete: " + filled);
		check(filled.get("changed_blocks").getAsInt() == 50, "sealed 5x2x5 basin should fill 50 blocks (incl. waterlogged slab): " + filled);
		check(serverBlock(fx + 2, baseY + 2, fz + 2).equals("water"), "basin interior should be water");
		String slabState = serverState(fx + 3, baseY + 1, fz + 3);
		check(slabState.contains("oak_slab") && slabState.contains("waterlogged=true"),
				"oak_slab inside water floodfill must be waterlogged: " + slabState);
		undoAndVerify(mcp, basinBox, basinSealed, "floodfill water");

		// 14b. fluid_ball (water inside sealed basin)
		JsonObject fluidWater = mcp.ok("fluid_ball", "{\"points\":[" + pt(fx + 3, baseY + 3, fz + 3)
				+ "],\"fluid\":\"water\",\"brush\":{\"shape\":\"sphere\",\"radius\":1},\"quality\":4,\"max_time_ms\":1500}");
		check(fluidWater.get("changed_blocks").getAsInt() > 0, "fluid_ball water changed nothing: " + fluidWater);
		check(fluidWater.get("simulation_iterations").getAsInt() > 0, "fluid_ball water should report iterations: " + fluidWater);
		check(serverBlock(fx + 2, baseY + 1, fz + 2).equals("water"), "fluid_ball water should pool at basin floor");
		undoAndVerify(mcp, basinBox, basinSealed, "fluid_ball water");

		testSmoothMarginAndFluidCap(mcp, cx - 50, baseY + 40, cz - 50);
	}

	/**
	 * The loaded-chunk check uses the margin Axiom's smooth tool asks for itself: a change just beyond it does not
	 * change the result, a change right next to the brush does (so the comparison is sensitive). Also: a refusal names
	 * the checked bounds, and fluid_ball's max_blocks stops the flow near the requested size on open ground.
	 */
	private void testSmoothMarginAndFluidCap(McpTestClient mcp, int x0, int y, int z0) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x0 - 16, y - 3, z0 - 16, x0 + 16, y, z0 + 16) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x0, y + 1, z0 - 16, x0 + 16, y + 4, z0 + 16) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		String dab = "{\"target\":{\"stroke\":{\"points\":[" + pt(x0, y + 2, z0) + "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},"
				+ "\"strength\":2,\"update_blocks\":false}";
		BoxBounds brushBox = new BoxBounds(x0 - 4, y - 4, z0 - 4, x0 + 4, y + 8, z0 + 4);
		JsonObject plainRun = mcp.ok("smooth", dab.substring(0, dab.length() - 1) + ",\"description\":\"soften step\"}");
		check(plainRun.get("history_description").getAsString().equals("AI: soften step"), "smooth description: " + plainRun);
		int margin = plainRun.get("read_margin_blocks").getAsInt();
		check(margin >= 1 && margin <= 8, "smooth at strength 2 should read a few blocks around the brush: " + plainRun);
		Map<BlockPos, BlockState> plain = serverStates(brushBox);
		mcp.ok("undo", "{}");
		for (int distance : new int[]{1, margin + 1}) {
			// A stone wall on the high side and a trench on the low side, `distance` blocks outside the brush.
			int wx = x0 + 4 + distance;
			int hx = x0 - 4 - distance;
			mcp.ok("fill", "{\"target\":{\"box\":" + box(wx, y + 5, z0 - 4, wx + 1, y + 14, z0 + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
			mcp.ok("clear", "{\"target\":{\"box\":" + box(hx - 1, y - 3, z0 - 4, hx, y, z0 + 4) + "},\"update_blocks\":false}");
			mcp.ok("smooth", dab);
			Map<BlockPos, BlockState> perturbed = serverStates(brushBox);
			int differing = 0;
			for (Map.Entry<BlockPos, BlockState> entry : plain.entrySet()) {
				int x = entry.getKey().getX();
				boolean changedByUs = (x >= wx && x <= wx + 1) || (x >= hx - 1 && x <= hx);
				if (!changedByUs && !entry.getValue().equals(perturbed.get(entry.getKey()))) {
					differing++;
				}
			}
			LOGGER.info("smooth margin {}: a change {} blocks outside the brush alters {} blocks", margin, distance, differing);
			if (distance == 1) {
				check(differing > 0, "a change right next to the brush should alter the smoothing (test not sensitive)");
			} else {
				check(differing == 0, "a change beyond Axiom's read margin altered " + differing + " blocks");
			}
			mcp.ok("undo", "{\"steps\":3}");
		}

		// Refusal far outside the loaded area names the checked bounds and chunk range.
		McpTestClient.Result far = mcp.call("smooth", "{\"target\":{\"stroke\":{\"points\":[" + pt(x0 + 4000, y, z0)
				+ "],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}},\"strength\":2,\"dry_run\":true}");
		check(far.error() && far.text().contains("Checked: target bounds x " + (x0 + 3996) + ".." + (x0 + 4004))
				&& far.text().contains("chunks x"), "far smooth should be refused with the checked bounds: " + far.text());

		// fluid_ball on an open plate: max_blocks stops the sheet near the requested size.
		int fy = y + 20;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x0 - 20, fy - 1, z0 - 20, x0 + 20, fy - 1, z0 + 20) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		JsonObject capped = mcp.ok("fluid_ball", "{\"points\":[" + pt(x0, fy + 3, z0) + "],\"brush\":{\"shape\":\"sphere\",\"radius\":1},"
				+ "\"max_blocks\":300,\"max_time_ms\":3000,\"quality\":12,\"dry_run\":true}");
		check(capped.get("stopped_at_max_blocks").getAsInt() == 300, "fluid_ball should stop at max_blocks: " + capped);
		int wrote = capped.get("would_change_blocks").getAsInt();
		// The cap is checked between simulation slices, so the result overshoots by a varying amount (measured 293..489).
		check(wrote >= 150 && wrote <= 600, "fluid_ball with max_blocks 300 should write about 300 blocks: " + capped);
		mcp.ok("undo", "{\"steps\":2}");
		mcp.ok("undo", "{}");
	}

	private void undoAndVerify(McpTestClient mcp, BoxBounds box, Map<BlockPos, BlockState> expected, String label) {
		mcp.ok("undo", "{}");
		Map<BlockPos, BlockState> now = serverStates(box);
		for (Map.Entry<BlockPos, BlockState> entry : expected.entrySet()) {
			BlockState actual = now.get(entry.getKey());
			if (!actual.equals(entry.getValue())) {
				throw new AssertionError("undo after " + label + " did not restore " + entry.getKey()
						+ ": got " + actual + ", expected " + entry.getValue());
			}
		}
	}

	private record BoxBounds(int x0, int y0, int z0, int x1, int y1, int z1) {
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":[" + x0 + "," + y0 + "," + z0 + "],\"max\":[" + x1 + "," + y1 + "," + z1 + "]}";
	}

	private static String pt(int x, int y, int z) {
		return "[" + x + "," + y + "," + z + "]";
	}

	private Map<BlockPos, BlockState> serverStates(BoxBounds b) {
		return singleplayer.getServer().computeOnServer(server -> {
			Map<BlockPos, BlockState> states = new HashMap<>();
			for (int x = b.x0(); x <= b.x1(); x++) {
				for (int y = b.y0(); y <= b.y1(); y++) {
					for (int z = b.z0(); z <= b.z1(); z++) {
						BlockPos pos = new BlockPos(x, y, z);
						states.put(pos, server.overworld().getBlockState(pos));
					}
				}
			}
			return states;
		});
	}

	private int serverTopY(int x, int z, int minY, int maxY) {
		return singleplayer.getServer().computeOnServer(server -> {
			for (int y = maxY; y >= minY; y--) {
				if (!server.overworld().getBlockState(new BlockPos(x, y, z)).isAir()) {
					return y;
				}
			}
			return minY;
		});
	}

	private String serverState(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(new BlockPos(x, y, z)).toString());
	}

	private String serverBlock(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> name(server.overworld().getBlockState(new BlockPos(x, y, z))));
	}

	private static int countSolid(Map<BlockPos, BlockState> states) {
		int n = 0;
		for (BlockState s : states.values()) {
			if (!s.isAir()) {
				n++;
			}
		}
		return n;
	}

	private static String name(BlockState state) {
		return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
