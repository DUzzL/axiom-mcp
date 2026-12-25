package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.mcp.BuildPrompts;
import io.github.duzzl.axiommcp.mcp.Knowledge;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Knowledge guides and prompts over real HTTP: resources/list, resources/read of the guides, prompts/list and prompts/get, the knowledge part of
 * server_info, and the guides against the live game: every block id of the palettes exists, every Lua preset the
 * guides name exists, and every example script of the Lua guide runs (dry run; the soil-profile script for real).
 */
public class KnowledgeGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP knowledge test");

	/** Presets the guides, prompts and examples name, with the mode they use them in (target box or anchor). */
	private static final Map<String, String> PRESETS_USED = Map.of("Clear Foliage", "per_block", "Grass", "per_block",
			"Flowers", "once", "Leafy Bushes", "once", "Vines", "per_block", "Kelp", "per_block", "Terrain: Plains", "per_block",
			"Heart", "once");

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
			testResources(mcp);
			testPrompts(mcp);
			testServerInfo(mcp);
			testPresetNames(mcp);
			testPaletteBlocks(mcp);
			testLuaGuideScripts(mcp);
			LOGGER.info("KNOWLEDGE OK");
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

	private void testResources(McpTestClient mcp) {
		JsonArray resources = mcp.rpc("resources/list", "{}").getAsJsonArray("resources");
		Set<String> uris = new TreeSet<>();
		resources.forEach(r -> uris.add(r.getAsJsonObject().get("uri").getAsString()));
		check(uris.contains(Knowledge.INDEX_URI), "index missing: " + uris);
		for (Knowledge.Guide guide : Knowledge.GUIDES) {
			check(uris.contains(guide.uri()), "guide missing: " + guide.uri());
		}
		JsonObject content = mcp.rpc("resources/read", "{\"uri\":\"axiommcp://guide/building\"}").getAsJsonArray("contents").get(0)
				.getAsJsonObject();
		check(content.get("mimeType").getAsString().equals("text/markdown"), "mime type: " + content.get("mimeType"));
		String text = content.get("text").getAsString();
		check(text.startsWith("# Building beautiful things"), "building guide text: " + text.substring(0, Math.min(80, text.length())));
		check(text.contains("Verification checklist"), "building guide incomplete");
		String index = mcp.rpc("resources/read", "{\"uri\":\"" + Knowledge.INDEX_URI + "\"}").getAsJsonArray("contents").get(0)
				.getAsJsonObject().get("text").getAsString();
		check(index.contains("axiommcp://guide/tools"), "index: " + index);
	}

	private void testPrompts(McpTestClient mcp) {
		JsonArray prompts = mcp.rpc("prompts/list", "{}").getAsJsonArray("prompts");
		List<String> names = new ArrayList<>();
		prompts.forEach(p -> names.add(p.getAsJsonObject().get("name").getAsString()));
		check(names.equals(BuildPrompts.NAMES), "prompt names: " + names);
		JsonObject result = mcp.rpc("prompts/get", "{\"name\":\"build_structure\",\"arguments\":{\"kind\":\"lighthouse\","
				+ "\"style\":\"nordic\",\"location\":\"10, 70, -4\"}}");
		String text = result.getAsJsonArray("messages").get(0).getAsJsonObject().getAsJsonObject("content").get("text").getAsString();
		check(text.contains("lighthouse") && text.contains("nordic") && text.contains("10, 70, -4"), "arguments not in prompt");
		check(text.contains("`screenshot`") && text.contains("`place_shape`"), "prompt lacks the workflow tools");
		String review = mcp.rpc("prompts/get", "{\"name\":\"review_build\"}").getAsJsonArray("messages").get(0).getAsJsonObject()
				.getAsJsonObject("content").get("text").getAsString();
		check(review.contains("not given"), "review prompt without arguments");
	}

	private void testServerInfo(McpTestClient mcp) {
		JsonObject knowledge = mcp.ok("server_info", "{}").getAsJsonObject("knowledge");
		check(knowledge != null && knowledge.getAsJsonArray("guides").size() == Knowledge.GUIDES.size() + 1, "server_info knowledge: " + knowledge);
	}

	private void testPresetNames(McpTestClient mcp) {
		Map<String, String> modes = new TreeMap<>();
		for (JsonElement preset : mcp.ok("list_lua_presets", "{}").getAsJsonArray("presets")) {
			modes.put(preset.getAsJsonObject().get("name").getAsString(), preset.getAsJsonObject().get("mode").getAsString());
		}
		LOGGER.info("Lua presets: {}", modes);
		for (Map.Entry<String, String> used : PRESETS_USED.entrySet()) {
			check(modes.containsKey(used.getKey()), "the guides use preset '" + used.getKey() + "', but Axiom has " + modes.keySet());
			check(modes.get(used.getKey()).equals(used.getValue()),
					"the guides use preset '" + used.getKey() + "' in " + used.getValue() + " mode, but it is " + modes.get(used.getKey()));
		}
	}

	/** Every block id in the palette lists of the palette guide and in palette=[...] lists of the terrain guide. */
	static Set<String> paletteBlockIds() {
		Set<String> ids = new TreeSet<>();
		Pattern list = Pattern.compile("`([a-z_]+(?: [0-9.]+)?(?:, [a-z_]+(?: [0-9.]+)?)+)`");
		Matcher matcher = list.matcher(Knowledge.text("palettes"));
		while (matcher.find()) {
			for (String item : matcher.group(1).split(", ")) {
				ids.add(item.split(" ")[0]);
			}
		}
		Matcher palettes = Pattern.compile("palette=\\[([^\\]]+)\\]").matcher(Knowledge.text("terrain"));
		while (palettes.find()) {
			for (String item : palettes.group(1).split(",")) {
				String id = item.strip().split(" ")[0];
				if (id.matches("[a-z_]+")) {
					ids.add(id);
				}
			}
		}
		return ids;
	}

	private void testPaletteBlocks(McpTestClient mcp) {
		List<String> ids = new ArrayList<>(paletteBlockIds());
		check(ids.size() > 80, "found only " + ids.size() + " palette blocks; is the parser broken?");
		List<String> unknown = new ArrayList<>();
		for (int i = 0; i < ids.size(); i += 16) {
			List<String> batch = ids.subList(i, Math.min(ids.size(), i + 16));
			McpTestClient.Result result = mcp.call("block_info", "{\"blocks\":" + jsonList(batch) + "}");
			if (result.error()) {
				for (String id : batch) {
					if (mcp.call("block_info", "{\"blocks\":[\"" + id + "\"]}").error()) {
						unknown.add(id);
					}
				}
			}
		}
		check(unknown.isEmpty(), "the guides use unknown blocks: " + unknown);
		LOGGER.info("All {} palette blocks of the guides exist", ids.size());
	}

	private record Script(String title, boolean once, String source) {
	}

	static List<Script> luaGuideScripts() {
		List<Script> scripts = new ArrayList<>();
		Matcher matcher = Pattern.compile("### (6\\.\\d+ [^\\n]*?)\\((per_block|once)\\)\\n.*?```lua\\n(.*?)```", Pattern.DOTALL)
				.matcher(Knowledge.text("lua"));
		while (matcher.find()) {
			scripts.add(new Script(matcher.group(1).strip(), matcher.group(2).equals("once"), matcher.group(3)));
		}
		return scripts;
	}

	private void testLuaGuideScripts(McpTestClient mcp) {
		JsonObject ctx = mcp.ok("get_context", "{}");
		JsonArray feet = ctx.getAsJsonArray("block_position");
		int px = feet.get(0).getAsInt();
		int py = feet.get(1).getAsInt();
		int pz = feet.get(2).getAsInt();
		int base = mcp.ok("server_info", "{}").get("history_index").getAsInt();
		// a stone mound in the air, with stone bricks on one side, as material for the per_block scripts
		int ox = px + 6;
		int oz = pz + 6;
		int by = Math.max(py + 30, 140);
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 10, by + 3, oz + 10) + "},\"palette\":\"stone\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox, by + 3, oz + 10) + "},\"palette\":\"stone_bricks\",\"update_blocks\":false}");

		List<Script> scripts = luaGuideScripts();
		check(scripts.size() >= 13, "found only " + scripts.size() + " scripts in the Lua guide");
		for (Script script : scripts) {
			String placement = script.once()
					? "\"mode\":\"once\",\"anchor\":" + point(px, py, pz) + ",\"args\":{\"radius\":12}"
					: "\"mode\":\"per_block\",\"target\":{\"box\":" + box(ox - 1, by - 1, oz - 1, ox + 11, by + 5, oz + 11) + "}";
			McpTestClient.Result result = mcp.call("run_lua", "{" + placement + ",\"dry_run\":true,\"max_seconds\":15,\"script\":"
					+ quote(script.source()) + "}");
			check(!result.error(), "Lua guide script '" + script.title() + "' failed: " + result.text());
			LOGGER.info("Lua guide script '{}' ran: {}", script.title(), result.text().length() > 300 ? result.text().substring(0, 300) : result.text());
		}

		// the preset calls as the guides describe them: Grass over a box masked to the air above grass, Flowers at an anchor
		JsonObject grass = mcp.ok("run_lua", "{\"preset\":\"Grass\",\"target\":{\"box\":" + box(px - 8, py, pz - 8, px + 8, py + 1, pz + 8)
				+ "},\"mask\":\"block=air & below=grass_block\",\"dry_run\":true}");
		LOGGER.info("Grass preset over a masked box: {}", grass);
		check(grass.get("would_change_blocks").getAsInt() > 0, "Grass preset over a masked box placed nothing: " + grass);
		JsonObject flowersAir = mcp.ok("run_lua", "{\"preset\":\"Flowers\",\"anchor\":" + point(px, py, pz) + ",\"dry_run\":true}");
		JsonObject flowersGround = mcp.ok("run_lua", "{\"preset\":\"Flowers\",\"anchor\":" + point(px, py - 1, pz) + ",\"dry_run\":true}");
		LOGGER.info("Flowers preset at the air above the ground: {}; at the ground block: {}", flowersAir, flowersGround);
		check(flowersAir.get("would_change_blocks").getAsInt() > 0, "Flowers preset at an anchor above the ground placed nothing: "
				+ flowersAir);

		// the soil-profile example for real: grass on the flat top, soil below, the steep edge stays rock
		Script soil = scripts.stream().filter(s -> s.title().startsWith("6.1 ")).findFirst().orElseThrow();
		mcp.ok("run_lua", "{\"mode\":\"per_block\",\"target\":{\"box\":" + box(ox, by, oz, ox + 10, by + 3, oz + 10) + "},"
				+ "\"update_blocks\":false,\"script\":" + quote(soil.source()) + "}");
		check(serverBlock(ox + 5, by + 3, oz + 5).equals("grass_block"), "soil script top: " + serverBlock(ox + 5, by + 3, oz + 5));
		String below = serverBlock(ox + 5, by + 2, oz + 5);
		check(below.equals("dirt") || below.equals("coarse_dirt"), "soil script below the top: " + below);
		testTerrainRecipes(mcp, scripts, px - 30, by, pz - 30);
		mcp.ok("revert_to", "{\"history_index\":" + base + "}");
		check(serverBlock(ox + 5, by + 3, oz + 5).equals("air"), "revert left blocks behind");
	}

	/**
	 * The terrain recipes of the Lua guide on a prepared grass terrace (a 1-block step at x = ox + 6): the step script
	 * places stairs that climb towards the step, the ground path covers both levels, the tree places a crown.
	 */
	private void testTerrainRecipes(McpTestClient mcp, List<Script> scripts, int ox, int by, int oz) {
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox, by, oz, ox + 11, by, oz + 11) + "},\"palette\":\"grass_block\",\"update_blocks\":false}");
		mcp.ok("fill", "{\"target\":{\"box\":" + box(ox + 6, by + 1, oz, ox + 11, by + 1, oz + 11)
				+ "},\"palette\":\"grass_block\",\"update_blocks\":false}");
		Script steps = scripts.stream().filter(s -> s.title().startsWith("6.12 ")).findFirst().orElseThrow();
		Script path = scripts.stream().filter(s -> s.title().startsWith("6.13 ")).findFirst().orElseThrow();
		Script tree = scripts.stream().filter(s -> s.title().startsWith("6.14 ")).findFirst().orElseThrow();

		JsonObject stepRun = mcp.ok("run_lua", "{\"mode\":\"per_block\",\"target\":{\"box\":" + box(ox, by + 1, oz, ox + 11, by + 2, oz + 11)
				+ "},\"mask\":\"block=air & below=[grass_block,dirt,stone]\",\"update_blocks\":false,\"script\":" + quote(steps.source()) + "}");
		LOGGER.info("Terrace step script: {}", stepRun);
		int climbing = 0;
		for (int z = oz; z <= oz + 11; z++) {
			String state = serverState(ox + 5, by + 1, z);
			if (state.contains("mossy_cobblestone_stairs") && state.contains("facing=east")) {
				climbing++;
			}
		}
		check(climbing >= 6, "the step script should place stairs climbing east along the step, found " + climbing + ": " + stepRun);
		check(serverBlock(ox + 2, by + 1, oz + 5).equals("air") && serverBlock(ox + 8, by + 2, oz + 5).equals("air"),
				"the step script must leave flat ground alone");

		JsonObject pathRun = mcp.ok("run_lua", "{\"mode\":\"once\",\"anchor\":" + point(ox, by + 1, oz + 5) + ",\"args\":{\"points\":[["
				+ (ox + 1) + "," + (oz + 5) + "],[" + (ox + 10) + "," + (oz + 5) + "]],\"width\":3},\"dry_run\":true,\"script\":"
				+ quote(path.source()) + "}");
		LOGGER.info("Ground path script: {}", pathRun);
		JsonArray pathMin = pathRun.getAsJsonObject("bounds").getAsJsonArray("min");
		JsonArray pathMax = pathRun.getAsJsonObject("bounds").getAsJsonArray("max");
		check(pathRun.get("would_change_blocks").getAsInt() >= 15 && pathMin.get(1).getAsInt() == by && pathMax.get(1).getAsInt() == by + 1,
				"the path should lie on both terrace levels: " + pathRun);

		JsonObject treeRun = mcp.ok("run_lua", "{\"mode\":\"once\",\"anchor\":" + point(ox + 2, by + 1, oz + 3)
				+ ",\"args\":{\"seed\":3},\"dry_run\":true,\"script\":" + quote(tree.source()) + "}");
		LOGGER.info("Branching tree script: {}", treeRun);
		check(treeRun.get("would_change_blocks").getAsInt() >= 60, "the tree script placed too little: " + treeRun);
	}

	private static String jsonList(List<String> items) {
		StringBuilder json = new StringBuilder("[");
		for (int i = 0; i < items.size(); i++) {
			json.append(i == 0 ? "" : ",").append('"').append(items.get(i)).append('"');
		}
		return json.append(']').toString();
	}

	private static String quote(String text) {
		return new com.google.gson.JsonPrimitive(text).toString();
	}

	private static String point(int x, int y, int z) {
		return "[" + x + "," + y + "," + z + "]";
	}

	private static String box(int x0, int y0, int z0, int x1, int y1, int z1) {
		return "{\"min\":" + point(x0, y0, z0) + ",\"max\":" + point(x1, y1, z1) + "}";
	}

	private String serverState(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(new BlockPos(x, y, z)).toString());
	}

	private String serverBlock(int x, int y, int z) {
		return singleplayer.getServer().computeOnServer(server ->
				BuiltInRegistries.BLOCK.getKey(server.overworld().getBlockState(new BlockPos(x, y, z)).getBlock()).getPath());
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
