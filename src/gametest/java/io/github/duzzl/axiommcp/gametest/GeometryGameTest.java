package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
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
 * End-to-end test: every geometry tool (place_shape, draw_path, draw_surface, draw_line, draw_text,
 * revolve, twist, array) called over real HTTP JSON-RPC in a cleared area, verified on the integrated
 * server, and undone cleanly.
 */
public class GeometryGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP geometry test");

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
			run(context, mcp);
			LOGGER.info("GEOMETRY TOOLS OK");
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
		check(info != null && info.getAsJsonObject("readiness").get("ready").getAsBoolean(), "never ready: " + info);
	}

	private void run(ClientGameTestContext context, McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		int ox = feet.get(0).getAsInt();
		int oz = feet.get(2).getAsInt();
		// Work high in clear sky above any worldgen trees/hills, within nearby loaded chunks.
		int by = Math.max(feet.get(1).getAsInt() + 24, 140);

		int baseHistory = mcp.ok("server_info", "{}").get("history_index").getAsInt();

		// 1. place_shape: solid sphere, hollow dome with weighted palette, 2D plane disk, and oversize refusal
		testPlaceShape(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 2. draw_path: catmull_rom spline, catenary arch with stairs_and_slabs, flat ribbon
		testDrawPath(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 3. draw_surface: bezier grid with thickness, convex hull, smart_surface
		testDrawSurface(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 4. draw_line: DDA with brush radius + triangles
		testDrawLine(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 5. draw_text: simple (east -> constant Z), fancy (south -> constant X), font path traversal refusal
		testDrawText(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 6. revolve: lathe a vertical profile into a circular ring around pivot
		testRevolve(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 7. twist: twist a flat slab by 90 degrees while preserving user Axiom Selection
		testTwist(context, mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 8. array: linear translate + RotSprite rotate + explicit undo check
		testArrayAndUndo(mcp, ox, by, oz, baseHistory);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 8b. array rotate on the user's live selection keeps that selection
		testArrayRotateSelection(context, mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);

		// 9. extend_to_ground keeps hollow shapes hollow; surface thickness and array rotate limits
		testGroundExtensionAndLimits(mcp, ox, by, oz);
		revertAndVerifyEmpty(mcp, baseHistory, ox - 24, by - 2, oz - 24, ox + 24, by + 24, oz + 24);
	}

	private void testArrayRotateSelection(ClientGameTestContext context, McpTestClient mcp, int ox, int by, int oz) {
		BlockPos min = new BlockPos(ox + 4, by + 2, oz);
		BlockPos max = new BlockPos(ox + 5, by + 3, oz + 1);
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox + 4, by + 2, oz, ox + 5, by + 3, oz + 1)
				+ "},\"palette\":\"gold_block\",\"update_blocks\":false}");
		context.runOnClient(mc -> {
			Selection.clearSelectionNoHistory();
			Selection.setBuffer(new SelectionBuffer.AABB(min, max));
		});
		try {
			// One copy, evenly spaced: half a turn around the pivot puts it on the -X side.
			JsonObject rot = mcp.ok("array", "{\"target\":{\"selection\":true},\"mode\":\"rotate\",\"count\":1,"
					+ "\"pivot\":[" + ox + "," + (by + 2) + "," + oz + "],\"update_blocks\":false}");
			check(rot.get("changed_blocks").getAsInt() >= 6, "selection array rotate placed too few blocks: " + rot);
			check(countBlock(ox - 7, by + 1, oz - 3, ox - 3, by + 4, oz + 3, "gold_block") > 0,
					"selection array rotate did not place the copy opposite the pivot");
			boolean preserved = context.computeOnClient(mc -> {
				SelectionBuffer buf = Selection.getSelectionBuffer();
				return buf instanceof SelectionBuffer.AABB aabb && aabb.min().equals(min) && aabb.max().equals(max);
			});
			check(preserved, "array rotate did not keep the user's selection");
		} finally {
			context.runOnClient(mc -> Selection.clearSelectionNoHistory());
		}
	}

	private void testGroundExtensionAndLimits(McpTestClient mcp, int ox, int by, int oz) {
		// Hollow sphere away from the player: only the lowest block of each column may be extended down.
		int sx = ox + 18, sy = by + 8, sz = oz + 18;
		JsonObject hollow = mcp.ok("place_shape", "{\"shape\":\"sphere\",\"center\":[" + sx + "," + sy + "," + sz
				+ "],\"size\":[7,7,7],\"hollow\":true,\"extend_to_ground\":true,\"palette\":\"stone\",\"update_blocks\":false}");
		check(hollow.get("changed_blocks").getAsInt() > 60, "extended hollow sphere too small: " + hollow);
		check(serverBlock(sx, sy, sz).equals("air"), "extend_to_ground filled the hollow sphere's centre");
		check(serverBlock(sx, sy + 2, sz).equals("air"), "extend_to_ground filled the hollow sphere's upper interior");
		check(serverBlock(sx, sy - 5, sz).equals("stone"), "extend_to_ground did not extend below the sphere");

		// Thickness above 1 is refused for the non-grid surface modes.
		McpTestClient.Result thick = mcp.call("draw_surface", "{\"mode\":\"hull\",\"points\":["
				+ "[" + ox + "," + by + "," + oz + "],[" + (ox + 4) + "," + by + "," + oz + "],"
				+ "[" + ox + "," + by + "," + (oz + 4) + "],[" + ox + "," + (by + 4) + "," + oz + "]],"
				+ "\"thickness\":2,\"palette\":\"stone\",\"update_blocks\":false}");
		check(thick.error() && thick.text().contains("thickness"), "hull with thickness 2 should be refused: " + thick.text());

		// Array rotate refuses sources above its position limit before reading them.
		McpTestClient.Result big = mcp.call("array", "{\"target\":{\"box\":" + box(ox - 40, by, oz - 40, ox + 40, by + 39, oz + 40)
				+ "},\"mode\":\"rotate\",\"count\":2,\"pivot\":[" + ox + "," + by + "," + oz + "],\"update_blocks\":false}");
		check(big.error() && big.text().contains("source positions"), "oversize array rotate should be refused: " + big.text());
	}

	private void testPlaceShape(McpTestClient mcp, int ox, int by, int oz) {
		// Solid sphere diameter 11 (r = 5.5 -> ~697 blocks, discrete tolerance 480..800)
		int sx = ox, sy = by + 6, sz = oz;
		JsonObject sphere = mcp.ok("place_shape", "{\"shape\":\"sphere\",\"center\":[" + sx + "," + sy + "," + sz
				+ "],\"size\":[11,11,11],\"palette\":\"stone\",\"update_blocks\":false}");
		int sphereChanged = sphere.get("changed_blocks").getAsInt();
		check(sphere.has("history_index") && sphere.has("bounds"), "sphere result missing fields: " + sphere);
		check(sphere.get("history_description").getAsString().startsWith("AI: "), "sphere description prefix: " + sphere);
		int sphereServer = countBlock(sx - 7, sy - 7, sz - 7, sx + 7, sy + 7, sz + 7, "stone");
		check(sphereServer == sphereChanged, "sphere server count " + sphereServer + " != changed " + sphereChanged);
		check(sphereServer >= 480 && sphereServer <= 800, "sphere volume out of expected range: " + sphereServer);
		check(serverBlock(sx, sy, sz).equals("stone"), "sphere center must be stone");

		// Hollow dome as the guides recommend it (cutoff 0.5 without pivot_from_base: its flat base lies at center) with a
		// weighted palette and the model's own history description
		int dx = ox + 14, dy = by + 2, dz = oz;
		JsonObject dome = mcp.ok("place_shape", "{\"shape\":\"sphere\",\"center\":[" + dx + "," + dy + "," + dz
				+ "],\"size\":[9,9,9],\"hollow\":true,\"cutoff\":0.5,"
				+ "\"palette\":[{\"block\":\"stone_bricks\",\"weight\":1},{\"block\":\"mossy_stone_bricks\",\"weight\":1}],"
				+ "\"seed\":42,\"update_blocks\":false,\"description\":\"test dome\"}");
		check(dome.get("changed_blocks").getAsInt() > 40, "dome placed too few blocks: " + dome);
		check(dome.get("history_description").getAsString().equals("AI: test dome"), "place_shape description: " + dome);
		check(dome.getAsJsonObject("bounds").getAsJsonArray("min").get(1).getAsInt() == dy, "the dome's base must be at center: " + dome);
		check(serverBlock(dx, dy + 1, dz).equals("air"), "hollow dome interior should be air");
		check(countBlock(dx - 5, dy - 3, dz - 5, dx + 5, dy - 1, dz + 5, "stone_bricks") == 0, "cutoff placed below the base");
		int plain = countBlock(dx - 5, dy, dz - 5, dx + 5, dy + 6, dz + 5, "stone_bricks");
		int mossy = countBlock(dx - 5, dy, dz - 5, dx + 5, dy + 6, dz + 5, "mossy_stone_bricks");
		check(plain > 0 && mossy > 0, "weighted palette did not mix blocks: plain=" + plain + " mossy=" + mossy);

		// 2D plane shape (disk) must honor center (ShapeCalculation ignores targetPosition for planes)
		int px = ox - 14, py = by + 3, pz = oz;
		JsonObject disk = mcp.ok("place_shape", "{\"shape\":\"disk\",\"center\":[" + px + "," + py + "," + pz
				+ "],\"size\":[9,1,9],\"palette\":\"gold_block\",\"update_blocks\":false}");
		int diskCount = countBlock(px - 6, py, pz - 6, px + 6, py, pz + 6, "gold_block");
		check(diskCount >= 45 && diskCount <= 85, "disk count out of range: " + diskCount + " (" + disk + ")");
		check(serverBlock(px, py, pz).equals("gold_block"), "disk center missing");
		check(countBlock(px - 6, py + 1, pz - 6, px + 6, py + 2, pz + 6, "gold_block") == 0, "disk must be 1 block thick");

		// Requested sizes are exact by default (center_even_diameters true); even sizes put the extra block on the + side.
		int ex = ox - 20, ey = by + 4, ez = oz + 20;
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[2,18,2],\"pivot_from_base\":true", ex, ey, ez,
				new int[]{ex, ey, ez, ex + 1, ey + 17, ez + 1}, 72);
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[2,18,2]", ex, ey, ez,
				new int[]{ex, ey - 8, ez, ex + 1, ey + 9, ez + 1}, 72);
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[4,4,4],\"pivot_from_base\":true", ex, ey, ez,
				new int[]{ex - 1, ey, ez - 1, ex + 2, ey + 3, ez + 2}, 64);
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[4,4,4]", ex, ey, ez,
				new int[]{ex - 1, ey - 1, ez - 1, ex + 2, ey + 2, ez + 2}, 64);
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[3,17,3],\"pivot_from_base\":true", ex, ey, ez,
				new int[]{ex - 1, ey, ez - 1, ex + 1, ey + 16, ez + 1}, 153);
		checkShapeBounds(mcp, "\"shape\":\"sphere\",\"size\":[4,4,4]", ex, ey, ez,
				new int[]{ex - 1, ey - 1, ez - 1, ex + 2, ey + 2, ez + 2}, -1);
		checkShapeBounds(mcp, "\"shape\":\"disk\",\"size\":[4,1,4]", ex, ey, ez,
				new int[]{ex - 1, ey, ez - 1, ex + 2, ey, ez + 2}, -1);
		// Axiom's other mode, on request: each even dimension loses one block.
		checkShapeBounds(mcp, "\"shape\":\"cuboid\",\"size\":[2,18,2],\"pivot_from_base\":true,\"center_even_diameters\":false",
				ex, ey, ez, new int[]{ex, ey, ez, ex, ey + 16, ez}, 17);

		// Oversize shape must be refused before rasterizing
		McpTestClient.Result huge = mcp.call("place_shape", "{\"shape\":\"cuboid\",\"center\":[" + ox + "," + by + "," + oz
				+ "],\"size\":[512,512,512],\"palette\":\"stone\"}");
		check(huge.error() && huge.text().contains("maxBlocksPerEdit"), "oversize shape should fail with limit hint: " + huge.text());
	}

	/** Dry-runs a shape at [x, y, z] and checks its bounds (and block count unless {@code count} is -1). */
	private static void checkShapeBounds(McpTestClient mcp, String spec, int x, int y, int z, int[] expected, int count) {
		JsonObject r = mcp.ok("place_shape", "{" + spec + ",\"center\":[" + x + "," + y + "," + z
				+ "],\"palette\":\"stone\",\"dry_run\":true}");
		JsonArray min = r.getAsJsonObject("bounds").getAsJsonArray("min");
		JsonArray max = r.getAsJsonObject("bounds").getAsJsonArray("max");
		int[] got = {min.get(0).getAsInt(), min.get(1).getAsInt(), min.get(2).getAsInt(),
				max.get(0).getAsInt(), max.get(1).getAsInt(), max.get(2).getAsInt()};
		check(java.util.Arrays.equals(got, expected), "{" + spec + "} bounds " + java.util.Arrays.toString(got) + " != "
				+ java.util.Arrays.toString(expected) + ": " + r);
		check(count < 0 || r.get("would_change_blocks").getAsInt() == count, "{" + spec + "} block count: " + r);
	}

	private void testDrawPath(McpTestClient mcp, int ox, int by, int oz) {
		// Catmull-Rom spline connecting 3 control points
		int x0 = ox - 10, x1 = ox, x2 = ox + 10;
		JsonObject spline = mcp.ok("draw_path", "{\"points\":["
				+ "{\"pos\":[" + x0 + "," + (by + 2) + "," + oz + "]},"
				+ "{\"pos\":[" + x1 + "," + (by + 7) + "," + oz + "]},"
				+ "{\"pos\":[" + x2 + "," + (by + 2) + "," + oz + "]}],"
				+ "\"curve\":\"catmull_rom\",\"profile\":\"round\",\"radius\":1,\"palette\":\"oak_planks\",\"update_blocks\":false}");
		check(spline.get("changed_blocks").getAsInt() > 40, "spline changed too few blocks: " + spline);
		check(serverBlock(x0, by + 2, oz).equals("oak_planks"), "spline start endpoint missing");
		check(serverBlock(x2, by + 2, oz).equals("oak_planks"), "spline end endpoint missing");
		check(countBlock(x1 - 1, by + 5, oz - 1, x1 + 1, by + 8, oz + 1, "oak_planks") > 0, "spline apex missing");

		// Catenary arch with stairs_and_slabs smoothing
		int cz = oz + 8;
		JsonObject arch = mcp.ok("draw_path", "{\"points\":["
				+ "{\"pos\":[" + (ox - 8) + "," + (by + 2) + "," + cz + "]},"
				+ "{\"pos\":[" + (ox + 8) + "," + (by + 2) + "," + cz + "]}],"
				+ "\"curve\":\"catenary\",\"inverted\":true,\"slack\":25,\"profile\":\"round\",\"radius\":1,"
				+ "\"stairs_and_slabs\":true,\"palette\":\"stone_bricks\",\"update_blocks\":false}");
		check(arch.get("changed_blocks").getAsInt() > 15, "catenary arch placed too few blocks: " + arch);
		int stairs = countBlock(ox - 10, by, cz - 3, ox + 10, by + 14, cz + 3, "stone_brick_stairs");
		int slabs = countBlock(ox - 10, by, cz - 3, ox + 10, by + 14, cz + 3, "stone_brick_slab");
		check(stairs + slabs > 0, "stairs_and_slabs produced no stairs or slabs: stairs=" + stairs + " slabs=" + slabs);

		// Flat ribbon profile
		int fz = oz - 8;
		JsonObject ribbon = mcp.ok("draw_path", "{\"points\":["
				+ "{\"pos\":[" + (ox - 6) + "," + (by + 2) + "," + fz + "]},"
				+ "{\"pos\":[" + (ox + 6) + "," + (by + 2) + "," + fz + "]}],"
				+ "\"curve\":\"dda\",\"profile\":\"flat\",\"radius\":2,\"palette\":\"cobblestone\",\"update_blocks\":false}");
		check(ribbon.get("changed_blocks").getAsInt() >= 25, "flat ribbon too small: " + ribbon);
	}

	private void testDrawSurface(McpTestClient mcp, int ox, int by, int oz) {
		// Bezier 2x2 grid with thickness 2
		JsonObject bezier = mcp.ok("draw_surface", "{\"mode\":\"bezier\",\"grid\":["
				+ "[[" + (ox - 4) + "," + (by + 2) + "," + (oz - 4) + "],[" + (ox + 4) + "," + (by + 5) + "," + (oz - 4) + "]],"
				+ "[[" + (ox - 4) + "," + (by + 2) + "," + (oz + 4) + "],[" + (ox + 4) + "," + (by + 3) + "," + (oz + 4) + "]]],"
				+ "\"thickness\":2,\"palette\":\"white_wool\",\"update_blocks\":false}");
		check(bezier.get("changed_blocks").getAsInt() > 80, "bezier thickened surface too small: " + bezier);

		// 3D convex hull (tetrahedron)
		int hx = ox + 10, hy = by + 2, hz = oz;
		JsonObject hull = mcp.ok("draw_surface", "{\"mode\":\"hull\",\"points\":["
				+ "[" + hx + "," + hy + "," + hz + "],"
				+ "[" + (hx + 6) + "," + hy + "," + hz + "],"
				+ "[" + hx + "," + hy + "," + (hz + 6) + "],"
				+ "[" + hx + "," + (hy + 6) + "," + hz + "]],"
				+ "\"palette\":\"prismarine\",\"update_blocks\":false}");
		check(hull.get("changed_blocks").getAsInt() >= 30, "convex hull too small: " + hull);
		check(serverBlock(hx + 1, hy + 1, hz + 1).equals("prismarine"), "convex hull interior should be filled");

		// Smart surface over a 3D point cloud
		int sx = ox - 14, sy = by + 2, sz = oz;
		JsonObject smart = mcp.ok("draw_surface", "{\"mode\":\"smart_surface\",\"points\":["
				+ "[" + sx + "," + sy + "," + sz + "],"
				+ "[" + (sx + 6) + "," + sy + "," + sz + "],"
				+ "[" + (sx + 6) + "," + sy + "," + (sz + 6) + "],"
				+ "[" + sx + "," + sy + "," + (sz + 6) + "],"
				+ "[" + (sx + 3) + "," + (sy + 4) + "," + (sz + 3) + "]],"
				+ "\"palette\":\"sandstone\",\"update_blocks\":false}");
		check(smart.get("changed_blocks").getAsInt() > 20, "smart_surface too small: " + smart);
	}

	private void testDrawLine(McpTestClient mcp, int ox, int by, int oz) {
		// DDA line with sphere brush radius 1
		int x0 = ox - 6, y0 = by + 2, z0 = oz;
		int x1 = ox + 6, y1 = by + 6, z1 = oz;
		JsonObject line = mcp.ok("draw_line", "{\"points\":[[" + x0 + "," + y0 + "," + z0 + "],[" + x1 + "," + y1 + "," + z1 + "]],"
				+ "\"mode\":\"dda\",\"radius\":1,\"brush_shape\":\"sphere\",\"palette\":\"oak_log\",\"update_blocks\":false}");
		check(line.get("changed_blocks").getAsInt() > 40, "thick dda line too small: " + line);
		check(serverBlock(x0, y0, z0).equals("oak_log"), "line start missing");
		check(serverBlock(x0, y0 + 1, z0).equals("oak_log"), "line brush radius missing");
		check(serverBlock(x1, y1, z1).equals("oak_log"), "line end missing");

		// Triangle mode
		int tz = oz + 8;
		JsonObject tri = mcp.ok("draw_line", "{\"points\":["
				+ "[" + (ox - 4) + "," + (by + 2) + "," + tz + "],"
				+ "[" + (ox + 4) + "," + (by + 2) + "," + tz + "],"
				+ "[" + ox + "," + (by + 8) + "," + tz + "]],"
				+ "\"mode\":\"triangles\",\"palette\":\"iron_block\",\"update_blocks\":false}");
		check(tri.get("changed_blocks").getAsInt() >= 18, "triangle too small: " + tri);
		check(serverBlock(ox, by + 4, tz).equals("iron_block"), "triangle interior missing");
	}

	private void testDrawText(McpTestClient mcp, int ox, int by, int oz) {
		// Simple text along east (+X): must stay in the z == oz plane
		int tx = ox - 8, ty = by + 2, tz = oz;
		JsonObject simple = mcp.ok("draw_text", "{\"origin\":[" + tx + "," + ty + "," + tz
				+ "],\"text\":\"HI\",\"direction\":\"east\",\"size\":10,\"palette\":\"emerald_block\",\"update_blocks\":false}");
		int simpleChanged = simple.get("changed_blocks").getAsInt();
		check(simpleChanged > 10, "simple text placed too few blocks: " + simple);
		int inPlane = countBlock(tx - 4, ty - 4, tz, tx + 24, ty + 16, tz, "emerald_block");
		check(inPlane == simpleChanged, "east text must lie strictly in z=" + tz + " plane: inPlane=" + inPlane + " total=" + simpleChanged);

		// Fancy text along south (+Z): must stay in the x == fx plane and use stairs/slabs
		int fx = ox - 14, fy = by + 2, fz = oz - 6;
		JsonObject fancy = mcp.ok("draw_text", "{\"origin\":[" + fx + "," + fy + "," + fz
				+ "],\"text\":\"A\",\"direction\":\"south\",\"size\":8,\"fancy\":true,\"palette\":\"stone_bricks\",\"update_blocks\":false}");
		int fancyChanged = fancy.get("changed_blocks").getAsInt();
		check(fancyChanged > 8, "fancy text placed too few blocks: " + fancy);
		int fancyFull = countBlock(fx, fy - 4, fz - 4, fx, fy + 16, fz + 20, "stone_bricks");
		int fancyStairs = countBlock(fx, fy - 4, fz - 4, fx, fy + 16, fz + 20, "stone_brick_stairs");
		int fancySlabs = countBlock(fx, fy - 4, fz - 4, fx, fy + 16, fz + 20, "stone_brick_slab");
		check(fancyFull + fancyStairs + fancySlabs == fancyChanged, "south fancy text escaped x=" + fx + " plane");
		check(fancyStairs + fancySlabs > 0, "fancy text produced no stairs/slabs");

		// Path traversal font must be rejected cleanly
		McpTestClient.Result badFont = mcp.call("draw_text", "{\"origin\":[" + ox + "," + by + "," + oz
				+ "],\"text\":\"X\",\"font\":\"../evil.ttf\",\"palette\":\"stone\"}");
		check(badFont.error(), "font path traversal must be rejected: " + badFont.text());
	}

	private void testRevolve(McpTestClient mcp, int ox, int by, int oz) {
		// Place a vertical 1x3x1 profile at (ox + 4, by + 1..3, oz)
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox + 4, by + 1, oz, ox + 4, by + 3, oz)
				+ "},\"palette\":\"red_concrete\",\"update_blocks\":false}");
		JsonObject rev = mcp.ok("revolve", "{\"target\":{\"box\":" + box(ox + 4, by + 1, oz, ox + 4, by + 3, oz)
				+ "},\"pivot\":[" + ox + "," + (by + 1) + "," + oz + "],\"axis\":\"y\",\"angle\":360,\"update_blocks\":false}");
		check(rev.get("changed_blocks").getAsInt() >= 40, "revolve placed too few blocks: " + rev);
		check(serverBlock(ox + 4, by + 2, oz).equals("red_concrete"), "revolve +X missing");
		check(serverBlock(ox - 4, by + 2, oz).equals("red_concrete"), "revolve -X missing");
		check(serverBlock(ox, by + 2, oz + 4).equals("red_concrete"), "revolve +Z missing");
		check(serverBlock(ox, by + 2, oz - 4).equals("red_concrete"), "revolve -Z missing");
		check(serverBlock(ox, by + 2, oz).equals("air"), "revolve center should stay air");
	}

	private void testTwist(ClientGameTestContext context, McpTestClient mcp, int ox, int by, int oz) {
		// Set an explicit user Selection before twist to verify Selection save/restore
		BlockPos savedMin = new BlockPos(ox + 16, by, oz + 16);
		BlockPos savedMax = new BlockPos(ox + 18, by + 2, oz + 18);
		context.runOnClient(mc -> {
			Selection.clearSelectionNoHistory();
			Selection.setBuffer(new SelectionBuffer.AABB(savedMin, savedMax));
		});
		try {
			// Build a 7x9x1 vertical slab aligned along X; twisting 90deg around Y rotates the top along Z
			String slabBox = box(ox - 3, by + 1, oz, ox + 3, by + 9, oz);
			mcp.ok("fill", "{\"target\":{\"box\":" + slabBox + "},\"palette\":\"bricks\",\"update_blocks\":false}");
			JsonObject twisted = mcp.ok("twist", "{\"target\":{\"box\":" + slabBox + "},\"angle\":90,\"axis\":\"y\",\"update_blocks\":false}");
			check(twisted.get("changed_blocks").getAsInt() > 10, "twist changed too few blocks: " + twisted);
			// Top layer (by + 9) should now have bricks away from z == oz
			int offPlaneTop = countBlock(ox - 1, by + 9, oz + 1, ox + 1, by + 9, oz + 4, "bricks")
					+ countBlock(ox - 1, by + 9, oz - 4, ox + 1, by + 9, oz - 1, "bricks");
			check(offPlaneTop > 0, "90-degree twist did not rotate top of slab off z=" + oz);

			// Verify user's Selection was preserved untouched
			boolean preserved = context.computeOnClient(mc -> {
				SelectionBuffer buf = Selection.getSelectionBuffer();
				return buf instanceof SelectionBuffer.AABB aabb && aabb.min().equals(savedMin) && aabb.max().equals(savedMax);
			});
			check(preserved, "twist did not preserve user's Axiom selection");
		} finally {
			context.runOnClient(mc -> Selection.clearSelectionNoHistory());
		}
	}

	private void testArrayAndUndo(McpTestClient mcp, int ox, int by, int oz, int baseHistory) {
		// Build a 2x2x2 diamond cube at (ox + 4..5, by + 2..3, oz..oz+1)
		String cube = box(ox + 4, by + 2, oz, ox + 5, by + 3, oz + 1);
		mcp.ok("fill", "{\"target\":{\"box\":" + cube + "},\"palette\":\"diamond_block\",\"update_blocks\":false}");

		// Linear translate array: 3 copies shifted by [4, 0, 0]
		JsonObject lin = mcp.ok("array", "{\"target\":{\"box\":" + cube
				+ "},\"mode\":\"translate\",\"count\":3,\"step\":[4,0,0],\"update_blocks\":false}");
		check(lin.get("changed_blocks").getAsInt() == 24, "translate array should place 3x8=24 blocks: " + lin);
		check(serverBlock(ox + 8, by + 2, oz).equals("diamond_block"), "copy 1 missing");
		check(serverBlock(ox + 12, by + 2, oz).equals("diamond_block"), "copy 2 missing");
		check(serverBlock(ox + 16, by + 2, oz).equals("diamond_block"), "copy 3 missing");

		// Radial rotate array (RotSprite): 3 copies around (ox, by + 2, oz) -> 90/180/270 deg
		JsonObject rot = mcp.ok("array", "{\"target\":{\"box\":" + cube
				+ "},\"mode\":\"rotate\",\"count\":3,\"pivot\":[" + ox + "," + (by + 2) + "," + oz + "],\"update_blocks\":false}");
		int rotIndex = rot.get("history_index").getAsInt();
		check(rot.get("changed_blocks").getAsInt() >= 18, "rotate array placed too few blocks: " + rot);
		// Opposite side (-X) should have diamond blocks
		int opposite = countBlock(ox - 7, by + 1, oz - 3, ox - 3, by + 4, oz + 3, "diamond_block");
		check(opposite > 0, "rotate array did not place copy on opposite side of pivot");

		// Explicit undo removes the rotate array while keeping the translate array
		JsonObject undo = mcp.ok("undo", "{\"steps\":1}");
		check(undo.get("history_index").getAsInt() == rotIndex - 1, "undo history_index mismatch: " + undo);
		check(countBlock(ox - 7, by + 1, oz - 3, ox - 3, by + 4, oz + 3, "diamond_block") == 0, "undo did not clear rotate array");
		check(serverBlock(ox + 16, by + 2, oz).equals("diamond_block"), "undo should have kept earlier translate array");
	}

	private void revertAndVerifyEmpty(McpTestClient mcp, int baseHistory, int x0, int y0, int z0, int x1, int y1, int z1) {
		JsonObject rev = mcp.ok("revert_to", "{\"history_index\":" + baseHistory + "}");
		check(rev.get("history_index").getAsInt() == baseHistory, "revert_to failed: " + rev);
		int nonAir = singleplayer.getServer().computeOnServer(server -> {
			int n = 0;
			BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) {
						if (!server.overworld().getBlockState(mp.set(x, y, z)).isAir()) {
							n++;
						}
					}
				}
			}
			return n;
		});
		check(nonAir == 0, "revert_to left " + nonAir + " non-air blocks in test arena");
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":[" + x0 + "," + y0 + "," + z0 + "],\"max\":[" + x1 + "," + y1 + "," + z1 + "]}";
	}

	private int countBlock(int x0, int y0, int z0, int x1, int y1, int z1, String blockPath) {
		return singleplayer.getServer().computeOnServer(server -> {
			int count = 0;
			BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) {
						if (name(server.overworld().getBlockState(mp.set(x, y, z))).equals(blockPath)) {
							count++;
						}
					}
				}
			}
			return count;
		});
	}

	private String serverBlock(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> name(server.overworld().getBlockState(new BlockPos(x, y, z))));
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
