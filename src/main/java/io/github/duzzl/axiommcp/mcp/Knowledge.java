package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The building guides shipped in {@code assets/axiommcp/knowledge/}, exposed as MCP resources
 * {@code axiommcp://guide/<name>} (text/markdown), plus a short index resource that lists them.
 */
public final class Knowledge {
	public static final String URI_PREFIX = "axiommcp://guide/";
	public static final String INDEX_URI = URI_PREFIX + "index";
	static final String RESOURCE_FOLDER = "/assets/axiommcp/knowledge/";
	static final String MIME_TYPE = "text/markdown";

	/** One guide: its resource name (file name without .md), title and what it is for. */
	public record Guide(String name, String title, String description) {
		public String uri() {
			return URI_PREFIX + name;
		}
	}

	/** In the order a model should read them: building and tools first. */
	public static final List<Guide> GUIDES = List.of(
			new Guide("building", "Building guide",
					"Read first. How to make builds look good: the workflow (look, plan, block out, sculpt, smooth, roughen, "
							+ "paint, detail, scatter, review), scale and proportions, composition, depth on walls, natural terrain "
							+ "rules, architecture styles, a verification checklist and how to change existing builds safely."),
			new Guide("tools", "Tool guide",
					"Read second. Every tool in one line each: which tool for which job, shared concepts (targets, palettes, "
							+ "edit options, jobs), typical call sequences and common mistakes."),
			new Guide("terrain", "Terrain recipes",
					"Step-by-step recipes with real tool calls: mountains, cliffs and coasts, rivers and lakes, islands, "
							+ "canyons, snowy peaks, forests, roads, caves, meadows, dunes."),
			new Guide("masks", "Mask expressions",
					"Reference of Axiom's mask language used by the mask option: block, above, below, adjacent, neighbor, "
							+ "near, biome, x/y/z, angle, sky, surface, offset, with 30+ examples."),
			new Guide("palettes", "Palettes and gradient ramps",
					"Curated block mixes (stone, sand, snow, forest floor, timber, brick, modern ...) and dark-to-light ramps "
							+ "for paint_gradient and autoshade."),
			new Guide("lua", "Lua scripting",
					"run_lua reference: per_block and once modes, the API (getBlock, setBlock, noise, block properties), "
							+ "limits and example scripts (layering, strata, flowers, stairs, domes, vines, trees)."));

	private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

	private Knowledge() {
	}

	public static void register(McpRegistry registry) {
		registry.resource(new Resource(INDEX_URI, "guide/index", "Guide index",
				"List of the Axiom MCP building guides with what each covers. Start here if unsure.", MIME_TYPE, Knowledge::indexText));
		for (Guide guide : GUIDES) {
			registry.resource(new Resource(guide.uri(), "guide/" + guide.name(), guide.title(), guide.description(), MIME_TYPE,
					() -> text(guide.name())));
		}
	}

	/** The markdown of a guide, loaded once from the mod jar. */
	public static String text(String name) {
		return CACHE.computeIfAbsent(name, Knowledge::load);
	}

	private static String load(String name) {
		String path = RESOURCE_FOLDER + name + ".md";
		try (InputStream in = Knowledge.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Guide missing from the mod jar: " + path);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException("Reading guide " + path + " failed", e);
		}
	}

	static String indexText() {
		StringBuilder text = new StringBuilder("# Axiom MCP guides\n\n"
				+ "Read the building guide and the tool guide before your first build; open the others when a step needs "
				+ "them. Each is an MCP resource (resources/read with the URI).\n\n");
		for (Guide guide : GUIDES) {
			text.append("- ").append(guide.uri()).append(" - **").append(guide.title()).append("**: ")
					.append(guide.description()).append('\n');
		}
		text.append("\nPrompts with complete workflows: ");
		text.append(String.join(", ", BuildPrompts.NAMES)).append(" (prompts/get).\n");
		return text.toString();
	}

	/** For server_info: the guide URIs and prompt names, so a client without resource support still learns of them. */
	static JsonObject serverInfoJson() {
		JsonObject json = new JsonObject();
		JsonArray guides = new JsonArray();
		guides.add(INDEX_URI);
		GUIDES.forEach(guide -> guides.add(guide.uri()));
		json.add("guides", guides);
		JsonArray prompts = new JsonArray();
		BuildPrompts.NAMES.forEach(prompts::add);
		json.add("prompts", prompts);
		json.addProperty("hint", "Read axiommcp://guide/building and axiommcp://guide/tools (resources/read) before building.");
		return json;
	}
}
