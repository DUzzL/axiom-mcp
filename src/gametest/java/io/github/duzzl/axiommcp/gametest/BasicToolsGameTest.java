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
 * End-to-end test: the basic world, block, edit and history tools over real HTTP JSON-RPC, with every world change
 * checked on the integrated server and undone again.
 */
public class BasicToolsGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP basic tools test");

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
			LOGGER.info("BASIC TOOLS OK");
		}
	}

	private static void awaitReady(ClientGameTestContext context, McpTestClient mcp) {
		// Axiom greets a fresh world with its introduction screen, which pauses singleplayer.
		context.runOnClient(mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.gui.setScreen(null);
		});
		context.waitTicks(5);
		// Paused: world-changing tools refuse instead of half-applying.
		context.runOnClient(mc -> mc.pauseGame(false));
		context.waitTicks(2);
		JsonObject paused = mcp.ok("server_info", "{}").getAsJsonObject("readiness");
		check(!paused.get("ready").getAsBoolean() && paused.get("game_paused").getAsBoolean(), "pause not reported: " + paused);
		McpTestClient.Result refused = mcp.call("fill", "{\"target\":{\"box\":{\"min\":[0,0,0],\"max\":[0,0,0]}},\"palette\":\"stone\"}");
		check(refused.error() && refused.text().contains("paused"), "fill while paused: " + refused.text());
		check(mcp.ok("get_context", "{}").has("block_position"), "read-only tools must work while paused");
		context.runOnClient(mc -> mc.gui.setScreen(null));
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
		check(readiness.get("singleplayer").getAsBoolean() && readiness.get("world_loaded").getAsBoolean()
				&& readiness.get("axiom_enabled").getAsBoolean() && readiness.get("build_permission").getAsBoolean(), "readiness not sane: " + readiness);
		check(info.has("history_index") && info.has("limits"), "server_info lacks history_index/limits: " + info);
	}

	private void run(ClientGameTestContext context, McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		check(ctx.has("dimension") && ctx.has("min_y") && ctx.has("history_index"), "get_context incomplete: " + ctx);
		int bx = feet.get(0).getAsInt() + 4;
		int by = feet.get(1).getAsInt() + 1;
		int bz = feet.get(2).getAsInt() + 4;
		String box = box(bx, by, bz, bx + 4, by + 3, bz + 4); // 5 x 4 x 5 = 100 blocks
		Map<BlockPos, BlockState> original = serverStates(bx - 1, by - 1, bz - 1, bx + 5, by + 6, bz + 5);

		// fill
		JsonObject fill = mcp.ok("fill", "{\"target\":{\"box\":" + box + "},\"palette\":\"stone_bricks\",\"update_blocks\":false,"
				+ "\"description\":\"plinth\"}");
		int fillIndex = fill.get("history_index").getAsInt();
		check(fill.get("history_description").getAsString().equals("AI: plinth"), "the model's description: " + fill);
		// A finished call is final: state succeeded, job_id only for reference.
		check(fill.get("state").getAsString().equals("succeeded") && fill.has("job_id"), "finished result state: " + fill);
		check(fill.get("changed_blocks").getAsInt() > 0, "fill changed nothing: " + fill);
		checkServerBox(bx, by, bz, bx + 4, by + 3, bz + 4, "stone_bricks");
		// read back
		JsonObject read = mcp.ok("read_blocks", "{\"box\":" + box + "}");
		check(read.getAsJsonArray("palette").size() == 1 && read.getAsJsonArray("palette").get(0).getAsString().equals("stone_bricks"),
				"read_blocks palette: " + read.getAsJsonArray("palette"));
		check(read.getAsJsonArray("layers").size() == 4, "read_blocks layers: " + read);
		JsonObject analysis = mcp.ok("analyze_blocks", "{\"target\":{\"box\":" + box + "}}");
		check(analysis.get("non_air").getAsInt() == 100, "analyze non_air: " + analysis);
		check(analysis.getAsJsonArray("blocks").get(0).getAsJsonObject().get("block").getAsString().equals("stone_bricks"), "analyze top: " + analysis);

		// replace with a mask: only the top layer has air above
		JsonObject replace = mcp.ok("replace", "{\"target\":{\"box\":" + box + "},\"from\":[\"stone_bricks\"],\"mask\":\"above=air\","
				+ "\"palette\":\"mossy_stone_bricks\",\"update_blocks\":false}");
		check(replace.get("changed_blocks").getAsInt() == 25, "masked replace should change the 25 top blocks: " + replace);
		checkServerBox(bx, by + 3, bz, bx + 4, by + 3, bz + 4, "mossy_stone_bricks");
		checkServerBox(bx, by, bz, bx + 4, by + 2, bz + 4, "stone_bricks");

		// every mask example from the tool descriptions parses (dry run, nothing changes)
		for (String mask : new String[]{"above=air & angle>=60", "block=#minecraft:leaves | block=[grass_block,dirt]", "!sky & y<60",
				"near(2)=stone_bricks", "offset(0,1,0){ block=air }", "biome=plains | biome!=plains", "x>=0 | x<0", "surface", "selected"}) {
			JsonObject dry = mcp.ok("fill", "{\"target\":{\"box\":" + box + "},\"palette\":\"gold_block\",\"dry_run\":true,\"mask\":\""
					+ mask.replace("\"", "\\\"") + "\"}");
			check(!dry.has("history_index"), "dry run must not commit: " + dry);
			if (mask.contains("angle")) {
				// the flat top of the box is gentle ground
				check(dry.has("would_change_blocks") && dry.get("would_change_blocks").getAsInt() > 0, "angle mask matched nothing: " + dry);
			}
		}
		McpTestClient.Result badMask = mcp.call("fill", "{\"target\":{\"box\":" + box + "},\"palette\":\"stone\",\"mask\":\"blok=stone\"}");
		check(badMask.error() && badMask.text().contains("mask"), "invalid mask should be a tool error: " + badMask.text());
		McpTestClient.Result badBlock = mcp.call("fill", "{\"target\":{\"box\":" + box + "},\"palette\":\"stone_brick\"}");
		check(badBlock.error() && badBlock.text().contains("stone_bricks"), "unknown block should suggest: " + badBlock.text());

		// set_blocks: details above the box, fences to check block updates
		int ty = by + 4;
		JsonObject set = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + bx + "," + ty + "," + bz + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + (bx + 1) + "," + ty + "," + bz + "],\"block\":\"oak_stairs[facing=east]\"},"
				+ "{\"pos\":[" + bx + "," + ty + "," + (bz + 2) + "],\"block\":\"oak_fence\"},"
				+ "{\"pos\":[" + (bx + 1) + "," + ty + "," + (bz + 2) + "],\"block\":\"oak_fence\"},"
				+ "{\"pos\":[" + (bx + 2) + "," + ty + "," + (bz + 2) + "],\"block\":\"oak_fence\"}],\"description\":\"test details\"}");
		int setIndex = set.get("history_index").getAsInt();
		check(set.get("changed_blocks").getAsInt() == 5, "set_blocks count: " + set);
		check(serverBlock(bx, ty, bz).equals("gold_block"), "gold block missing");
		String stairs = serverState(bx + 1, ty, bz);
		check(stairs.contains("oak_stairs") && stairs.contains("facing=east"), "stairs: " + stairs);
		context.waitTicks(5);
		String fence = serverState(bx + 1, ty, bz + 2);
		check(fence.contains("east=true") && fence.contains("west=true"), "update_blocks should connect the fences: " + fence);

		// type replace: oak stairs -> spruce stairs keeping facing; blocks outside a family (gold block, air) stay
		String besideBefore = serverState(bx + 2, ty, bz);
		JsonObject typeReplace = mcp.ok("replace", "{\"target\":{\"box\":{\"min\":[" + bx + "," + ty + "," + bz + "],\"max\":["
				+ (bx + 2) + "," + ty + "," + bz + "]}},\"palette\":\"spruce_planks\",\"type_replace\":true}");
		check(typeReplace.get("changed_blocks").getAsInt() == 1, "type replace count: " + typeReplace);
		String spruce = serverState(bx + 1, ty, bz);
		check(spruce.contains("spruce_stairs") && spruce.contains("facing=east"), "type replace result: " + spruce);
		check(serverBlock(bx, ty, bz).equals("gold_block"), "type replace must leave the gold block alone: " + serverState(bx, ty, bz));
		check(serverState(bx + 2, ty, bz).equals(besideBefore), "type replace must leave non-family blocks alone: " + serverState(bx + 2, ty, bz));

		// y inside the coordinate range but above this world's build height is refused, nothing changes
		McpTestClient.Result high = mcp.call("set_blocks", "{\"blocks\":[{\"pos\":[" + bx + ",1000," + bz + "],\"block\":\"stone\"}]}");
		check(high.error() && high.text().contains("build height"), "set_blocks above the build height: " + high.text());
		// more changed blocks than limits.maxBlocksPerEdit (2,000,000): 130^3 positions of air turned to stone
		int lx = bx - 60;
		int lz = bz - 60;
		McpTestClient.Result tooMany = mcp.call("fill", "{\"target\":{\"box\":{\"min\":[" + lx + "," + (by + 20) + "," + lz + "],\"max\":["
				+ (lx + 129) + "," + (by + 149) + "," + (lz + 129) + "]}},\"palette\":\"stone\",\"update_blocks\":false}");
		check(tooMany.error() && tooMany.text().contains("maxBlocksPerEdit"), "fill above maxBlocksPerEdit: " + tooMany.text());
		check(serverBlock(lx, by + 20, lz).equals("air"), "a refused fill must change nothing");

		// knowledge and reading tools answer
		JsonObject info = mcp.ok("block_info", "{\"blocks\":[\"oak_stairs\",\"stone_bricks\"]}");
		JsonObject oak = info.getAsJsonArray("blocks").get(0).getAsJsonObject();
		check(oak.has("colour") && oak.getAsJsonObject("properties").has("facing") && oak.has("family"), "block_info: " + oak);
		JsonObject colour = mcp.ok("find_blocks_by_color", "{\"color\":\"#7a7a7a\",\"count\":5}");
		check(colour.getAsJsonArray("blocks").size() == 5, "find_blocks_by_color: " + colour);
		JsonObject gradient = mcp.ok("make_gradient", "{\"stops\":[\"white_concrete\",\"#202020\"],\"steps\":6}");
		check(gradient.getAsJsonArray("steps").size() == 6 && gradient.getAsJsonArray("palette").get(0).getAsString().equals("white_concrete"),
				"make_gradient: " + gradient);
		JsonObject heights = mcp.ok("get_heightmap", "{\"area\":{\"min\":[" + bx + "," + bz + "],\"max\":[" + (bx + 4) + "," + (bz + 4) + "]}}");
		check(heights.getAsJsonArray("heights").get(0).getAsJsonArray().get(0).getAsInt() >= by + 3, "heightmap: " + heights);
		mcp.ok("get_biomes", "{\"area\":{\"min\":[" + (bx - 16) + "," + (bz - 16) + "],\"max\":[" + (bx + 16) + "," + (bz + 16) + "]}}");
		JsonObject found = mcp.ok("find_blocks", "{\"blocks\":[\"mossy_stone_bricks\"],\"center\":[" + bx + "," + by + "," + bz + "],\"radius\":12}");
		check(found.get("total").getAsInt() == 25, "find_blocks total: " + found);

		// history
		JsonObject history = mcp.ok("list_history", "{\"limit\":10}");
		JsonArray rows = history.getAsJsonArray("history");
		check(rows.size() >= 4, "history rows: " + history);
		JsonObject newest = rows.get(0).getAsJsonObject();
		check(newest.get("by").getAsString().equals("ai") && newest.get("description").getAsString().startsWith("AI: "), "newest: " + newest);

		JsonObject undo = mcp.ok("undo", "{\"steps\":2}"); // type replace, then set_blocks
		check(undo.get("history_index").getAsInt() == setIndex - 1, "undo index: " + undo);
		check(serverBlock(bx, ty, bz).equals(name(original.get(new BlockPos(bx, ty, bz)))), "undo did not remove the gold block");
		JsonObject redo = mcp.ok("redo", "{}");
		check(redo.get("history_index").getAsInt() == setIndex, "redo index: " + redo);
		check(serverBlock(bx, ty, bz).equals("gold_block"), "redo did not restore the gold block");
		check(serverState(bx + 1, ty, bz).contains("oak_stairs"), "redo should restore the oak stairs (not the later type replace)");

		JsonObject revert = mcp.ok("revert_to", "{\"history_index\":" + (fillIndex - 1) + "}");
		check(revert.get("history_index").getAsInt() == fillIndex - 1, "revert index: " + revert);
		for (Map.Entry<BlockPos, BlockState> entry : original.entrySet()) {
			BlockPos pos = entry.getKey();
			String now = serverState(pos.getX(), pos.getY(), pos.getZ());
			check(now.equals(entry.getValue().toString()), "revert_to did not restore " + pos + ": " + now + " vs " + entry.getValue());
		}
		McpTestClient.Result invalid = mcp.call("revert_to", "{\"history_index\":100000}");
		check(invalid.error(), "revert_to beyond the history must fail");
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":[" + x0 + "," + y0 + "," + z0 + "],\"max\":[" + x1 + "," + y1 + "," + z1 + "]}";
	}

	private Map<BlockPos, BlockState> serverStates(int x0, int y0, int z0, int x1, int y1, int z1) {
		return singleplayer.getServer().computeOnServer(server -> {
			Map<BlockPos, BlockState> states = new HashMap<>();
			for (int x = x0; x <= x1; x++) {
				for (int y = y0; y <= y1; y++) {
					for (int z = z0; z <= z1; z++) {
						BlockPos pos = new BlockPos(x, y, z);
						states.put(pos, server.overworld().getBlockState(pos));
					}
				}
			}
			return states;
		});
	}

	private String serverState(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(new BlockPos(x, y, z)).toString());
	}

	private String serverBlock(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> name(server.overworld().getBlockState(new BlockPos(x, y, z))));
	}

	private static String name(BlockState state) {
		return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
	}

	private void checkServerBox(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
		Map<BlockPos, BlockState> states = serverStates(x0, y0, z0, x1, y1, z1);
		for (Map.Entry<BlockPos, BlockState> entry : states.entrySet()) {
			check(name(entry.getValue()).equals(block), "server has " + entry.getValue() + " at " + entry.getKey() + ", expected " + block);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
