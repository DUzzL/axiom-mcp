package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Paint and Lua tools end to end over HTTP: paint_noise shares, paint_gradient bands, autoshade, smooth_snow, set_biome/paint_biome
 * with undo on the server, run_lua per_block and once, an endless loop stopped within the limit, forbidden globals,
 * presets and macros.
 */
public class PaintLuaGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP paint/lua test");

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
			checkLuaApiAllowList(context);
			run(mcp);
			LOGGER.info("PAINT AND LUA TOOLS OK");
		}
	}

	/**
	 * Every global Axiom's LuaHelper.initializeGeneric creates is either on our allow-list or replaced by our own
	 * function, and every allowed name still exists. Fails with the full difference.
	 */
	private static void checkLuaApiAllowList(ClientGameTestContext context) {
		java.util.Set<String> names = context.computeOnClient(mc -> {
			org.luaj.vm2.Globals api = new org.luaj.vm2.Globals();
			com.moulberry.axiom.mask.LuaHelper.initializeGeneric(api, null);
			java.util.Set<String> keys = new java.util.TreeSet<>();
			org.luaj.vm2.LuaValue key = org.luaj.vm2.LuaValue.NIL;
			while (true) {
				org.luaj.vm2.Varargs next = api.next(key);
				key = next.arg1();
				if (key.isnil()) {
					break;
				}
				keys.add(key.tojstring());
			}
			return keys;
		});
		java.util.Set<String> unknown = new java.util.TreeSet<>(names);
		unknown.removeAll(io.github.duzzl.axiommcp.integration.LuaAdapter.AXIOM_ALLOWED);
		unknown.removeAll(io.github.duzzl.axiommcp.integration.LuaAdapter.OURS);
		java.util.Set<String> missing = new java.util.TreeSet<>(io.github.duzzl.axiommcp.integration.LuaAdapter.AXIOM_ALLOWED);
		missing.removeAll(names);
		check(unknown.isEmpty() && missing.isEmpty(), "Axiom's Lua API differs from the allow-list: new names " + unknown + ", missing names "
				+ missing + ", all names " + names);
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

	private void run(McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		int ox = feet.get(0).getAsInt() - 20;
		int oz = feet.get(2).getAsInt();
		int by = Math.max(feet.get(1).getAsInt() + 24, 140);
		int base = mcp.ok("server_info", "{}").get("history_index").getAsInt();

		testPaintNoise(mcp, ox, by, oz);
		revert(mcp, base);
		testPaintGradient(mcp, ox, by, oz);
		revert(mcp, base);
		testPaintAndAutoshade(mcp, ox, by, oz);
		revert(mcp, base);
		testSmoothSnow(mcp, ox, by, oz);
		revert(mcp, base);
		testBiomes(mcp, ox, by, oz);
		revert(mcp, base);
		testLuaPerBlock(mcp, ox, by, oz);
		revert(mcp, base);
		testLuaOnce(mcp, ox, by, oz);
		revert(mcp, base);
		testLuaIsSelected(mcp, ox, by, oz);
		revert(mcp, base);
		testLuaPresets(mcp, ox, by, oz);
		revert(mcp, base);
		testLuaLimitsAndSandbox(mcp, ox, by, oz);
		check(countNonAir(ox - 2, by - 2, oz - 2, ox + 42, by + 22, oz + 12) == 0, "arena not empty at the end");
	}

	private void wall(McpTestClient mcp, int ox, int by, int oz, String block) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz + 5, ox + 39, by + 19, oz + 5) + "},\"palette\":\"" + block
				+ "\",\"update_blocks\":false}");
	}

	private void testPaintNoise(McpTestClient mcp, int ox, int by, int oz) {
		wall(mcp, ox, by, oz, "stone");
		JsonObject result = mcp.ok("paint_noise", "{\"target\":{\"box\":" + box(ox, by, oz + 3, ox + 39, by + 19, oz + 7) + "},"
				+ "\"palette\":[{\"block\":\"cobblestone\",\"weight\":5},{\"block\":\"andesite\",\"weight\":3},{\"block\":\"diorite\","
				+ "\"weight\":2}],\"scale\":3,\"seed\":7,\"update_blocks\":false}");
		check(result.get("history_description").getAsString().startsWith("AI: "), "noise description: " + result);
		int total = 40 * 20;
		int cobble = countBlock(ox, by, oz + 5, ox + 39, by + 19, oz + 5, "cobblestone");
		int andesite = countBlock(ox, by, oz + 5, ox + 39, by + 19, oz + 5, "andesite");
		int diorite = countBlock(ox, by, oz + 5, ox + 39, by + 19, oz + 5, "diorite");
		LOGGER.info("noise shares: cobblestone {}, andesite {}, diorite {} of {}", cobble, andesite, diorite, total);
		check(cobble + andesite + diorite == total, "noise left other blocks: " + (total - cobble - andesite - diorite));
		check(cobble > total * 0.30 && cobble < total * 0.70, "cobblestone share off: " + cobble);
		check(andesite > total * 0.12 && andesite < total * 0.48, "andesite share off: " + andesite);
		check(diorite > total * 0.05 && diorite < total * 0.40, "diorite share off: " + diorite);
		check(countNonAir(ox, by, oz + 3, ox + 39, by + 19, oz + 4) == 0, "noise painted air");
	}

	private void testPaintGradient(McpTestClient mcp, int ox, int by, int oz) {
		wall(mcp, ox, by, oz, "stone");
		String[] order = {"white_concrete", "light_gray_concrete", "gray_concrete", "black_concrete"};
		mcp.ok("paint_gradient", "{\"target\":{\"box\":" + box(ox, by, oz + 5, ox + 39, by + 19, oz + 5) + "},\"from\":[" + ox + ","
				+ by + "," + (oz + 5) + "],\"to\":[" + (ox + 39) + "," + by + "," + (oz + 5) + "],\"palette\":[{\"block\":\"white_concrete\"},"
				+ "{\"block\":\"light_gray_concrete\"},{\"block\":\"gray_concrete\"},{\"block\":\"black_concrete\"}],\"dither\":\"nearest\","
				+ "\"update_blocks\":false}");
		int previous = 0;
		for (int dx = 0; dx < 40; dx++) {
			String top = serverBlock(ox + dx, by + 19, oz + 5);
			String bottom = serverBlock(ox + dx, by, oz + 5);
			check(top.equals(bottom), "gradient column " + dx + " is not uniform: " + top + " / " + bottom);
			int index = java.util.Arrays.asList(order).indexOf(top);
			check(index >= previous, "gradient bands out of order at column " + dx + ": " + top);
			previous = index;
		}
		check(serverBlock(ox, by + 5, oz + 5).equals("white_concrete"), "gradient start");
		check(serverBlock(ox + 39, by + 5, oz + 5).equals("black_concrete"), "gradient end");

		// Linear dithering mixes neighbouring bands in the middle.
		wall(mcp, ox, by, oz, "stone");
		mcp.ok("paint_gradient", "{\"target\":{\"box\":" + box(ox, by, oz + 5, ox + 39, by + 19, oz + 5) + "},\"from\":[" + ox + ","
				+ by + "," + (oz + 5) + "],\"to\":[" + (ox + 39) + "," + by + "," + (oz + 5) + "],\"palette\":[{\"block\":\"white_concrete\"},"
				+ "{\"block\":\"black_concrete\"}],\"dither\":\"linear\",\"update_blocks\":false}");
		int white = countBlock(ox + 18, by, oz + 5, ox + 21, by + 19, oz + 5, "white_concrete");
		int black = countBlock(ox + 18, by, oz + 5, ox + 21, by + 19, oz + 5, "black_concrete");
		check(white > 10 && black > 10, "linear dithering did not mix: white " + white + ", black " + black);
	}

	private void testPaintAndAutoshade(McpTestClient mcp, int ox, int by, int oz) {
		wall(mcp, ox, by, oz, "stone");
		JsonObject painted = mcp.ok("paint", "{\"target\":{\"box\":" + box(ox, by, oz + 4, ox + 9, by + 9, oz + 6) + "},\"palette\":"
				+ "\"stone_bricks\",\"update_blocks\":false}");
		check(painted.get("changed_blocks").getAsInt() == 100, "paint changed " + painted);
		check(countNonAir(ox, by, oz + 4, ox + 9, by + 9, oz + 4) == 0, "paint filled air");
		revertLast(mcp);
		testPaintOptions(mcp, ox, by, oz);

		int cx = ox + 20, cy = by + 8, cz = oz + 5;
		mcp.ok("place_shape", "{\"shape\":\"sphere\",\"center\":[" + cx + "," + cy + "," + cz + "],\"size\":[11,11,11],"
				+ "\"palette\":\"stone\",\"update_blocks\":false}");
		JsonObject shaded = mcp.ok("autoshade", "{\"target\":{\"box\":" + box(cx - 6, cy - 6, cz - 6, cx + 6, cy + 6, cz + 6) + "},"
				+ "\"update_blocks\":false}");
		int changed = shaded.has("changed_blocks") ? shaded.get("changed_blocks").getAsInt() : 0;
		check(changed > 20, "autoshade changed too little: " + shaded);
		int stone = countBlock(cx - 6, cy - 6, cz - 6, cx + 6, cy + 6, cz + 6, "stone");
		int solid = countNonAir(cx - 6, cy - 6, cz - 6, cx + 6, cy + 6, cz + 6);
		check(solid - stone == changed, "autoshade server mismatch: " + (solid - stone) + " vs " + changed);
		check(serverBlock(cx, cy, cz).equals("stone"), "autoshade changed a hidden block");

		JsonObject custom = mcp.ok("autoshade", "{\"target\":{\"box\":" + box(cx - 6, cy - 6, cz - 6, cx + 6, cy + 6, cz + 6) + "},"
				+ "\"palette\":[{\"block\":\"black_concrete\"},{\"block\":\"gray_concrete\"},{\"block\":\"white_concrete\"}],"
				+ "\"update_blocks\":false}");
		check(custom.get("changed_blocks").getAsInt() > 20, "custom autoshade: " + custom);
	}

	private void testPaintOptions(McpTestClient mcp, int ox, int by, int oz) {
		// surface_only: a 3x3x3 cube keeps its hidden centre.
		int cx = ox + 31, cy = by + 1, cz = oz + 9;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(cx - 1, cy - 1, cz - 1, cx + 1, cy + 1, cz + 1) + "},\"palette\":\"stone\","
				+ "\"update_blocks\":false}");
		JsonObject surface = mcp.ok("paint", "{\"target\":{\"box\":" + box(cx - 1, cy - 1, cz - 1, cx + 1, cy + 1, cz + 1) + "},"
				+ "\"palette\":\"stone_bricks\",\"surface_only\":true,\"update_blocks\":false}");
		check(surface.get("changed_blocks").getAsInt() == 26, "surface_only changed " + surface);
		check(serverBlock(cx, cy, cz).equals("stone"), "surface_only painted the hidden centre");
		check(serverBlock(cx - 1, cy + 1, cz - 1).equals("stone_bricks"), "surface_only skipped a corner");

		// copy_properties keeps the stair facing; without it the new stairs get their default facing.
		int sx = ox + 2, sy = by + 2, sz = oz + 9;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(sx, sy, sz, sx + 1, sy, sz) + "},\"palette\":\"oak_stairs[facing=east]\","
				+ "\"update_blocks\":false}");
		mcp.ok("paint", "{\"target\":{\"box\":" + box(sx, sy, sz, sx, sy, sz) + "},\"palette\":\"spruce_stairs\","
				+ "\"copy_properties\":true,\"update_blocks\":false}");
		mcp.ok("paint", "{\"target\":{\"box\":" + box(sx + 1, sy, sz, sx + 1, sy, sz) + "},\"palette\":\"spruce_stairs\","
				+ "\"update_blocks\":false}");
		check(serverBlock(sx, sy, sz).equals("spruce_stairs") && facing(sx, sy, sz).equals("east"),
				"copy_properties: " + serverBlock(sx, sy, sz) + " facing " + facing(sx, sy, sz));
		check(facing(sx + 1, sy, sz).equals("north"), "without copy_properties the default facing is expected: " + facing(sx + 1, sy, sz));

		// type_replace swaps the family: planks stay planks, stairs stay stairs (and keep their facing).
		int tx = ox + 6, ty = by + 2, tz = oz + 9;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(tx, ty, tz, tx, ty, tz) + "},\"palette\":\"oak_planks\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(tx + 1, ty, tz, tx + 1, ty, tz) + "},\"palette\":\"oak_stairs[facing=east]\","
				+ "\"update_blocks\":false}");
		mcp.ok("paint", "{\"target\":{\"box\":" + box(tx, ty, tz, tx + 1, ty, tz) + "},\"palette\":\"spruce_planks\","
				+ "\"type_replace\":true,\"update_blocks\":false}");
		check(serverBlock(tx, ty, tz).equals("spruce_planks"), "type_replace planks: " + serverBlock(tx, ty, tz));
		check(serverBlock(tx + 1, ty, tz).equals("spruce_stairs"), "type_replace stairs: " + serverBlock(tx + 1, ty, tz));
		LOGGER.info("type_replace stairs facing {}", facing(tx + 1, ty, tz));
		McpTestClient.Result notBase = mcp.call("paint", "{\"target\":{\"box\":" + box(tx, ty, tz, tx, ty, tz) + "},"
				+ "\"palette\":\"spruce_stairs\",\"type_replace\":true}");
		check(notBase.error(), "type_replace with a non-base block must fail: " + notBase.text());
	}

	private String facing(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(new BlockPos(x, y, z))
				.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING).getSerializedName());
	}

	private void testSmoothSnow(McpTestClient mcp, int ox, int by, int oz) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 15, by, oz + 10) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox + 5, by + 1, oz + 3, ox + 9, by + 4, oz + 7) + "},\"palette\":\"stone\","
				+ "\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by + 1, oz, ox + 15, by + 1, oz + 10) + "},\"palette\":\"snow\","
				+ "\"keep_existing\":true,\"update_blocks\":false}");
		JsonObject snow = mcp.ok("smooth_snow", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 15, by + 8, oz + 10) + "},"
				+ "\"update_blocks\":false}");
		check(snow.has("changed_blocks"), "smooth_snow: " + snow);
		LOGGER.info("smooth_snow changed {}", snow.get("changed_blocks"));
		check(snow.get("changed_blocks").getAsInt() > 0, "smooth_snow changed nothing next to a step: " + snow);
	}

	private void testBiomes(McpTestClient mcp, int ox, int by, int oz) {
		String before = serverBiome(ox + 2, by + 2, oz + 2);
		String outside = serverBiome(ox + 8, by + 2, oz + 2);
		String aboveStroke = serverBiome(ox + 5, by + 4, oz);
		String target = before.equals("mushroom_fields") ? "cherry_grove" : "mushroom_fields";
		JsonObject set = mcp.ok("set_biome", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 7, by + 7, oz + 7) + "},\"biome\":\""
				+ target + "\",\"description\":\"valley biome\"}");
		check(set.get("changed_biome_positions").getAsInt() == 512, "set_biome count: " + set);
		check(set.get("history_description").getAsString().equals("AI: valley biome"), "set_biome description: " + set);
		check(serverBiome(ox + 2, by + 2, oz + 2).equals(target), "server biome not changed");
		check(serverBiome(ox + 7, by + 7, oz + 7).equals(target), "server biome corner not changed");
		check(serverBiome(ox + 8, by + 2, oz + 2).equals(outside), "set_biome changed outside the box");
		// The client (and so get_biomes) must see the new biome once set_biome has returned.
		JsonObject seen = mcp.ok("get_biomes", "{\"area\":{\"min\":[" + (ox + 2) + "," + (oz + 2) + "],\"max\":[" + (ox + 2) + ","
				+ (oz + 2) + "]},\"y\":" + (by + 2) + ",\"step\":1}");
		check(seen.getAsJsonObject("counts").has(target), "get_biomes right after set_biome: " + seen);
		JsonObject undo = mcp.ok("undo", "{\"steps\":1}");
		check(serverBiome(ox + 2, by + 2, oz + 2).equals(before), "undo did not restore the biome: " + undo);

		String deep = serverBiome(ox, by - 100, oz);
		JsonObject full = mcp.ok("set_biome", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 1, by, oz + 1) + "},\"biome\":\""
				+ target + "\",\"full_height\":true,\"dry_run\":true}");
		check(full.get("would_change_biome_positions").getAsInt() > 4 * 300, "full height dry run: " + full);
		check(serverBiome(ox, by - 100, oz).equals(deep), "dry run changed the biome");

		JsonObject painted = mcp.ok("paint_biome", "{\"points\":[[" + ox + "," + by + "," + oz + "],[" + (ox + 10) + "," + by + ","
				+ oz + "]],\"radius\":2,\"biome\":\"" + target + "\"}");
		check(painted.get("changed_biome_positions").getAsInt() > 50, "paint_biome: " + painted);
		check(serverBiome(ox + 5, by, oz).equals(target), "paint_biome did not change the stroke");
		check(serverBiome(ox + 5, by + 4, oz).equals(aboveStroke), "paint_biome changed outside the radius");

		McpTestClient.Result unknown = mcp.call("set_biome", "{\"target\":{\"box\":" + box(ox, by, oz, ox, by, oz) + "},\"biome\":\"cherry\"}");
		check(unknown.error() && unknown.text().contains("cherry_grove"), "unknown biome should suggest: " + unknown.text());

		testBiomeTiles(mcp, ox, by, oz);
	}

	/** Biome changes larger than one client task (65536 positions): several column tiles merged into one entry. */
	private void testBiomeTiles(McpTestClient mcp, int ox, int by, int oz) {
		int x0 = ox, y0 = by + 10, z0 = oz + 15, x1 = ox + 40, y1 = by + 49, z1 = oz + 55;
		String before = serverBiome(x0, y0, z0);
		String target = before.equals("cherry_grove") ? "snowy_plains" : "cherry_grove";
		int[][] probes = {{x0, y0, z0}, {x1, y1, z1}, {x0 + 39, y0 + 20, z0 + 25}, {x1, y0 + 20, z1 - 1}, {x0, y1, z1}};
		String[] old = new String[probes.length];
		for (int i = 0; i < probes.length; i++) {
			old[i] = serverBiome(probes[i][0], probes[i][1], probes[i][2]);
			check(!old[i].equals(target), "probe already has " + target);
		}
		String outside = serverBiome(x1 + 1, y0 + 20, z0 + 20);
		JsonObject set = mcp.ok("set_biome", "{\"target\":{\"box\":" + box(x0, y0, z0, x1, y1, z1) + "},\"biome\":\"" + target + "\"}");
		check(set.get("changed_biome_positions").getAsInt() == 41 * 40 * 41, "multi-tile set_biome count: " + set);
		for (int[] probe : probes) {
			check(serverBiome(probe[0], probe[1], probe[2]).equals(target), "multi-tile set_biome missed " + probe[0] + "," + probe[1]
					+ "," + probe[2]);
		}
		check(serverBiome(x1 + 1, y0 + 20, z0 + 20).equals(outside), "multi-tile set_biome changed outside the box");
		JsonObject seen = mcp.ok("get_biomes", "{\"area\":{\"min\":[" + x1 + "," + z1 + "],\"max\":[" + x1 + "," + z1 + "]},\"y\":" + y1
				+ ",\"step\":1}");
		check(seen.getAsJsonObject("counts").has(target), "get_biomes at the far corner: " + seen);
		mcp.ok("undo", "{\"steps\":1}");
		for (int i = 0; i < probes.length; i++) {
			check(serverBiome(probes[i][0], probes[i][1], probes[i][2]).equals(old[i]), "undo of the multi-tile change at probe " + i);
		}

		// Full height over a 14 x 14 footprint: whole columns, several tiles.
		int fx0 = ox + 45, fz0 = oz + 15, fx1 = ox + 58, fz1 = oz + 28;
		String deep = serverBiome(fx0, by - 100, fz0);
		String high = serverBiome(fx1, by + 100, fz1);
		JsonObject full = mcp.ok("set_biome", "{\"target\":{\"box\":" + box(fx0, by, fz0, fx1, by, fz1) + "},\"biome\":\"" + target
				+ "\",\"full_height\":true}");
		check(full.get("changed_biome_positions").getAsInt() >= 14 * 14 * 300, "full height multi-tile count: " + full);
		check(serverBiome(fx0, by - 100, fz0).equals(target) && serverBiome(fx1, by + 100, fz1).equals(target)
				&& serverBiome(fx0 + 7, by, fz1).equals(target), "full height multi-tile change incomplete");
		mcp.ok("undo", "{\"steps\":1}");
		check(serverBiome(fx0, by - 100, fz0).equals(deep) && serverBiome(fx1, by + 100, fz1).equals(high),
				"undo of the full height multi-tile change");
	}

	private void testLuaPerBlock(McpTestClient mcp, int ox, int by, int oz) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 4, by + 5, oz + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		String script = "local depth = getHighestBlockYAt(x, z) - y\\n"
				+ "if getBlock(x, y, z) ~= blocks.stone then return nil end\\n"
				+ "if depth == 0 then return blocks.grass_block end\\n"
				+ "if depth <= 2 then return blocks.dirt end\\n"
				+ "return nil";
		JsonObject result = mcp.ok("run_lua", "{\"target\":{\"box\":" + box(ox - 1, by - 1, oz - 1, ox + 5, by + 6, oz + 5) + "},"
				+ "\"script\":\"" + script + "\",\"description\":\"layer test\",\"update_blocks\":false}");
		check(result.get("changed_blocks").getAsInt() == 75, "layering changed " + result);
		check(result.get("history_description").getAsString().contains("layer test"), "lua description: " + result);
		check(serverBlock(ox + 2, by + 5, oz + 2).equals("grass_block"), "top must be grass");
		check(serverBlock(ox + 2, by + 4, oz + 2).equals("dirt") && serverBlock(ox + 2, by + 3, oz + 2).equals("dirt"), "dirt layer");
		check(serverBlock(ox + 2, by + 2, oz + 2).equals("stone"), "stone below");

		// Mask + macros: only the top layer, height from a macro override.
		JsonObject macro = mcp.ok("run_lua", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 4, by + 5, oz + 4) + "},"
				+ "\"script\":\"local h = $int(Height, 1, 1, 9)$\\nif h == 3 then return blocks.moss_block end\","
				+ "\"macros\":{\"Height\":3},\"mask\":\"above=air\",\"update_blocks\":false}");
		check(macro.get("changed_blocks").getAsInt() == 25, "macro + mask changed " + macro);
		check(serverBlock(ox + 1, by + 5, oz + 1).equals("moss_block"), "macro run");
	}

	private void testLuaOnce(McpTestClient mcp, int ox, int by, int oz) {
		String script = "$once$\\nfor i = 0, args.height - 1 do setBlock(x, y + i, z, blocks.gold_block) end\\n"
				+ "print('placed', args.height)\\nreturn withBlockProperty(blocks.oak_log, 'axis=x')";
		JsonObject result = mcp.ok("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"script\":\"" + script + "\","
				+ "\"args\":{\"height\":5},\"update_blocks\":false}");
		check(result.getAsJsonObject("lua").get("mode").getAsString().equals("once"), "$once$ selects once mode: " + result);
		check(result.getAsJsonObject("lua").get("output").getAsString().contains("placed\t5"), "print output: " + result);
		check(countBlock(ox, by + 1, oz, ox, by + 4, oz, "gold_block") == 4, "once mode column");
		check(serverBlock(ox, by, oz).equals("oak_log"), "the return value replaces the anchor");
		String axis = singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(new BlockPos(ox, by, oz))
				.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS).toString());
		check(axis.equals("x"), "withBlockProperty axis: " + axis);
	}

	/** isSelected copies the user's selection on its first call; without a selection every position counts. */
	private void testLuaIsSelected(McpTestClient mcp, int ox, int by, int oz) {
		mcp.ok("select", "{\"clear\":true}");
		JsonObject none = mcp.ok("run_lua", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 2, by, oz) + "},"
				+ "\"script\":\"if isSelected(x, y, z) then return blocks.gold_block end\",\"update_blocks\":false}");
		check(none.get("changed_blocks").getAsInt() == 3, "isSelected without a selection must be true everywhere: " + none);
		revertLast(mcp);
		mcp.ok("select", "{\"boxes\":[" + box(ox + 1, by, oz, ox + 1, by, oz) + "]}");
		try {
			JsonObject some = mcp.ok("run_lua", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 2, by, oz) + "},"
					+ "\"script\":\"local name = 'isSel' .. 'ected'\\nif _G[name](x, y, z) then return blocks.gold_block end\","
					+ "\"update_blocks\":false}");
			check(some.get("changed_blocks").getAsInt() == 1, "isSelected with a one-block selection: " + some);
			check(serverBlock(ox + 1, by, oz).equals("gold_block") && serverBlock(ox, by, oz).equals("air"), "isSelected position");
		} finally {
			mcp.ok("select", "{\"clear\":true}");
		}
	}

	private void testLuaPresets(McpTestClient mcp, int ox, int by, int oz) {
		// Per-block preset with a blockState macro override: the top layer becomes the override block.
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 4, by + 7, oz + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		JsonObject terrain = mcp.ok("run_lua", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 4, by + 7, oz + 4) + "},"
				+ "\"preset\":\"Terrain: Plains\",\"macros\":{\"Top\":\"moss_block\"},\"update_blocks\":false}");
		check(terrain.getAsJsonObject("lua").get("mode").getAsString().equals("per_block"), "terrain preset mode: " + terrain);
		check(countBlock(ox, by + 7, oz, ox + 4, by + 7, oz + 4, "moss_block") == 25, "terrain preset top layer: " + terrain);
		check(countBlock(ox, by + 6, oz, ox + 4, by + 6, oz + 4, "dirt") == 25, "terrain preset dirt layer: " + terrain);
		check(serverBlock(ox + 2, by, oz + 2).equals("stone"), "terrain preset bottom");
		revertLast(mcp);
		revertLast(mcp);

		// $once$ preset with a blockState and an int override: a bush grows from the anchor.
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 10, by, oz + 10) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		JsonObject bush = mcp.ok("run_lua", "{\"anchor\":[" + (ox + 5) + "," + by + "," + (oz + 5) + "],\"preset\":\"leafy_bushes\","
				+ "\"macros\":{\"Block\":\"birch_leaves\",\"Scale\":3},\"update_blocks\":false}");
		check(bush.getAsJsonObject("lua").get("mode").getAsString().equals("once"), "bush preset mode: " + bush);
		check(serverBlock(ox + 5, by + 1, oz + 5).startsWith("birch_leaves"), "bush preset at the anchor: " + bush);
		check(countBlock(ox - 3, by + 1, oz - 3, ox + 13, by + 5, oz + 13, "oak_leaves") == 0, "the default block was used: " + bush);
		McpTestClient.Result range = mcp.call("run_lua", "{\"anchor\":[" + (ox + 5) + "," + by + "," + (oz + 5) + "],"
				+ "\"preset\":\"leafy_bushes\",\"macros\":{\"Scale\":99}}");
		check(range.error(), "a macro override out of range must fail: " + range.text());
	}

	private void testLuaLimitsAndSandbox(McpTestClient mcp, int ox, int by, int oz) {
		long start = System.nanoTime();
		McpTestClient.Result loop = mcp.call("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"mode\":\"once\","
				+ "\"script\":\"setBlock(x, y, z, blocks.stone) while true do end\",\"max_seconds\":2}");
		long millis = (System.nanoTime() - start) / 1_000_000;
		check(loop.error(), "endless loop must fail: " + loop.text());
		check(loop.text().contains("timeout") || loop.text().contains("deadline") || loop.text().contains("timed out"),
				"endless loop error: " + loop.text());
		check(millis < 15_000, "endless loop took " + millis + " ms");
		check(serverBlock(ox, by, oz).equals("air"), "a failed script must not change the world");
		check(mcp.ok("server_info", "{}").getAsJsonObject("readiness").get("ready").getAsBoolean(), "game still running");

		JsonObject forbidden = mcp.ok("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"mode\":\"once\",\"script\":"
				+ "\"print(os, io, require, luajava, debug, load, loadstring, dofile, string.dump)\"}");
		String output = forbidden.getAsJsonObject("lua").get("output").getAsString().trim();
		check(output.equals("nil\tnil\tnil\tnil\tnil\tnil\tnil\tnil\tnil"), "forbidden globals: " + output);

		McpTestClient.Result bad = mcp.call("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"mode\":\"once\","
				+ "\"script\":\"setBlock(x, y, z, blocks.not_a_block)\"}");
		check(bad.error() && bad.text().contains("misspelled"), "nil block id: " + bad.text());
		// A huge error message is capped
		McpTestClient.Result huge = mcp.call("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"mode\":\"once\","
				+ "\"script\":\"error(('x'):rep(200000))\"}");
		check(huge.error() && huge.text().length() < 3_000 && huge.text().contains("truncated"), "error text capped: " + huge.text().length());

		testAxiomScriptBrushInParallel(mcp, ox, by, oz);

		JsonObject presets = mcp.ok("list_lua_presets", "{}");
		check(presets.getAsJsonArray("presets").size() == 9, "presets: " + presets.getAsJsonArray("presets").size());
	}

	/**
	 * Axiom's own script-brush setup (LuaHelper.createSandboxed wraps the JVM-wide LuaJ metatables, compile makes Java
	 * bytecode) runs over and over on another thread while run_lua calls happen: neither may see the other's string
	 * library.
	 */
	private void testAxiomScriptBrushInParallel(McpTestClient mcp, int ox, int by, int oz) {
		java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
		java.util.List<String> results = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		java.util.concurrent.CompletableFuture<Void> axiom = java.util.concurrent.CompletableFuture.runAsync(() -> {
			while (!stop.get()) {
				org.luaj.vm2.Globals globals = com.moulberry.axiom.mask.LuaHelper.createSandboxed();
				org.luaj.vm2.LuaFunction script = com.moulberry.axiom.mask.LuaHelper.compile(
						"return ('ab'):upper() .. ('x'):rep(3) .. tostring(('a'):rep(60):find('a-a-a-b')) .. type(string.dump)", globals);
				results.add(script.call().tojstring());
			}
		});
		try {
			for (int i = 0; i < 10; i++) {
				JsonObject run = mcp.ok("run_lua", "{\"anchor\":[" + ox + "," + by + "," + oz + "],\"mode\":\"once\",\"script\":"
						+ "\"assert(string.dump == nil) assert(not pcall(string.rep, 'x', 100000000)) "
						+ "assert(not pcall(function() return ('a'):rep(2000):find('a-a-a-a-a-b') end)) print(('ab'):upper())\"}");
				check(run.getAsJsonObject("lua").get("output").getAsString().trim().equals("AB"), "sandbox run next to Axiom: " + run);
			}
		} finally {
			stop.set(true);
			try {
				axiom.get(30, java.util.concurrent.TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new AssertionError("Axiom script thread failed", e);
			}
		}
		check(!results.isEmpty(), "the Axiom script thread never ran");
		for (String value : results) {
			check(value.equals("ABxxxnilfunction"), "Axiom's script brush saw a changed string library: " + value);
		}
		LOGGER.info("Axiom script brush ran {} times next to run_lua", results.size());
	}

	// -----------------------------------------------------------------------------------------------------------------

	private static void revert(McpTestClient mcp, int base) {
		JsonObject result = mcp.ok("revert_to", "{\"history_index\":" + base + "}");
		check(result.get("history_index").getAsInt() == base, "revert_to failed: " + result);
	}

	private static void revertLast(McpTestClient mcp) {
		mcp.ok("undo", "{\"steps\":1}");
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":[" + x0 + "," + y0 + "," + z0 + "],\"max\":[" + x1 + "," + y1 + "," + z1 + "]}";
	}

	private String serverBiome(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> {
			ServerLevel level = server.overworld();
			var section = level.getChunk(x >> 4, z >> 4).getSection(level.getSectionIndex(y));
			return section.getBiome(x & 15, y & 15, z & 15).unwrapKey().orElseThrow().identifier().getPath();
		});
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

	private int countNonAir(int x0, int y0, int z0, int x1, int y1, int z1) {
		return singleplayer.getServer().computeOnServer(server -> {
			int count = 0;
			BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) {
						if (!server.overworld().getBlockState(mp.set(x, y, z)).isAir()) {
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
