package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import com.moulberry.axiomclientapi.service.RegionProvider;
import com.moulberry.axiomclientapi.service.ToolService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * End-to-end test: selection, operations, clipboard, blueprints, stamping and schematics over real HTTP JSON-RPC, with
 * every world change checked block for block on the integrated server and undone again.
 */
public class SelectionClipboardGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP selection test");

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
			cleanFiles();
			try {
				run(context, mcp);
			} finally {
				cleanFiles();
			}
			LOGGER.info("SELECTION CLIPBOARD OK");
		}
	}

	private static void awaitReady(ClientGameTestContext context, McpTestClient mcp) {
		// Axiom greets a fresh world with its introduction screen, which pauses singleplayer.
		context.runOnClient(mc -> {
			mc.options.pauseOnLostFocus = false;
			mc.gui.setScreen(null);
		});
		context.waitTicks(5);
		JsonObject info = null;
		for (int attempt = 0; attempt < 60; attempt++) {
			info = mcp.ok("server_info", "{}");
			if (info.getAsJsonObject("readiness").get("ready").getAsBoolean()) {
				return;
			}
			context.runOnClient(mc -> mc.gui.setScreen(null));
			context.waitTicks(10);
		}
		throw new AssertionError("never ready: " + info);
	}

	private void run(ClientGameTestContext context, McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		// Everything is built high in the air: no terrain or trees in the way, only air around.
		int bx = feet.get(0).getAsInt() + 6;
		int by = feet.get(1).getAsInt() + 40;
		int bz = feet.get(2).getAsInt() + 6;
		int startIndex = mcp.ok("server_info", "{}").get("history_index").getAsInt();

		// --- a small asymmetric structure: stone floor, gold pillar, stairs, diamond block ---------------------------
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx, by, bz, bx + 4, by, bz + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + bx + "," + (by + 1) + "," + bz + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + bx + "," + (by + 2) + "," + bz + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + (bx + 4) + "," + (by + 1) + "," + bz + "],\"block\":\"oak_stairs[facing=north,half=bottom]\"},"
				+ "{\"pos\":[" + (bx + 2) + "," + (by + 1) + "," + (bz + 4) + "],\"block\":\"diamond_block\"}],\"update_blocks\":false}");
		Map<BlockPos, BlockState> structure = serverStates(bx, by, bz, bx + 4, by + 2, bz + 4);

		// --- select ----------------------------------------------------------------------------------------------------
		JsonObject select = mcp.ok("select", "{\"boxes\":[" + box(bx, by, bz, bx + 4, by + 2, bz + 4) + "]}");
		check(select.getAsJsonObject("selection").get("blocks").getAsInt() == 5 * 3 * 5, "select count: " + select);
		check(select.getAsJsonObject("selection").get("min").toString().equals("[" + bx + "," + by + "," + bz + "]"), "select min: " + select);
		JsonObject ctxSel = mcp.ok("get_context", "{}");
		check(ctxSel.has("selection"), "get_context should show the selection: " + ctxSel);

		// --- copy ------------------------------------------------------------------------------------------------------
		JsonObject copy = mcp.ok("copy", "{\"target\":{\"selection\":true}}");
		check(copy.getAsJsonArray("size").toString().equals("[5,3,5]"), "copy size: " + copy);
		check(copy.get("blocks").getAsInt() == 29, "copy blocks (solid only): " + copy);
		check(mcp.ok("get_context", "{}").has("selection"), "copy must leave the selection alone");

		// --- paste rotated -----------------------------------------------------------------------------------------------
		int px = bx + 12;
		int pz = bz + 12;
		int beforePaste = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		JsonObject paste = mcp.ok("paste", "{\"position\":[" + px + "," + by + "," + pz + "],\"rotate\":90,\"update_blocks\":false}");
		check(paste.get("changed_blocks").getAsInt() == 29, "paste changed_blocks: " + paste);
		check(paste.get("history_index").getAsInt() == beforePaste + 1, "paste history index: " + paste);
		// 90 degrees clockwise seen from above: (dx, dz) -> (4 - dz, dx)
		for (Map.Entry<BlockPos, BlockState> entry : structure.entrySet()) {
			BlockPos from = entry.getKey();
			int dx = from.getX() - bx;
			int dz = from.getZ() - bz;
			BlockPos to = new BlockPos(px + 4 - dz, from.getY(), pz + dx);
			BlockState expected = entry.getValue().rotate(Rotation.CLOCKWISE_90);
			if (expected.isAir()) {
				continue;
			}
			check(serverState(to).equals(expected.toString()), "rotated paste at " + to + ": " + serverState(to) + " expected " + expected);
		}
		check(serverState(new BlockPos(px + 4, by + 1, pz + 4)).contains("facing=east"), "stairs should face east after the quarter turn");
		JsonObject undoPaste = mcp.ok("undo", "{}");
		check(undoPaste.get("history_index").getAsInt() == beforePaste, "undo paste index: " + undoPaste);
		check(serverBlock(new BlockPos(px + 4, by + 1, pz + 4)).equals("air"), "undo should remove the pasted stairs");
		mcp.ok("redo", "{}");
		check(serverBlock(new BlockPos(px + 4, by + 1, pz + 4)).equals("oak_stairs"), "redo should bring the stairs back");
		// everything above is undone again; the structure at bx stays gone for the rest of the test
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
		check(serverBlock(new BlockPos(bx, by, bz)).equals("air"), "revert_to should clear everything built by the test so far");

		operations(context, mcp, bx, by, bz, startIndex);
		selectionModes(mcp, bx, by, bz);
		// blueprints and schematics work on the west side, inside the loaded chunks
		int westX = feet.get(0).getAsInt() - 80;
		int westZ = feet.get(2).getAsInt() + 30;
		blueprints(mcp, westX, by, westZ, feet);
		blockEntities(context, mcp, westX, by, westZ);
		schematics(context, mcp, westX, by, westZ);
		sparseExport(mcp, feet, by);
		LOGGER.info("final history check");
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
	}

	/** Rebuilds the asymmetric 5x3x5 structure at (x, y, z) and returns its server states. */
	private Map<BlockPos, BlockState> buildStructure(McpTestClient mcp, int x, int y, int z) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(x, y, z, x + 4, y, z + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x + "," + (y + 1) + "," + z + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + x + "," + (y + 2) + "," + z + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + (x + 4) + "," + (y + 1) + "," + z + "],\"block\":\"oak_stairs[facing=north,half=bottom]\"},"
				+ "{\"pos\":[" + (x + 2) + "," + (y + 1) + "," + (z + 4) + "],\"block\":\"diamond_block\"}],\"update_blocks\":false}");
		return serverStates(x, y, z, x + 4, y + 2, z + 4);
	}

	private void operations(ClientGameTestContext context, McpTestClient mcp, int bx, int by, int bz, int startIndex) {
		// A solid 7x7x7 cube floating in the air, with air around it.
		int hx = bx + 30;
		String cube = box(hx, by, bz, hx + 6, by + 6, bz + 6);
		mcp.ok("fill", "{\"target\":{\"box\":" + cube + "},\"palette\":\"stone\",\"update_blocks\":false}");
		check(count(hx, by, bz, hx + 6, by + 6, bz + 6, "stone") == 343, "cube should be solid");

		// magic select: connected non-air from a corner = whole cube; surface only = the shell (343 - 125)
		JsonObject all = mcp.ok("select", "{\"magic\":{\"seed\":[" + hx + "," + by + "," + bz + "],\"compare\":\"non_air\"}}");
		check(selCount(all) == 343, "magic select whole cube: " + all);
		JsonObject skin = mcp.ok("select", "{\"magic\":{\"seed\":[" + hx + "," + by + "," + bz + "],\"compare\":\"block\",\"surface_only\":true}}");
		check(selCount(skin) == 343 - 125, "magic select surface only: " + skin);
		check(skin.getAsJsonObject("previous_selection").get("blocks").getAsInt() == 343, "previous selection reported: " + skin);
		JsonObject column = mcp.ok("select", "{\"magic\":{\"seed\":[" + hx + "," + by + "," + bz + "],\"compare\":\"state\",\"propagate\":[\"up\",\"down\"]}}");
		check(selCount(column) == 7, "magic select column: " + column);
		McpTestClient.Result airSeed = mcp.call("select", "{\"magic\":{\"seed\":[" + (hx - 3) + "," + by + "," + bz + "],\"compare\":\"solid\"}}");
		check(!airSeed.error() && airSeed.json().has("note"), "a seed in air selects nothing and leaves the selection: " + airSeed.text());
		check(airSeed.json().getAsJsonObject("selection").get("blocks").getAsInt() == 7, "selection unchanged after an empty magic select");

		// hollow on the selection (the cube)
		mcp.ok("select", "{\"boxes\":[" + cube + "]}");
		int beforeHollow = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		JsonObject hollow = mcp.ok("run_operation", "{\"operation\":\"hollow\"}");
		check(hollow.get("changed_blocks").getAsInt() == 125, "hollow changed_blocks: " + hollow);
		check(hollow.get("history_index").getAsInt() == beforeHollow + 1, "hollow history index: " + hollow);
		check(count(hx, by, bz, hx + 6, by + 6, bz + 6, "stone") == 218, "hollow shell count");
		check(count(hx + 1, by + 1, bz + 1, hx + 5, by + 5, bz + 5, "air") == 125, "hollow interior should be air");
		check(mcp.ok("get_context", "{}").getAsJsonObject("selection").get("blocks").getAsInt() == 343, "run_operation must keep the user's selection");
		mcp.ok("undo", "{}");
		check(count(hx, by, bz, hx + 6, by + 6, bz + 6, "stone") == 343, "undo should refill the hollow cube");
		mcp.ok("redo", "{}");
		check(count(hx, by, bz, hx + 6, by + 6, bz + 6, "stone") == 218, "redo should hollow again");

		// fill_gaps with an explicit target: the sealed interior fills with glass, the user's selection is put back
		Map<BlockPos, BlockState> small = buildStructure(mcp, bx, by + 20, bz);
		JsonObject keep = mcp.ok("select", "{\"boxes\":[" + box(bx, by + 20, bz, bx + 4, by + 22, bz + 4) + "]}");
		JsonObject gaps = mcp.ok("run_operation", "{\"operation\":\"fill_gaps\",\"block\":\"glass\",\"target\":{\"box\":"
				+ box(hx - 1, by - 1, bz - 1, hx + 7, by + 7, bz + 7) + "}}");
		check(gaps.get("changed_blocks").getAsInt() == 125, "fill_gaps changed_blocks: " + gaps);
		check(count(hx + 1, by + 1, bz + 1, hx + 5, by + 5, bz + 5, "glass") == 125, "fill_gaps should fill the interior with glass");
		JsonObject afterGaps = mcp.ok("get_context", "{}").getAsJsonObject("selection");
		check(afterGaps.get("blocks").getAsInt() == 75 && afterGaps.get("min").toString().equals("[" + bx + "," + (by + 20) + "," + bz + "]"),
				"run_operation with a target must restore the user's selection: " + afterGaps);
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx, by + 20, bz, bx + 4, by + 22, bz + 4) + "},\"palette\":\"air\",\"update_blocks\":false}");

		// fill_unreachable: dirt sealed inside a stone shell becomes sand
		int ux = bx + 30;
		int uz = bz + 14;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ux, by, uz, ux + 4, by + 4, uz + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ux + 1, by + 1, uz + 1, ux + 3, by + 3, uz + 3) + "},\"palette\":\"dirt\",\"update_blocks\":false}");
		mcp.ok("run_operation", "{\"operation\":\"fill_unreachable\",\"block\":\"sand\",\"target\":{\"box\":" + box(ux - 1, by - 1, uz - 1, ux + 5, by + 5, uz + 5) + "}}");
		check(count(ux + 1, by + 1, uz + 1, ux + 3, by + 3, uz + 3, "sand") == 27 && count(ux, by, uz, ux + 4, by + 4, uz + 4, "stone") == 125 - 27,
				"fill_unreachable result");

		// fill_nearest: one stone in an air box spreads to every air block
		int nx = bx + 40;
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + (nx + 1) + "," + (by + 1) + "," + (uz + 1) + "],\"block\":\"stone\"}],\"update_blocks\":false}");
		JsonObject nearest = mcp.ok("run_operation", "{\"operation\":\"fill_nearest\",\"target\":{\"box\":" + box(nx, by, uz, nx + 2, by + 2, uz + 2) + "}}");
		check(count(nx, by, uz, nx + 2, by + 2, uz + 2, "stone") == 27, "fill_nearest should fill the 3x3x3 box: " + nearest);

		// drain: water in a box disappears
		int wx = bx + 48;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(wx, by, uz, wx + 2, by + 2, uz + 2) + "},\"palette\":\"water\",\"update_blocks\":false}");
		mcp.ok("run_operation", "{\"operation\":\"drain\",\"target\":{\"box\":" + box(wx, by, uz, wx + 2, by + 2, uz + 2) + "}}");
		check(count(wx, by, uz, wx + 2, by + 2, uz + 2, "water") == 0, "drain should remove the water");
		mcp.ok("run_operation", "{\"operation\":\"waterlog\",\"target\":{\"box\":" + box(wx, by, uz, wx + 2, by + 2, uz + 2) + "}}");

		// simulate_gravity: a floating sand slab falls to the bottom of the selection
		int gx = bx + 56;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(gx, by + 4, uz, gx + 2, by + 4, uz + 2) + "},\"palette\":\"sand\",\"update_blocks\":false}");
		mcp.ok("run_operation", "{\"operation\":\"simulate_gravity\",\"target\":{\"box\":" + box(gx, by, uz, gx + 2, by + 5, uz + 2) + "}}");
		// the blocks fall until they rest on solid ground, which can be far below the selection (the flat world's surface)
		check(count(gx, by + 4, uz, gx + 2, by + 4, uz + 2, "sand") == 0 && count(gx, -64, uz, gx + 2, by, uz + 2, "sand") == 9, "simulate_gravity result");

		// update_blocks: fences placed without updates connect afterwards
		int fx = bx + 64;
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + fx + "," + by + "," + uz + "],\"block\":\"oak_fence\"},{\"pos\":[" + (fx + 1) + "," + by + ","
				+ uz + "],\"block\":\"oak_fence\"},{\"pos\":[" + (fx + 2) + "," + by + "," + uz + "],\"block\":\"oak_fence\"}],\"update_blocks\":false}");
		check(serverState(new BlockPos(fx + 1, by, uz)).contains("east=false"), "fences start unconnected");
		mcp.ok("run_operation", "{\"operation\":\"update_blocks\",\"target\":{\"box\":" + box(fx, by, uz, fx + 2, by, uz) + "}}");
		check(serverState(new BlockPos(fx + 1, by, uz)).contains("east=true"), "update_blocks should connect the fences");

		McpTestClient.Result none = mcp.call("run_operation", "{\"operation\":\"hollow\",\"target\":{\"box\":" + box(bx + 70, by, uz, bx + 72, by + 2, uz + 2) + "}}");
		check(!none.error() && none.json().get("changed_blocks").getAsInt() == 0, "an operation with nothing to do reports 0 changes: " + none.text());
		// a user edit that lands while an operation waits for its history entry is not taken as the operation's
		JsonObject waiting = mcp.ok("run_operation", "{\"operation\":\"hollow\",\"target\":{\"box\":" + box(bx + 70, by, uz, bx + 72, by + 2, uz + 2)
				+ "},\"wait_seconds\":0}");
		String operationJob = waiting.get("job_id").getAsString();
		context.waitTicks(10);
		BlockPos userBlock = new BlockPos(bx + 76, by, uz);
		context.runOnClient(mc -> {
			RegionProvider regions = ServiceLoader.load(RegionProvider.class, RegionProvider.class.getClassLoader()).findFirst().orElseThrow();
			ToolService tools = ServiceLoader.load(ToolService.class, ToolService.class.getClassLoader()).findFirst().orElseThrow();
			BlockRegion region = regions.createBlock();
			region.addBlock(userBlock.getX(), userBlock.getY(), userBlock.getZ(), Blocks.EMERALD_BLOCK.defaultBlockState());
			tools.pushBlockRegionChange(region);
		});
		JsonObject finished = mcp.ok("job_status", "{\"job_id\":\"" + operationJob + "\",\"wait_seconds\":30}");
		check(finished.get("state").getAsString().equals("succeeded")
				&& finished.getAsJsonObject("result").get("changed_blocks").getAsInt() == 0, "the operation must not claim the user's edit: " + finished);
		check(serverBlock(userBlock).equals("emerald_block"), "the user's edit landed");
		JsonObject newest = mcp.ok("list_history", "{\"limit\":1}").getAsJsonArray("history").get(0).getAsJsonObject();
		check(!newest.get("by").getAsString().equals("ai"), "the user's edit stays the user's in list_history: " + newest);
		McpTestClient.Result noSelection = mcp.call("select", "{\"clear\":true}");
		check(!noSelection.error(), "clear: " + noSelection.text());
		McpTestClient.Result refused = mcp.call("run_operation", "{\"operation\":\"hollow\"}");
		check(refused.error() && refused.text().contains("no selection"), "operation without selection: " + refused.text());
		McpTestClient.Result needsBlock = mcp.call("run_operation", "{\"operation\":\"fill_gaps\",\"target\":{\"box\":" + cube + "}}");
		check(needsBlock.error() && needsBlock.text().contains("block"), "fill_gaps without a block: " + needsBlock.text());
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
		check(count(hx, by, bz, hx + 6, by + 6, bz + 6, "stone") == 0, "revert_to clears the cube");
		check(small.size() == 75, "sanity");
	}

	private void selectionModes(McpTestClient mcp, int bx, int by, int bz) {
		int x = bx + 80;
		JsonObject a = mcp.ok("select", "{\"boxes\":[" + box(x, by, bz, x + 3, by + 3, bz + 3) + "]}");
		check(selCount(a) == 64, "box A: " + a);
		JsonObject add = mcp.ok("select", "{\"mode\":\"add\",\"boxes\":[" + box(x + 2, by, bz, x + 5, by + 3, bz + 3) + "]}");
		check(selCount(add) == 6 * 4 * 4, "add: " + add);
		JsonObject sub = mcp.ok("select", "{\"mode\":\"subtract\",\"boxes\":[" + box(x + 4, by, bz, x + 5, by + 3, bz + 3) + "]}");
		check(selCount(sub) == 4 * 4 * 4, "subtract: " + sub);
		JsonObject inter = mcp.ok("select", "{\"mode\":\"intersect\",\"boxes\":[" + box(x + 1, by + 1, bz + 1, x + 8, by + 8, bz + 8) + "]}");
		check(selCount(inter) == 3 * 3 * 3, "intersect: " + inter);
		JsonObject sphere = mcp.ok("select", "{\"target\":{\"sphere\":{\"center\":[" + x + "," + (by + 10) + "," + bz + "],\"radius\":3}}}");
		int sphereCount = selCount(sphere);
		check(sphereCount > 80 && sphereCount < 150, "sphere count: " + sphere);
		JsonObject cylinder = mcp.ok("select", "{\"mode\":\"add\",\"target\":{\"cylinder\":{\"center\":[" + x + "," + (by + 20) + "," + bz + "],\"radius\":2,\"height\":3}}}");
		check(selCount(cylinder) > sphereCount, "cylinder add: " + cylinder);
		// the selection set is real: a target selection fill only touches selected blocks (the sphere), not the whole bounding box
		mcp.ok("fill", "{\"target\":{\"selection\":true},\"palette\":\"gold_block\",\"update_blocks\":false}");
		int gold = count(x - 5, by + 5, bz - 5, x + 5, by + 15, bz + 5, "gold_block");
		check(gold == sphereCount, "fill on a sphere selection must write exactly the selected blocks: " + gold + " vs " + sphereCount);
		// select by mask inside a box: only the gold blocks of the sphere
		JsonObject masked = mcp.ok("select", "{\"target\":{\"box\":" + box(x - 5, by + 5, bz - 5, x + 5, by + 15, bz + 5) + "},\"mask\":\"block=gold_block\"}");
		check(selCount(masked) == sphereCount, "mask select: " + masked);
		JsonObject keepMasked = mcp.ok("select", "{\"boxes\":[" + box(x - 5, by + 5, bz - 5, x + 5, by + 15, bz + 5) + "]}");
		check(selCount(keepMasked) == 11 * 11 * 11, "box select: " + keepMasked);
		JsonObject maskOp = mcp.ok("modify_selection", "{\"operation\":\"mask\",\"mask\":\"block=gold_block\"}");
		check(selCount(maskOp) == sphereCount, "modify_selection mask: " + maskOp);
		JsonObject expand = mcp.ok("modify_selection", "{\"operation\":\"expand\",\"amount\":1}");
		check(selCount(expand) > sphereCount, "expand: " + expand);
		JsonObject shrink = mcp.ok("modify_selection", "{\"operation\":\"shrink\",\"amount\":1}");
		check(selCount(shrink) < selCount(expand), "shrink: " + shrink);
		mcp.ok("select", "{\"boxes\":[" + box(x, by + 30, bz, x + 8, by + 38, bz + 8) + "]}");
		JsonObject smooth = mcp.ok("modify_selection", "{\"operation\":\"smooth\",\"distance\":2,\"threshold\":0.3}");
		check(selCount(smooth) > 100 && selCount(smooth) != 9 * 9 * 9, "smooth changes the border of a box: " + smooth);
		mcp.ok("select", "{\"boxes\":[" + box(x, by + 30, bz, x + 8, by + 38, bz + 8) + "]}");
		JsonObject distort = mcp.ok("modify_selection", "{\"operation\":\"distort\",\"noise_radius\":4,\"distance\":2}");
		check(selCount(distort) > 100, "distort: " + distort);
		JsonObject before = mcp.ok("get_context", "{}").getAsJsonObject("selection");
		int minY = before.getAsJsonArray("min").get(1).getAsInt();
		JsonObject moved = mcp.ok("modify_selection", "{\"operation\":\"move\",\"offset\":[0,7,0]}");
		check(moved.getAsJsonObject("selection").getAsJsonArray("min").get(1).getAsInt() == minY + 7, "move: " + moved);
		JsonObject cleared = mcp.ok("select", "{\"clear\":true}");
		check(cleared.getAsJsonObject("selection").get("blocks").getAsInt() == 0, "clear: " + cleared);
		McpTestClient.Result empty = mcp.call("modify_selection", "{\"operation\":\"expand\"}");
		check(empty.error() && empty.text().contains("no selection"), "modify without selection: " + empty.text());
		// clear:false is not a source and must not clear anything
		mcp.ok("select", "{\"boxes\":[" + box(x, by, bz, x + 1, by + 1, bz + 1) + "]}");
		JsonObject notCleared = mcp.ok("select", "{\"mode\":\"add\",\"clear\":false,\"boxes\":[" + box(x + 5, by, bz, x + 6, by + 1, bz + 1) + "]}");
		check(selCount(notCleared) == 16, "clear:false with boxes must add, not clear: " + notCleared);
		check(mcp.call("select", "{\"clear\":false}").error(), "clear:false alone is not a source");
		// a huge single box that replaces the selection is free, but reshaping or combining it is refused
		mcp.ok("select", "{\"boxes\":[" + box(x, -60, bz, x + 1999, by, bz + 1999) + "]}");
		McpTestClient.Result tooBig = mcp.call("modify_selection", "{\"operation\":\"expand\",\"amount\":2}");
		check(tooBig.error() && tooBig.text().contains("limits.maxReadVolume"), "expand of a huge selection: " + tooBig.text());
		McpTestClient.Result tooBigAdd = mcp.call("select", "{\"mode\":\"add\",\"boxes\":[" + box(x, by, bz, x + 1999, by + 99, bz + 1999) + "]}");
		check(tooBigAdd.error() && tooBigAdd.text().contains("limits.maxReadVolume"), "adding a huge box: " + tooBigAdd.text());
		McpTestClient.Result smallAdd = mcp.call("select", "{\"mode\":\"add\",\"boxes\":[" + box(x, by, bz, x + 1, by + 1, bz + 1) + "]}");
		check(smallAdd.error() && smallAdd.text().contains("limits.maxReadVolume"), "adding to a huge selection: " + smallAdd.text());
		JsonObject cut = mcp.ok("select", "{\"mode\":\"intersect\",\"boxes\":[" + box(x, by - 1, bz, x + 1, by, bz + 1) + "]}");
		check(selCount(cut) == 8, "a huge box can still be cut down with a box: " + cut);
		// an intersection without a match leaves nothing selected
		JsonObject noMatch = mcp.ok("select", "{\"mode\":\"intersect\",\"boxes\":[" + box(x + 50, by, bz, x + 51, by, bz) + "]}");
		check(selCount(noMatch) == 0, "intersect without a match selects nothing: " + noMatch);
		// a target above the build height has no positions: the operation must not fall back to the user's selection
		mcp.ok("select", "{\"boxes\":[" + box(x, by, bz, x + 1, by + 1, bz + 1) + "]}");
		McpTestClient.Result outside = mcp.call("run_operation", "{\"operation\":\"hollow\",\"target\":{\"sphere\":{\"center\":[" + x + ",5000," + bz + "],\"radius\":2}}}");
		check(outside.error(), "an operation without positions must fail: " + outside.text());
		check(selCount(mcp.ok("select", "{\"mode\":\"add\",\"boxes\":[" + box(x, by, bz, x, by, bz) + "]}")) == 8, "the user's selection is untouched");
		mcp.ok("select", "{\"clear\":true}");
		McpTestClient.Result both = mcp.call("select", "{\"clear\":true,\"boxes\":[" + box(x, by, bz, x, by, bz) + "]}");
		check(both.error() && both.text().contains("exactly one"), "two sources: " + both.text());
		McpTestClient.Result badMask = mcp.call("select", "{\"boxes\":[" + box(x, by, bz, x, by, bz) + "],\"mask\":\"blok=stone\"}");
		check(badMask.error() && badMask.text().contains("mask"), "bad mask: " + badMask.text());
	}

	private void blueprints(McpTestClient mcp, int bx, int by, int bz, JsonArray feet) {
		int startIndex = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		int sx = bx;
		Map<BlockPos, BlockState> structure = buildStructure(mcp, sx, by, bz);
		mcp.ok("select", "{\"clear\":true}");
		McpTestClient.Result copy = mcp.call("copy", "{\"target\":{\"box\":" + box(sx, by, bz, sx + 4, by + 2, bz + 4) + "},\"name\":\"ai test structure\"}");
		check(!copy.error() && copy.json().get("blocks").getAsInt() == 29, "copy: " + copy.text());

		// save / list / load
		JsonObject saved = mcp.ok("save_blueprint", "{\"name\":\"AI test structure\",\"file\":\"ai_test/structure\",\"tags\":[\"test\",\"asym\"],\"overwrite\":true}");
		check(saved.get("file").getAsString().equals("Axiom MCP/ai_test/structure.bp") && saved.get("blocks").getAsInt() == 29, "save_blueprint: " + saved);
		McpTestClient.Result again = mcp.call("save_blueprint", "{\"name\":\"AI test structure\",\"file\":\"ai_test/structure\"}");
		check(again.error() && again.text().contains("overwrite"), "second save without overwrite must fail: " + again.text());
		McpTestClient.Result traversal = mcp.call("save_blueprint", "{\"name\":\"x\",\"file\":\"../../evil\"}");
		check(traversal.error(), "path traversal must be refused: " + traversal.text());
		McpTestClient.Result absolute = mcp.call("save_blueprint", "{\"name\":\"x\",\"file\":\"/tmp/evil\"}");
		check(absolute.error(), "absolute path must be refused: " + absolute.text());
		// Overwrite only reaches the AI's own folder, never a blueprint of the user at the library root
		Path userBlueprint = FabricLoader.getInstance().getConfigDir().resolve("axiom/blueprints/ai_test_user.bp");
		try {
			Files.writeString(userBlueprint, "user");
			JsonObject own = mcp.ok("save_blueprint", "{\"name\":\"x\",\"file\":\"ai_test_user\",\"overwrite\":true,\"thumbnail\":false}");
			check(own.get("file").getAsString().equals("Axiom MCP/ai_test_user.bp"), "save goes into the AI folder: " + own);
			check(Files.readString(userBlueprint).equals("user"), "the user's blueprint stays untouched");
			Files.deleteIfExists(FabricLoader.getInstance().getConfigDir().resolve("axiom/blueprints/Axiom MCP/ai_test_user.bp"));
			Files.deleteIfExists(userBlueprint);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		McpTestClient.Result listed = mcp.call("list_blueprints", "{\"query\":\"ai test\",\"thumbnails\":1}");
		check(!listed.error() && listed.json().get("total").getAsInt() >= 1, "list_blueprints: " + listed.text());
		JsonObject entry = null;
		for (var element : listed.json().getAsJsonArray("blueprints")) {
			if (element.getAsJsonObject().get("file").getAsString().equals("Axiom MCP/ai_test/structure.bp")) {
				entry = element.getAsJsonObject();
			}
		}
		check(entry != null && entry.get("name").getAsString().equals("AI test structure") && entry.get("blocks").getAsInt() == 29
				&& entry.getAsJsonArray("size").toString().equals("[5,3,5]") && entry.getAsJsonArray("tags").size() == 2, "blueprint entry: " + listed.text());
		check(listed.images() == 1 && entry.has("thumbnail_image"), "thumbnail image expected: " + listed.text());
		check(mcp.ok("list_blueprints", "{\"folder\":\"Axiom MCP/ai_test\"}").get("total").getAsInt() == 1, "folder filter");
		mcp.ok("get_context", "{}");
		JsonObject loaded = mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		check(loaded.get("blocks").getAsInt() == 29 && loaded.getAsJsonArray("size").toString().equals("[5,3,5]"), "load_blueprint: " + loaded);
		check(mcp.call("load_blueprint", "{\"file\":\"ai_test/missing.bp\"}").error(), "missing blueprint");
		check(mcp.call("load_blueprint", "{\"file\":\"../structure.bp\"}").error(), "load traversal");

		// stamp at three points, turned 90 degrees clockwise
		int qx = bx;
		int qz = bz + 10;
		int[] xs = {qx, qx + 8, qx + 16};
		int before = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		JsonObject stamp = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[" + xs[0] + "," + by + "," + qz + "],["
				+ xs[1] + "," + by + "," + qz + "],[" + xs[2] + "," + by + "," + qz + "]],\"yaw\":90,\"update_blocks\":false}");
		check(stamp.get("stamps_placed").getAsInt() == 3 && stamp.get("changed_blocks").getAsInt() == 3 * 29 && stamp.get("history_index").getAsInt() == before + 1,
				"stamp: " + stamp);
		for (int px : xs) {
			for (Map.Entry<BlockPos, BlockState> e : structure.entrySet()) {
				int dx = e.getKey().getX() - sx;
				int dz = e.getKey().getZ() - bz;
				BlockPos to = new BlockPos(px - 2 + 4 - dz, e.getKey().getY(), qz - 2 + dx);
				BlockState expected = e.getValue().rotate(Rotation.CLOCKWISE_90);
				check(serverState(to).equals(expected.toString()), "stamp at " + px + ": " + to + " is " + serverState(to) + ", expected " + expected);
			}
		}
		mcp.ok("undo", "{}");
		check(count(qx - 3, by, qz - 3, qx + 20, by + 3, qz + 3, "stone") == 0, "one undo removes all three stamps");

		// keep_existing: a block that is already there stays, and is not counted
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + (qx - 2) + "," + by + "," + (qz - 2) + "],\"block\":\"diamond_block\"}],\"update_blocks\":false}");
		JsonObject kept = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[" + qx + "," + by + "," + qz
				+ "]],\"keep_existing\":true,\"update_blocks\":false}");
		check(kept.get("changed_blocks").getAsInt() == 28 && !kept.has("warnings"), "stamp keep_existing counts only what it wrote: " + kept);
		check(serverBlock(new BlockPos(qx - 2, by, qz - 2)).equals("diamond_block"), "keep_existing keeps the existing block");
		mcp.ok("undo", "{}");
		mcp.ok("undo", "{}");

		// spacing, random yaw and flip, surface points
		int surfaceZ = feet.get(2).getAsInt() + 45;
		int surfaceX = feet.get(0).getAsInt() + 10;
		StringBuilder points = new StringBuilder();
		for (int i = 0; i < 12; i++) {
			points.append(i == 0 ? "" : ",").append("[").append(surfaceX + i * 4).append(",").append(surfaceZ).append("]");
		}
		JsonObject scatter = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\",\"weight\":2}],\"points\":[" + points
				+ "],\"random_yaw\":true,\"random_flip\":true,\"min_spacing\":7,\"seed\":5,\"update_blocks\":false}");
		check(scatter.get("stamps_placed").getAsInt() == 6 && scatter.get("skipped_for_spacing").getAsInt() == 6, "spacing 7 over 4-block steps keeps every second point: " + scatter);
		check(count(surfaceX - 3, -70, surfaceZ - 3, surfaceX + 60, -40, surfaceZ + 3, "gold_block") == 12, "six stamps with two gold blocks each");
		JsonObject again2 = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[" + surfaceX + "," + surfaceZ + "]],\"dry_run\":true}");
		check(again2.get("dry_run").getAsBoolean() && again2.has("would_write_blocks"), "dry run: " + again2);
		mcp.ok("undo", "{}");

		// foundation extension and gravity on a platform
		int platformY = by - 10;
		int fx = bx + 6;
		int fz = bz + 22;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(fx - 6, platformY, fz - 6, fx + 26, platformY, fz + 6) + "},\"palette\":\"cobblestone\",\"update_blocks\":false}");
		JsonObject foundation = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[" + fx + "," + (platformY + 6) + "," + fz
				+ "]],\"extend_foundation\":true,\"update_blocks\":false}");
		check(foundation.get("changed_blocks").getAsInt() == 29 + 5 * 25 - 0, "foundation columns: " + foundation);
		for (int y = platformY + 1; y <= platformY + 5; y++) {
			check(serverBlock(new BlockPos(fx - 2, y, fz - 2)).equals("stone"), "foundation should reach the platform at y=" + y);
		}
		JsonObject gravity = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[" + (fx + 16) + "," + (platformY + 6) + "," + fz
				+ "]],\"apply_gravity\":true,\"update_blocks\":false}");
		check(gravity.get("changed_blocks").getAsInt() == 29, "gravity: " + gravity);
		// column (dx=0, dz=0): stone, gold, gold on the platform
		check(serverBlock(new BlockPos(fx + 14, platformY + 1, fz - 2)).equals("stone") && serverBlock(new BlockPos(fx + 14, platformY + 2, fz - 2)).equals("gold_block")
				&& serverBlock(new BlockPos(fx + 14, platformY + 3, fz - 2)).equals("gold_block"), "gravity should compact the pillar onto the platform");
		McpTestClient.Result both = mcp.call("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/structure.bp\"}],\"points\":[[0,64,0]],\"apply_gravity\":true,\"extend_foundation\":true}");
		check(both.error() && both.text().contains("cannot be combined"), "mutually exclusive options: " + both.text());

		// snap_to_ground: pasted 9 blocks above the platform, it comes down to rest on it
		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		JsonObject snapped = mcp.ok("paste", "{\"position\":[" + (fx + 21) + "," + (platformY + 10) + "," + (fz - 2) + "],\"snap_to_ground\":true,\"update_blocks\":false}");
		check(snapped.get("snapped_vertical_offset").getAsInt() == -9 && snapped.getAsJsonObject("bounds").getAsJsonArray("min").get(1).getAsInt() == platformY + 1,
				"snap_to_ground: " + snapped);
		check(serverBlock(new BlockPos(fx + 21, platformY + 1, fz - 2)).equals("stone") && serverBlock(new BlockPos(fx + 21, platformY + 2, fz - 2)).equals("gold_block"),
				"the snapped paste rests on the platform");

		// transform_clipboard: a positive y rotation turns like paste's rotate (clockwise from above): the gold pillar moves from the north-west to the north-east corner
		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		JsonObject turned = mcp.ok("transform_clipboard", "{\"rotate\":{\"y\":90}}");
		int tx = bx + 100;
		JsonObject turnedPaste = mcp.ok("paste", "{\"position\":[" + tx + "," + by + "," + bz + "],\"update_blocks\":false}");
		JsonArray turnedMin = turnedPaste.getAsJsonObject("bounds").getAsJsonArray("min");
		JsonArray turnedMax = turnedPaste.getAsJsonObject("bounds").getAsJsonArray("max");
		int minX = turnedMin.get(0).getAsInt();
		int maxX = turnedMax.get(0).getAsInt();
		int minZ = turnedMin.get(2).getAsInt();
		int maxZ = turnedMax.get(2).getAsInt();
		int goldEast = 0;
		int goldWest = 0;
		int goldNorth = 0;
		for (Map.Entry<BlockPos, BlockState> e : serverStates(minX, by, minZ, maxX, by + 4, maxZ).entrySet()) {
			if (name(e.getValue()).equals("gold_block")) {
				goldEast += e.getKey().getX() >= (minX + maxX) / 2 + 1 ? 1 : 0;
				goldWest += e.getKey().getX() <= (minX + maxX) / 2 - 1 ? 1 : 0;
				goldNorth += e.getKey().getZ() <= (minZ + maxZ) / 2 - 1 ? 1 : 0;
			}
		}
		check(goldEast > 0 && goldWest == 0 && goldNorth > 0, "rotate y=90 should move the pillar to the north-east: east " + goldEast + " west " + goldWest
				+ " north " + goldNorth + " in " + turned);
		mcp.ok("undo", "{}");

		// transform_clipboard
		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		JsonObject scaled = mcp.ok("transform_clipboard", "{\"scale\":2}");
		check(scaled.getAsJsonArray("size").toString().equals("[10,6,10]") && scaled.get("blocks").getAsInt() > 29 * 4, "scale 2: " + scaled);
		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		JsonObject rotated = mcp.ok("transform_clipboard", "{\"rotate\":{\"y\":45}}");
		check(rotated.get("blocks").getAsInt() > 10, "rotate 45: " + rotated);
		JsonObject pasted = mcp.ok("paste", "{\"position\":[" + (bx + 46) + "," + by + "," + bz + "],\"update_blocks\":false}");
		check(pasted.get("changed_blocks").getAsInt() > 10, "paste of a transformed clipboard: " + pasted);
		check(mcp.call("transform_clipboard", "{}").error(), "transform without arguments");

		// paste options: anchor, flip, keep_existing, dry run
		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/structure.bp\"}");
		int ax = bx + 60;
		JsonObject centre = mcp.ok("paste", "{\"position\":[" + ax + "," + (by + 1) + "," + bz + "],\"anchor\":\"center\",\"flip\":[\"x\"],\"update_blocks\":false}");
		check(centre.getAsJsonObject("bounds").toString().equals(box(ax - 2, by, bz - 2, ax + 2, by + 2, bz + 2)), "anchor center bounds: " + centre);
		// mirrored along x: the stairs were at the east edge, now at the west edge
		check(serverBlock(new BlockPos(ax - 2, by + 1, bz - 2)).equals("oak_stairs") && serverBlock(new BlockPos(ax + 2, by + 1, bz - 2)).equals("gold_block"),
				"flip x should mirror the east-west order");
		JsonObject dry = mcp.ok("paste", "{\"position\":[" + ax + "," + (by + 1) + "," + bz + "],\"anchor\":\"center\",\"dry_run\":true}");
		check(dry.has("note") || dry.has("would_change_blocks"), "dry run answers: " + dry);
		JsonObject keep = mcp.ok("paste", "{\"position\":[" + ax + "," + (by + 1) + "," + (bz + 2) + "],\"anchor\":\"center\",\"keep_existing\":true}");
		check(keep.get("changed_blocks").getAsInt() < 29 && keep.get("block_updates").getAsString().equals("requested"),
				"keep_existing should skip blocks that overlap the first paste, and block updates run by default: " + keep);

		// cut: removes the blocks, the clipboard keeps them, undo restores
		int cx = bx + 70;
		buildStructure(mcp, cx, by, bz);
		int beforeCut = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		JsonObject cut = mcp.ok("copy", "{\"target\":{\"box\":" + box(cx, by, bz, cx + 4, by + 2, bz + 4) + "},\"cut\":true}");
		check(cut.get("blocks").getAsInt() == 29 && cut.has("cut") && cut.getAsJsonObject("cut").get("changed_blocks").getAsInt() == 29, "cut: " + cut);
		check(count(cx, by, bz, cx + 4, by + 2, bz + 4, "stone") == 0, "cut should clear the area");
		mcp.ok("undo", "{}");
		check(count(cx, by, bz, cx + 4, by + 2, bz + 4, "stone") == 25, "undo of a cut restores the blocks");
		check(mcp.ok("get_context", "{}").getAsJsonObject("clipboard").get("blocks").getAsInt() == 29, "the clipboard keeps the cut blocks");
		check(beforeCut >= 0, "sanity");

		// entities: an armor stand inside the copied box travels with it
		int ex = bx + 80;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ex, by, bz, ex + 4, by, bz + 4) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		singleplayer.getServer().runCommand("summon minecraft:armor_stand " + (ex + 2.5) + " " + (by + 1) + " " + (bz + 2.5));
		mcp.ok("select", "{\"boxes\":[" + box(bx, by + 30, bz, bx + 1, by + 31, bz + 1) + "]}");
		JsonObject entityCopy = null;
		for (int attempt = 0; attempt < 10 && (entityCopy == null || entityCopy.get("entities").getAsInt() == 0); attempt++) {
			entityCopy = mcp.ok("copy", "{\"target\":{\"box\":" + box(ex, by, bz, ex + 4, by + 2, bz + 4) + "},\"include_entities\":true}");
		}
		check(entityCopy.get("entities").getAsInt() == 1, "copy include_entities: " + entityCopy);
		// Axiom's copy runs on a temporary selection; the user's selection is back afterwards, also after the entity request
		JsonObject keptSelection = mcp.ok("get_context", "{}").getAsJsonObject("selection");
		check(keptSelection.get("blocks").getAsInt() == 8 && keptSelection.get("min").toString().equals("[" + bx + "," + (by + 30) + "," + bz + "]"),
				"copy must keep the user's selection: " + keptSelection);
		mcp.ok("paste", "{\"position\":[" + (ex + 10) + "," + by + "," + bz + "],\"update_blocks\":false}");
		int stands = singleplayer.getServer().computeOnServer(server -> armorStands(server, new net.minecraft.world.phys.AABB(ex + 9, by, bz - 1, ex + 16, by + 4, bz + 6)));
		check(stands == 1, "paste should spawn the copied armor stand: " + stands);
		mcp.ok("undo", "{}");
		int standsAfter = singleplayer.getServer().computeOnServer(server -> armorStands(server, new net.minecraft.world.phys.AABB(ex + 9, by, bz - 1, ex + 16, by + 4, bz + 6)));
		check(standsAfter == 0, "undo of a paste removes the spawned entities: " + standsAfter);
		singleplayer.getServer().runCommand("kill @e[type=minecraft:armor_stand]");
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
	}

	private int diamonds(BlockPos pos) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockEntity(pos) instanceof Container container
				? (container.getItem(0).is(Items.DIAMOND) ? container.getItem(0).getCount() : 0) : -1);
	}

	/** A chest with three diamonds travels through copy, paste, blueprints, stamp and schematics with its contents. */
	private void blockEntities(ClientGameTestContext context, McpTestClient mcp, int bx, int by, int bz) {
		int startIndex = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		int z = bz + 30;
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx, by, z, bx + 2, by, z + 2) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		BlockPos chest = new BlockPos(bx + 1, by + 1, z + 1);
		singleplayer.getServer().computeOnServer(server -> {
			server.overworld().setBlock(chest, Blocks.CHEST.defaultBlockState(), 3);
			ChestBlockEntity entity = (ChestBlockEntity) server.overworld().getBlockEntity(chest);
			entity.setItem(0, new ItemStack(Items.DIAMOND, 3));
			entity.setChanged();
			return null;
		});
		context.waitTicks(10);
		check(diamonds(chest) == 3, "the chest holds its diamonds on the server");
		JsonObject copy = mcp.ok("copy", "{\"target\":{\"box\":" + box(bx, by, z, bx + 2, by + 1, z + 2) + "}}");
		check(copy.get("block_entities").getAsInt() == 1 && copy.get("blocks").getAsInt() == 10, "copy keeps the chest's block entity: " + copy);

		mcp.ok("paste", "{\"position\":[" + (bx + 10) + "," + by + "," + z + "],\"update_blocks\":false}");
		BlockPos pasted = new BlockPos(bx + 11, by + 1, z + 1);
		check(diamonds(pasted) == 3, "paste restores the chest contents: " + diamonds(pasted));

		// The same paste again: nothing to do. With other contents in the same chest: only the block data is written.
		String again = "{\"position\":[" + (bx + 10) + "," + by + "," + z + "],\"update_blocks\":false";
		JsonObject same = mcp.ok("paste", again + "}");
		check(same.get("changed_blocks").getAsInt() == 0 && !same.has("updated_block_data"), "the same paste again changes nothing: " + same);
		singleplayer.getServer().computeOnServer(server -> {
			ChestBlockEntity entity = (ChestBlockEntity) server.overworld().getBlockEntity(pasted);
			entity.setItem(0, new ItemStack(Items.DIAMOND, 5));
			entity.setChanged();
			return null;
		});
		context.waitTicks(5);
		JsonObject preview = mcp.ok("paste", again + ",\"dry_run\":true}");
		check(preview.get("would_update_block_data").getAsInt() == 1 && diamonds(pasted) == 5, "dry run reports the block data: " + preview);
		JsonObject dataOnly = mcp.ok("paste", again + "}");
		check(dataOnly.get("changed_blocks").getAsInt() == 0 && dataOnly.get("updated_block_data").getAsInt() == 1 && diamonds(pasted) == 3,
				"paste over the same chest restores its contents: " + dataOnly + " " + diamonds(pasted));
		mcp.ok("undo", "{}");
		check(serverBlock(pasted).equals("chest") && diamonds(pasted) == 5, "undo brings the former contents back: " + diamonds(pasted));
		mcp.ok("redo", "{}");

		JsonObject saved = mcp.ok("save_blueprint", "{\"name\":\"AI test chest\",\"file\":\"ai_test/chest\",\"overwrite\":true,\"thumbnail\":false}");
		check(saved.get("thumbnail").getAsString().equals("placeholder"), "thumbnail:false stores the placeholder: " + saved);
		JsonObject stamp = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"Axiom MCP/ai_test/chest.bp\"}],\"points\":[[" + (bx + 21) + "," + by + "," + (z + 1) + "],["
				+ (bx + 25) + "," + by + "," + (z + 1) + "]]}");
		check(stamp.get("changed_blocks").getAsInt() == 20, "stamp of two chests: " + stamp);
		check(diamonds(new BlockPos(bx + 21, by + 1, z + 1)) == 3 && diamonds(new BlockPos(bx + 25, by + 1, z + 1)) == 3,
				"stamp keeps the block entity data of both chests");

		mcp.ok("export_schematic", "{\"file\":\"ai_test/chest.schem\",\"overwrite\":true}");
		Path gameDir = FabricLoader.getInstance().getGameDir();
		try {
			Files.createDirectories(gameDir.resolve("schematics"));
			Files.copy(gameDir.resolve("axiommcp/exports/ai_test/chest.schem"), gameDir.resolve("schematics/ai_test_chest.schem"),
					java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		JsonObject imported = mcp.ok("import_schematic", "{\"file\":\"ai_test_chest.schem\"}");
		check(imported.get("block_entities").getAsInt() == 1, "the schematic keeps the chest's block entity: " + imported);
		mcp.ok("paste", "{\"position\":[" + (bx + 30) + "," + by + "," + z + "],\"paste_air\":false,\"update_blocks\":false}");
		check(diamonds(new BlockPos(bx + 31, by + 1, z + 1)) == 3, "schematic round trip keeps the chest contents");

		mcp.ok("load_blueprint", "{\"file\":\"Axiom MCP/ai_test/chest.bp\"}");
		mcp.ok("paste", "{\"position\":[" + (bx + 40) + "," + by + "," + z + "],\"update_blocks\":false}");
		check(diamonds(new BlockPos(bx + 41, by + 1, z + 1)) == 3, "blueprint load and paste keep the chest contents");
		mcp.ok("undo", "{}");
		check(serverBlock(new BlockPos(bx + 41, by + 1, z + 1)).equals("air"), "undo of the paste removes the chest");
		activeContent(context, mcp, bx, by, z + 10);
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
		check(serverBlock(chest).equals("air") || serverBlock(chest).equals("chest"), "sanity");
	}

	private String command(BlockPos pos) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockEntity(pos) instanceof CommandBlockEntity entity
				? entity.getCommandBlock().getCommand() : null);
	}

	/** A command block (impulse, not powered, harmless command) is neutralised on paste unless allowed. */
	private void activeContent(ClientGameTestContext context, McpTestClient mcp, int bx, int by, int z) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(bx, by, z, bx + 2, by, z + 2) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		BlockPos source = new BlockPos(bx + 1, by + 1, z + 1);
		singleplayer.getServer().computeOnServer(server -> {
			server.overworld().setBlock(source, Blocks.COMMAND_BLOCK.defaultBlockState(), 3);
			CommandBlockEntity entity = (CommandBlockEntity) server.overworld().getBlockEntity(source);
			entity.getCommandBlock().setCommand("say axiom mcp test");
			entity.setChanged();
			return null;
		});
		context.waitTicks(10);
		check("say axiom mcp test".equals(command(source)), "the command block holds its command on the server: " + command(source));
		JsonObject copy = mcp.ok("copy", "{\"target\":{\"box\":" + box(bx, by, z, bx + 2, by + 1, z + 2) + "}}");
		check(copy.get("block_entities").getAsInt() == 1, "copy keeps the command block's data in the clipboard: " + copy);

		JsonObject neutralised = mcp.ok("paste", "{\"position\":[" + (bx + 10) + "," + by + "," + z + "],\"update_blocks\":false}");
		BlockPos plain = new BlockPos(bx + 11, by + 1, z + 1);
		check(neutralised.has("active_content") && neutralised.getAsJsonObject("active_content").get("block_entities_cleared").getAsInt() == 1,
				"paste reports the neutralised command block: " + neutralised);
		check(serverBlock(plain).equals("command_block"), "the block itself is pasted: " + serverBlock(plain));
		check("".equals(command(plain)), "the pasted command block has no command: '" + command(plain) + "'");

		JsonObject allowed = mcp.ok("paste", "{\"position\":[" + (bx + 20) + "," + by + "," + z + "],\"update_blocks\":false,"
				+ "\"allow_active_block_entities\":true}");
		check(!allowed.has("active_content"), "nothing is neutralised when allowed: " + allowed);
		check("say axiom mcp test".equals(command(new BlockPos(bx + 21, by + 1, z + 1))), "allow_active_block_entities keeps the command: "
				+ command(new BlockPos(bx + 21, by + 1, z + 1)));
		mcp.ok("undo", "{\"steps\":2}");
		check(serverBlock(plain).equals("air"), "undo removes the pasted command block");

		// Files: the clipboard still holds the command block with its command (only pastes are filtered).
		mcp.ok("save_blueprint", "{\"name\":\"AI test command\",\"file\":\"ai_test/command\",\"overwrite\":true,\"thumbnail\":false}");
		String file = "Axiom MCP/ai_test/command.bp";
		JsonObject stamp = mcp.ok("stamp", "{\"blueprints\":[{\"file\":\"" + file + "\"}],\"points\":[[" + (bx + 31) + "," + by + "," + (z + 1)
				+ "]],\"update_blocks\":false}");
		check(stamp.has("active_content") && stamp.getAsJsonObject("active_content").get("block_entities_cleared").getAsInt() == 1,
				"stamp reports the neutralised command block: " + stamp);
		BlockPos stamped = new BlockPos(bx + 31, by + 1, z + 1);
		check(serverBlock(stamped).equals("command_block") && "".equals(command(stamped)), "stamped command block without command: "
				+ serverBlock(stamped) + " '" + command(stamped) + "'");

		JsonObject loaded = mcp.ok("load_blueprint", "{\"file\":\"" + file + "\"}");
		check(loaded.has("active_content") && loaded.getAsJsonObject("active_content").get("block_entities_cleared").getAsInt() == 1,
				"load_blueprint reports the neutralised command block: " + loaded);
		mcp.ok("paste", "{\"position\":[" + (bx + 40) + "," + by + "," + z + "],\"update_blocks\":false,\"allow_active_block_entities\":true}");
		check("".equals(command(new BlockPos(bx + 41, by + 1, z + 1))), "a blueprint loaded without the flag has no command even when the paste allows it");

		JsonObject loadedAllowed = mcp.ok("load_blueprint", "{\"file\":\"" + file + "\",\"allow_active_block_entities\":true}");
		check(!loadedAllowed.has("active_content"), "nothing neutralised when allowed: " + loadedAllowed);
		mcp.ok("paste", "{\"position\":[" + (bx + 50) + "," + by + "," + z + "],\"update_blocks\":false,\"allow_active_block_entities\":true}");
		check("say axiom mcp test".equals(command(new BlockPos(bx + 51, by + 1, z + 1))), "load and paste with the flag keep the command");

		mcp.ok("export_schematic", "{\"file\":\"ai_test/command.schem\",\"overwrite\":true}");
		Path gameDir = FabricLoader.getInstance().getGameDir();
		try {
			Files.createDirectories(gameDir.resolve("schematics"));
			Files.copy(gameDir.resolve("axiommcp/exports/ai_test/command.schem"), gameDir.resolve("schematics/ai_test_command.schem"),
					java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		JsonObject imported = mcp.ok("import_schematic", "{\"file\":\"ai_test_command.schem\"}");
		check(imported.has("active_content") && imported.getAsJsonObject("active_content").get("block_entities_cleared").getAsInt() == 1,
				"import_schematic reports the neutralised command block: " + imported);
		mcp.ok("paste", "{\"position\":[" + (bx + 60) + "," + by + "," + z + "],\"paste_air\":false,\"update_blocks\":false}");
		BlockPos fromSchematic = new BlockPos(bx + 61, by + 1, z + 1);
		check(serverBlock(fromSchematic).equals("command_block") && "".equals(command(fromSchematic)), "imported command block without command: "
				+ serverBlock(fromSchematic) + " '" + command(fromSchematic) + "'");
		singleplayer.getServer().computeOnServer(server -> server.overworld().setBlock(source, Blocks.AIR.defaultBlockState(), 3));
	}

	private void schematics(ClientGameTestContext context, McpTestClient mcp, int bx, int by, int bz) {
		int startIndex = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		int sx = bx;
		Map<BlockPos, BlockState> structure = buildStructure(mcp, sx, by, bz);
		McpTestClient.Result empty = mcp.call("import_schematic", "{}");
		check(!empty.error() && empty.json().has("files"), "import_schematic without a file lists: " + empty.text());
		mcp.ok("copy", "{\"target\":{\"box\":" + box(sx, by, bz, sx + 4, by + 2, bz + 4) + "},\"include_air\":true}");
		JsonObject exported = mcp.ok("export_schematic", "{\"file\":\"ai_test/roundtrip.schem\",\"name\":\"Round trip\",\"overwrite\":true}");
		check(exported.get("file").getAsString().equals("ai_test/roundtrip.schem") && exported.get("bytes").getAsInt() > 50, "export_schematic: " + exported);
		check(mcp.call("export_schematic", "{\"file\":\"ai_test/roundtrip.schem\"}").error(), "export without overwrite must fail");
		JsonObject nbt = mcp.ok("export_schematic", "{\"file\":\"ai_test/structure.nbt\",\"overwrite\":true}");
		check(nbt.get("format").getAsString().equals("nbt") && nbt.get("bytes").getAsInt() > 50, "export nbt: " + nbt);
		for (String bad : new String[]{"../evil.schem", "/tmp/evil.schem", "C:/evil.schem", "evil.txt", "a//b.schem", "..\\evil.schem", ".hidden.schem"}) {
			McpTestClient.Result refused = mcp.call("export_schematic", "{\"file\":\"" + bad.replace("\\", "\\\\") + "\"}");
			check(refused.error(), "export of '" + bad + "' must be refused: " + refused.text());
		}
		check(mcp.call("import_schematic", "{\"file\":\"../exports/ai_test/roundtrip.schem\"}").error(), "import traversal");
		check(mcp.call("import_schematic", "{\"file\":\"missing.schem\"}").error(), "import of a missing file");

		// the user copies the export into the schematics folder, then it is imported
		Path gameDir = FabricLoader.getInstance().getGameDir();
		Path target = gameDir.resolve("schematics").resolve("ai_test_roundtrip.schem");
		try {
			Files.createDirectories(target.getParent());
			Files.copy(gameDir.resolve("axiommcp/exports/ai_test/roundtrip.schem"), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new AssertionError("could not copy the export: " + e);
		}
		JsonObject listing = mcp.ok("import_schematic", "{}");
		check(listing.getAsJsonArray("files").toString().contains("ai_test_roundtrip.schem"), "listing: " + listing);
		JsonObject imported = mcp.ok("import_schematic", "{\"file\":\"ai_test_roundtrip.schem\"}");
		check(imported.getAsJsonArray("size").toString().equals("[5,3,5]") && imported.get("blocks").getAsInt() == 75, "import: " + imported);
		int px = bx + 20;
		JsonObject pasted = mcp.ok("paste", "{\"position\":[" + px + "," + by + "," + bz + "],\"paste_air\":false,\"update_blocks\":false}");
		check(pasted.get("changed_blocks").getAsInt() == 29, "paste of the imported schematic: " + pasted);
		for (Map.Entry<BlockPos, BlockState> e : structure.entrySet()) {
			BlockPos to = new BlockPos(px + e.getKey().getX() - sx, e.getKey().getY(), bz + e.getKey().getZ() - bz);
			check(serverState(to).equals(e.getValue().toString()), "schematic round trip at " + to + ": " + serverState(to) + " expected " + e.getValue());
		}
		mcp.ok("undo", "{}");
		check(count(px, by, bz, px + 4, by + 2, bz + 4, "stone") == 0, "undo of the imported paste");

		// a hand-written legacy .schematic (block ids 1 = stone, 41 = gold block) must go through the legacy loader
		CompoundTag legacy = new CompoundTag();
		legacy.putString("Materials", "Alpha");
		legacy.putShort("Width", (short) 2);
		legacy.putShort("Height", (short) 1);
		legacy.putShort("Length", (short) 1);
		legacy.putByteArray("Blocks", new byte[]{1, 41});
		legacy.putByteArray("Data", new byte[]{0, 0});
		try {
			Files.createDirectories(target.getParent());
			NbtIo.writeCompressed(legacy, target.resolveSibling("ai_test_legacy.schematic"));
		} catch (IOException e) {
			throw new AssertionError("could not write the legacy schematic: " + e);
		}
		JsonObject oldFormat = mcp.ok("import_schematic", "{\"file\":\"ai_test_legacy.schematic\"}");
		check(oldFormat.get("blocks").getAsInt() == 2 && oldFormat.toString().contains("gold_block") && oldFormat.toString().contains("stone"), "legacy import: " + oldFormat);
		// a damaged file is a tool error, not a crash
		try {
			CompoundTag broken = new CompoundTag();
			broken.putString("Materials", "Alpha");
			broken.putShort("Width", (short) 2);
			NbtIo.writeCompressed(broken, target.resolveSibling("ai_test_broken.schematic"));
		} catch (IOException e) {
			throw new AssertionError(e);
		}
		McpTestClient.Result broken = mcp.call("import_schematic", "{\"file\":\"ai_test_broken.schematic\"}");
		check(broken.error() && broken.text().contains("could not load"), "broken schematic: " + broken.text());
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
	}

	/**
	 * Two blocks at opposite corners of a wide box make a clipboard with almost no blocks but a huge bounding box; after
	 * scale 3 the .schem export would visit more positions than allowed and must be refused, not run for minutes.
	 */
	private void sparseExport(McpTestClient mcp, JsonArray feet, int by) {
		int startIndex = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		int x0 = feet.get(0).getAsInt() - 40;
		int z0 = feet.get(2).getAsInt() - 40;
		int x1 = x0 + 79;
		int z1 = z0 + 79;
		int y1 = by + 109;
		check(mcp.call("set_blocks", "{\"blocks\":[{\"pos\":[" + x0 + ",5000," + z0 + "],\"block\":\"stone\"}]}").error(),
				"set_blocks above the build height must be refused");
		// a box of only air: Axiom's copy does nothing, the tool says so at once instead of waiting for a clipboard
		long airStart = System.nanoTime();
		McpTestClient.Result airCopy = mcp.call("copy", "{\"target\":{\"box\":" + box(x0, y1 + 2, z0, x0 + 2, y1 + 4, z0 + 2) + "}}");
		check(airCopy.error() && airCopy.text().contains("Nothing to copy"), "copy of air only: " + airCopy.text());
		check(System.nanoTime() - airStart < 10_000_000_000L, "copy of air only must answer quickly, not after the data timeout");
		mcp.ok("set_blocks", "{\"blocks\":[{\"pos\":[" + x0 + "," + by + "," + z0 + "],\"block\":\"gold_block\"},"
				+ "{\"pos\":[" + x1 + "," + y1 + "," + z1 + "],\"block\":\"gold_block\"}],\"update_blocks\":false}");
		mcp.ok("copy", "{\"target\":{\"box\":" + box(x0, by, z0, x1, y1, z1) + "},\"include_air\":false}");
		mcp.ok("transform_clipboard", "{\"scale\":3}");
		McpTestClient.Result refused = mcp.call("export_schematic", "{\"file\":\"ai_test/sparse.schem\",\"overwrite\":true}");
		check(refused.error() && refused.text().contains("bounding box"), "export of a sparse huge clipboard must be refused: " + refused.text());
		mcp.ok("revert_to", "{\"history_index\":" + startIndex + "}");
	}

	private void cleanFiles() {
		Path gameDir = FabricLoader.getInstance().getGameDir();
		for (Path folder : new Path[]{gameDir.resolve("axiommcp/exports/ai_test"), FabricLoader.getInstance().getConfigDir().resolve("axiom/blueprints/Axiom MCP/ai_test")}) {
			if (Files.isDirectory(folder)) {
				try (Stream<Path> walk = Files.walk(folder)) {
					walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
				} catch (IOException ignored) {
					// best effort: the test overwrites its files anyway
				}
			}
		}
		for (String file : new String[]{"ai_test_roundtrip.schem", "ai_test_legacy.schematic", "ai_test_broken.schematic", "ai_test_chest.schem", "ai_test_command.schem"}) {
			gameDir.resolve("schematics").resolve(file).toFile().delete();
		}
	}

	private static int armorStands(net.minecraft.server.MinecraftServer server, net.minecraft.world.phys.AABB area) {
		int n = 0;
		for (net.minecraft.world.entity.Entity entity : server.overworld().getAllEntities()) {
			if (BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath().equals("armor_stand") && entity.getBoundingBox().intersects(area)) {
				n++;
			}
		}
		return n;
	}

	private static int selCount(JsonObject result) {
		return result.getAsJsonObject("selection").get("blocks").getAsInt();
	}

	private int count(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
		int n = 0;
		for (BlockState state : serverStates(x0, y0, z0, x1, y1, z1).values()) {
			if (name(state).equals(block)) {
				n++;
			}
		}
		return n;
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

	private String serverState(BlockPos pos) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(pos).toString());
	}

	private String serverBlock(BlockPos pos) {
		return singleplayer.getServer().computeOnServer(server -> name(server.overworld().getBlockState(pos)));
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
