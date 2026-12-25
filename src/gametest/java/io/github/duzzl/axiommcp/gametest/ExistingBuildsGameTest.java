package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Working with what already exists: block entity data written and changed in place with set_blocks (and undone),
 * block entity data surviving cut and a rotated paste, active content neutralised, the follow-up changes of block
 * updates reported (and repeated on redo), fill_palette for terrain tools next to builds, and teleport.
 */
public class ExistingBuildsGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP existing builds test");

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
			JsonObject ctx = mcp.ok("get_context", "{}");
			int start = ctx.get("history_index").getAsInt();
			JsonArray feet = ctx.getAsJsonArray("block_position");
			int fx = feet.get(0).getAsInt();
			int fy = feet.get(1).getAsInt();
			int fz = feet.get(2).getAsInt();
			blockEntities(context, mcp, fx + 6, fy, fz + 6);
			followUps(context, mcp, fx - 8, fy, fz + 6);
			fillPalette(context, mcp, fx + 6, fy, fz - 14);
			unknownBlocks(context, mcp, fx - 8, fy, fz - 10);
			leafDistance(context, mcp, fx - 16, fy, fz - 16);
			buriedPlayer(context, mcp, fx, fy, fz);
			largeRequest(context, mcp, fx + 30, fy + 10, fz - 25);
			worldConditions(context, mcp);
			teleport(context, mcp, fx, fy, fz);
			mcp.ok("revert_to", "{\"history_index\":" + start + "}");
			LOGGER.info("EXISTING BUILDS OK");
		}
	}

	private static void awaitReady(ClientGameTestContext context, McpTestClient mcp) {
		context.runOnClient(mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.gui.setScreen(null);
		});
		context.waitTicks(5);
		for (int attempt = 0; attempt < 60; attempt++) {
			if (mcp.ok("server_info", "{}").getAsJsonObject("readiness").get("ready").getAsBoolean()) {
				return;
			}
			context.runOnClient(mc -> mc.gui.setScreen(null));
			context.waitTicks(10);
		}
		throw new AssertionError("never ready");
	}

	private void blockEntities(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		String sign = "oak_sign[rotation=8]";
		JsonObject written = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],\"block\":\"" + sign + "\","
				+ "\"nbt\":\"{front_text:{messages:['Mill','','','']}}\"},"
				+ "{\"pos\":[" + (x + 1) + "," + y + "," + z + "],\"block\":\"barrel[facing=up]\","
				+ "\"nbt\":\"{Items:[{Slot:0b,id:\\\"minecraft:bread\\\",count:3}]}\"}],\"description\":\"sign and barrel\"}");
		check(written.get("block_entities_written").getAsInt() == 2, "block entities written: " + written);
		context.waitTicks(2);
		check(signLine(x, y, z).equals("Mill"), "sign text: " + signLine(x, y, z));
		check(firstItem(x + 1, y, z).equals("3 bread"), "barrel contents: " + firstItem(x + 1, y, z));
		JsonObject read = mcp.ok("read_blocks", "{\"box\":" + box(x, y, z, x + 1, y, z) + ",\"include_block_entities\":true}");
		check(read.toString().contains("Mill") && read.toString().contains("bread"), "read_blocks block entities: " + read);

		// Same block state, new data: written in place, and undo brings the old text back.
		JsonObject inPlace = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],\"block\":\"" + sign + "\","
				+ "\"nbt\":\"{front_text:{messages:['Workshop','','','']}}\"}]}");
		check(inPlace.get("changed_blocks").getAsInt() == 1 && inPlace.get("block_entities_written").getAsInt() == 1,
				"in-place data change: " + inPlace);
		context.waitTicks(2);
		check(signLine(x, y, z).equals("Workshop"), "sign text after in-place change: " + signLine(x, y, z));
		mcp.ok("undo", "{}");
		context.waitTicks(2);
		check(signLine(x, y, z).equals("Mill"), "undo should restore the old sign text: " + signLine(x, y, z));

		// Errors and active content.
		McpTestClient.Result noEntity = mcp.call("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + (y + 3) + "," + z + "],"
				+ "\"block\":\"stone\",\"nbt\":\"{Items:[]}\"}]}");
		check(noEntity.error() && noEntity.text().contains("no block entity"), "nbt on stone: " + noEntity.text());
		McpTestClient.Result badSnbt = mcp.call("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],"
				+ "\"block\":\"" + sign + "\",\"nbt\":\"{front_text:\"}]}");
		check(badSnbt.error() && badSnbt.text().contains("SNBT"), "broken SNBT: " + badSnbt.text());
		JsonObject command = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + (x + 3) + "," + y + "," + z + "],\"block\":\"command_block\","
				+ "\"nbt\":\"{Command:\\\"say hi\\\"}\"}]}");
		check(command.has("active_content"), "command block data must be neutralised: " + command);
		String commandText = singleplayer.getServer().computeOnServer(server -> {
			BlockEntity entity = server.overworld().getBlockEntity(new BlockPos(x + 3, y, z));
			return entity instanceof CommandBlockEntity block ? block.getCommandBlock().getCommand() : "<none>";
		});
		check(commandText.isEmpty(), "command block kept its command: " + commandText);
		mcp.ok("undo", "{}");

		// Cut and a rotated paste keep the data.
		JsonObject cut = mcp.ok("copy", "{\"target\":{\"box\":" + box(x, y, z, x + 1, y, z) + "},\"cut\":true,\"description\":\"lift sign\"}");
		check(cut.getAsJsonObject("cut").get("history_description").getAsString().equals("AI: lift sign"), "cut description: " + cut);
		check(serverBlock(x, y, z).equals("air") && serverBlock(x + 1, y, z).equals("air"), "cut left blocks behind");
		JsonObject paste = mcp.ok("paste", "{\"position\":[" + x + "," + y + "," + (z + 3) + "],\"rotate\":90,\"description\":\"sign moved\"}");
		check(paste.get("history_description").getAsString().equals("AI: sign moved"), "paste description: " + paste);
		context.waitTicks(4);
		Map<String, BlockPos> found = singleplayer.getServer().computeOnServer(server -> {
			Map<String, BlockPos> at = new HashMap<>();
			for (int dx = -1; dx <= 2; dx++) {
				for (int dz = 2; dz <= 5; dz++) {
					BlockPos pos = new BlockPos(x + dx, y, z + dz);
					at.putIfAbsent(name(server.overworld().getBlockState(pos)), pos);
				}
			}
			return at;
		});
		check(found.containsKey("oak_sign") && found.containsKey("barrel"), "pasted blocks not found: " + found);
		BlockPos signPos = found.get("oak_sign");
		BlockPos barrelPos = found.get("barrel");
		check(signLine(signPos.getX(), signPos.getY(), signPos.getZ()).equals("Mill"), "pasted sign lost its text");
		check(firstItem(barrelPos.getX(), barrelPos.getY(), barrelPos.getZ()).equals("3 bread"), "pasted barrel lost its contents");
		LOGGER.info("block entity data: in place, undo, cut and rotated paste OK");
	}

	private void followUps(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// A standing lantern in the air cannot survive: the block updates remove it, and the result says so.
		JsonObject lantern = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + (y + 3) + "," + z + "],"
				+ "\"block\":\"lantern[hanging=false]\"}]}");
		context.waitTicks(2);
		check(serverBlock(x, y + 3, z).equals("air"), "the unsupported lantern should drop");
		JsonObject changes = lantern.getAsJsonObject("block_update_changes");
		check(changes != null && changes.get("replaced_written").getAsInt() == 1, "follow-up report: " + lantern);
		check(lantern.getAsJsonArray("warnings").toString().contains("lantern"), "warning names the lantern: " + lantern);
		check(changes.getAsJsonArray("replaced_blocks").get(0).getAsJsonObject().get("before").getAsString().startsWith("lantern"),
				"replaced_blocks gives the old state: " + lantern);

		// Redo repeats the block updates: the lantern drops again instead of floating.
		mcp.ok("undo", "{}");
		JsonObject redo = mcp.ok("redo", "{}");
		context.waitTicks(2);
		check(serverBlock(x, y + 3, z).equals("air"), "after redo the lantern should drop again: " + redo);
		check(redo.has("block_update_changes"), "redo reports the repeated updates: " + redo);

		// A supported detail causes no warning; a pane next to it connects (shape change only).
		JsonObject pane = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],\"block\":\"stone\"},"
				+ "{\"pos\":[" + x + "," + (y + 1) + "," + z + "],\"block\":\"lantern[hanging=false]\"},"
				+ "{\"pos\":[" + (x + 2) + "," + y + "," + z + "],\"block\":\"glass_pane\"},"
				+ "{\"pos\":[" + (x + 3) + "," + y + "," + z + "],\"block\":\"glass_pane\"}]}");
		check(!pane.has("warnings") || !pane.getAsJsonArray("warnings").toString().contains("replaced"), "no replacement warning: " + pane);
		check(serverBlock(x, y + 1, z).equals("lantern"), "supported lantern must stay");
		JsonObject shapes = pane.getAsJsonObject("block_update_changes");
		check(shapes != null && shapes.get("reshaped").getAsInt() >= 2 && shapes.get("replaced").getAsInt() == 0, "pane reshape report: " + pane);
		LOGGER.info("follow-up changes: report, warning and redo OK");
	}

	private void fillPalette(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// A stepped stone mound with an oak log pile beside it, smoothed with grow: new blocks must all be the fill block (one that no random tick changes).
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x, y, z, x + 8, y + 1, z + 8) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x + 2, y + 2, z + 2, x + 6, y + 3, z + 6) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x + 9, y, z + 3, x + 9, y + 2, z + 5) + "},\"palette\":\"oak_log\",\"update_blocks\":false}");
		Map<BlockPos, BlockState> before = serverStates(x - 3, y, z - 3, x + 11, y + 6, z + 11);
		JsonObject smooth = mcp.ok("smooth", "{\"target\":{\"box\":" + box(x - 2, y, z - 2, x + 10, y + 5, z + 10) + "},\"strength\":2,"
				+ "\"mode\":\"grow\",\"fill_palette\":\"packed_mud\",\"update_blocks\":false}");
		check(smooth.has("changed_blocks") && smooth.get("changed_blocks").getAsInt() > 0, "smooth grew nothing: " + smooth);
		Map<BlockPos, BlockState> after = serverStates(x - 3, y, z - 3, x + 11, y + 6, z + 11);
		int filled = 0;
		for (Map.Entry<BlockPos, BlockState> entry : after.entrySet()) {
			BlockState old = before.get(entry.getKey());
			if (old.isAir() && !entry.getValue().isAir()) {
				filled++;
				check(name(entry.getValue()).equals("packed_mud"), "filled position got " + entry.getValue() + " at " + entry.getKey());
			}
		}
		check(filled > 0, "no position was filled: " + smooth);
		LOGGER.info("fill_palette: {} filled positions, all packed mud", filled);
	}

	private void unknownBlocks(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// block_info answers per item: known blocks are described, unknown ones get an error with suggestions.
		JsonObject info = mcp.ok("block_info", "{\"blocks\":[\"stone\",\"chain\",\"polished_andesite_wall\",\"oak_stairs[facing=up]\"]}");
		JsonArray items = info.getAsJsonArray("blocks");
		check(items.size() == 4 && info.get("unknown_count").getAsInt() == 3, "block_info items: " + info);
		check(items.get(0).getAsJsonObject().get("id").getAsString().equals("stone"), "stone described: " + info);
		JsonObject chain = items.get(1).getAsJsonObject();
		check(chain.get("input").getAsString().equals("chain") && chain.getAsJsonArray("suggestions").toString().contains("iron_chain"),
				"chain suggestions: " + chain);
		check(items.get(2).getAsJsonObject().has("error"), "unknown wall: " + info);
		check(items.get(3).getAsJsonObject().get("error").getAsString().contains("facing"), "bad property: " + info);

		// set_blocks and palettes refuse with every unknown id at once, and write nothing.
		McpTestClient.Result set = mcp.call("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],\"block\":\"stone\"},"
				+ "{\"pos\":[" + (x + 1) + "," + y + "," + z + "],\"block\":\"polished_andesite_wall\"},"
				+ "{\"pos\":[" + (x + 2) + "," + y + "," + z + "],\"block\":\"chain\"},"
				+ "{\"pos\":[" + (x + 3) + "," + y + "," + z + "],\"block\":\"chain\"}]}");
		check(set.error() && set.text().contains("'polished_andesite_wall'") && set.text().contains("'chain' (did you mean: iron_chain")
				&& set.text().contains("nothing was changed"), "set_blocks unknown ids: " + set.text());
		check(!serverBlock(x, y, z).equals("stone"), "a refused set_blocks must not write");
		McpTestClient.Result fill = mcp.call("fill", "{\"target\":{\"box\":" + box(x, y, z, x + 1, y, z) + "},\"palette\":"
				+ "[\"stone\",\"granit\",{\"block\":\"andesit\",\"weight\":2}]}");
		check(fill.error() && fill.text().contains("'granit'") && fill.text().contains("'andesit'"), "fill unknown ids: " + fill.text());
		McpTestClient.Result replace = mcp.call("replace", "{\"target\":{\"box\":" + box(x, y, z, x + 1, y, z) + "},\"from\":"
				+ "[\"#leafs\",\"stonee\"],\"palette\":[\"stone\",\"granitt\",\"oak_stairs[facing\"]}");
		check(replace.error() && replace.text().contains("'#leafs'") && replace.text().contains("'stonee'") && replace.text().contains("'granitt'")
				&& replace.text().startsWith("4 block strings"), "replace unknown (palette and from together): " + replace.text());
		LOGGER.info("unknown blocks: per-item block_info and collected refusals OK");
	}

	private void leafDistance(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// Leaves placed with the wrong distance next to a log are recomputed by the block updates: counted, not "reshaped".
		JsonObject tree = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + y + "," + z + "],\"block\":\"oak_log\"},"
				+ "{\"pos\":[" + x + "," + (y + 1) + "," + z + "],\"block\":\"oak_log\"},"
				+ "{\"pos\":[" + (x + 1) + "," + (y + 1) + "," + z + "],\"block\":\"oak_leaves[distance=7,persistent=false]\"},"
				+ "{\"pos\":[" + (x - 1) + "," + (y + 1) + "," + z + "],\"block\":\"oak_leaves[distance=7,persistent=false]\"},"
				+ "{\"pos\":[" + x + "," + (y + 2) + "," + z + "],\"block\":\"oak_leaves[distance=7,persistent=false]\"},"
				+ "{\"pos\":[" + (x + 3) + "," + y + "," + z + "],\"block\":\"glass_pane\"},"
				+ "{\"pos\":[" + (x + 4) + "," + y + "," + z + "],\"block\":\"glass_pane\"}]}");
		JsonObject changes = tree.getAsJsonObject("block_update_changes");
		check(changes != null && changes.has("leaf_distance_updates") && changes.get("leaf_distance_updates").getAsInt() >= 1,
				"leaf distance updates: " + tree);
		check(changes.get("reshaped").getAsInt() >= 2 && !changes.getAsJsonArray("examples").toString().contains("leaves"),
				"leaves must not be counted as reshaped: " + tree);
		mcp.ok("undo", "{}");
		LOGGER.info("leaf distance updates counted separately: {}", changes.get("leaf_distance_updates"));
	}

	private void buriedPlayer(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// An edit next to the player does not warn; one that encloses the player does.
		JsonObject near = mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + (x + 3) + "," + y + "," + z + "],\"block\":\"stone\"}]}");
		check(!near.toString().contains("inside blocks"), "false buried warning: " + near);
		mcp.ok("undo", "{}");
		JsonObject buried = mcp.ok("fill", "{\"target\":{\"box\":" + box(x - 2, y, z - 2, x + 2, y + 2, z + 2) + "},\"palette\":\"stone\","
				+ "\"update_blocks\":false}");
		check(buried.has("warnings") && buried.getAsJsonArray("warnings").toString().contains("inside blocks")
				&& buried.getAsJsonArray("warnings").toString().contains("teleport"), "buried warning: " + buried);
		JsonObject freed = mcp.ok("undo", "{}");
		check(!freed.toString().contains("inside blocks"), "undo frees the player: " + freed);
		context.waitTicks(2);
		LOGGER.info("buried player warning OK");
	}

	private void largeRequest(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		// 100,000 entries with long leaf states (about 9 MB) fit the default request size (an old config is migrated).
		StringBuilder blocks = new StringBuilder(10_000_000);
		int count = 0;
		for (int dx = 0; dx < 50; dx++) {
			for (int dy = 0; dy < 40; dy++) {
				for (int dz = 0; dz < 50; dz++) {
					blocks.append(count++ == 0 ? "" : ",").append("{\"pos\":[").append(x + dx).append(',').append(y + dy).append(',')
							.append(z + dz).append("],\"block\":\"oak_leaves[distance=7,persistent=true,waterlogged=false]\"}");
				}
			}
		}
		JsonObject info = mcp.ok("server_info", "{}");
		check(info.getAsJsonObject("limits").get("max_request_bytes").getAsInt() >= 16 << 20, "request size limit: " + info);
		JsonObject written = mcp.ok("set_blocks", "{\"blocks\":[" + blocks + "],\"update_blocks\":false,\"wait_seconds\":50}");
		for (int i = 0; i < 6 && !written.has("changed_blocks"); i++) {
			JsonObject status = mcp.ok("job_status", "{\"job_id\":\"" + written.get("job_id").getAsString() + "\",\"wait_seconds\":50}");
			if (status.has("result")) {
				written = status.getAsJsonObject("result");
			}
		}
		check(written.get("changed_blocks").getAsInt() == 100_000, "large set_blocks: " + written);
		check(serverBlock(x + 49, y + 39, z + 49).equals("oak_leaves"), "last entry written");
		mcp.ok("undo", "{}");
		LOGGER.info("100,000-entry set_blocks request ({} bytes) OK", blocks.length());
	}

	private void worldConditions(ClientGameTestContext context, McpTestClient mcp) {
		record Conditions(boolean raining, boolean thundering, String difficulty, boolean advanceWeather, int randomTicks) {
		}
		java.util.function.Supplier<Conditions> read = () -> singleplayer.getServer().computeOnServer(server -> new Conditions(
				server.getWeatherData().isRaining(), server.getWeatherData().isThundering(),
				server.getWorldData().getDifficulty().getSerializedName(),
				server.overworld().getGameRules().get(net.minecraft.world.level.gamerules.GameRules.ADVANCE_WEATHER),
				server.overworld().getGameRules().get(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED)));
		Conditions before = read.get();
		JsonObject set = mcp.ok("set_world_conditions", "{\"weather\":\"thunder\",\"weather_duration_ticks\":6000,\"time_of_day\":6000,"
				+ "\"difficulty\":\"peaceful\",\"game_rules\":{\"advance_weather\":false,\"minecraft:random_tick_speed\":0}}");
		Conditions changed = read.get();
		check(changed.raining() && changed.thundering() && changed.difficulty().equals("peaceful") && !changed.advanceWeather()
				&& changed.randomTicks() == 0, "conditions on the server: " + changed + " " + set);
		JsonObject now = set.getAsJsonObject("now");
		check(now.get("weather").getAsString().equals("thunder") && now.get("time_of_day").getAsInt() == 6000, "now: " + set);
		JsonObject previous = set.getAsJsonObject("previous");
		check(previous.get("difficulty").getAsString().equals(before.difficulty())
				&& previous.getAsJsonObject("game_rules").get("advance_weather").getAsBoolean() == before.advanceWeather()
				&& previous.getAsJsonObject("game_rules").get("random_tick_speed").getAsInt() == before.randomTicks(), "previous: " + set);
		check(set.get("note").getAsString().contains("not in Axiom's history"), "note: " + set);

		// Old names and bad values are refused before anything changes.
		McpTestClient.Result old = mcp.call("set_world_conditions", "{\"weather\":\"clear\",\"game_rules\":{\"doWeatherCycle\":true}}");
		check(old.error() && old.text().contains("'advance_weather'") && old.text().contains("Valid game rules:"), "old name: " + old.text());
		McpTestClient.Result bad = mcp.call("set_world_conditions", "{\"weather\":\"clear\",\"game_rules\":{\"advance_weather\":\"maybe\"}}");
		check(bad.error() && bad.text().contains("advance_weather"), "bad value: " + bad.text());
		check(read.get().thundering(), "a refused call must change nothing");

		// previous restores everything.
		mcp.ok("set_world_conditions", previous.toString());
		Conditions restored = read.get();
		check(restored.difficulty().equals(before.difficulty()) && restored.advanceWeather() == before.advanceWeather()
				&& restored.randomTicks() == before.randomTicks() && restored.raining() == before.raining(), "restored: " + restored + " vs " + before);
		LOGGER.info("world conditions: set, refused, restored OK");
	}

	private void teleport(ClientGameTestContext context, McpTestClient mcp, int x, int y, int z) {
		JsonObject moved = mcp.ok("teleport", "{\"position\":[" + (x + 40) + "," + y + "," + z + "],\"yaw\":90,\"chunk_radius\":2}");
		JsonArray previous = moved.getAsJsonObject("previous").getAsJsonArray("position");
		check(Math.abs(previous.get(0).getAsDouble() - (x + 0.5)) < 1.5, "previous position: " + moved);
		double px = singleplayer.getServer().computeOnServer(server -> server.getPlayerList().getPlayers().get(0).getX());
		check(Math.abs(px - (x + 40.5)) < 0.01, "player not moved on the server: " + px);
		check(moved.get("chunks_loaded").getAsInt() == moved.get("chunks_expected").getAsInt(), "chunks around the target: " + moved);
		McpTestClient.Result stuck = mcp.call("teleport", "{\"position\":[" + x + "," + (y - 2) + "," + z + "]}");
		check(stuck.error() && stuck.text().contains("stuck"), "teleport into the ground must be refused: " + stuck.text());
		mcp.ok("teleport", "{\"position\":[" + x + "," + y + "," + z + "]}");
		context.waitTicks(2);
		LOGGER.info("teleport OK");
	}

	private String signLine(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> {
			BlockEntity entity = server.overworld().getBlockEntity(new BlockPos(x, y, z));
			return entity instanceof SignBlockEntity sign ? sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT).getMessages(false).get(0).getString() : "<no sign>";
		});
	}

	private String firstItem(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> {
			BlockEntity entity = server.overworld().getBlockEntity(new BlockPos(x, y, z));
			if (!(entity instanceof Container container)) {
				return "<no container>";
			}
			var stack = container.getItem(0);
			return stack.getCount() + " " + BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		});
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
