package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.mcpcore.CoreTools;
import io.github.duzzl.mcpcore.McpDispatcher;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.tools.SchemaValidator;
import io.github.duzzl.mcpcore.tools.Tool;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guides, prompts and examples against the real tool registry: every resource and prompt is served, and every tool
 * name and argument the documents mention exists.
 */
class KnowledgeTest {
	private static McpService service;
	private static McpDispatcher dispatcher;

	@BeforeAll
	static void setUp() {
		AxiomMcpConfig config = new AxiomMcpConfig();
		service = new McpService(config, 0, Map.of("axiommcp", "test"));
		AllTools.register(service.registry(), service.jobs(), config);
		dispatcher = new McpDispatcher(service.registry(), new McpDispatcher.ServerInfo("axiom-mcp", "Axiom MCP", "test",
				McpService.INSTRUCTIONS));
	}

	@AfterAll
	static void tearDown() {
		service.close();
	}

	private static McpRegistry registry() {
		return service.registry();
	}

	private static JsonObject rpc(String method, String paramsJson) {
		McpDispatcher.Response response = dispatcher.handle(name -> "mcp-protocol-version".equalsIgnoreCase(name) ? "2025-06-18" : null,
				"{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + paramsJson + "}");
		JsonObject envelope = response.body();
		assertFalse(envelope.has("error"), method + " failed: " + envelope);
		return envelope.getAsJsonObject("result");
	}

	private static Set<String> toolNames() {
		Set<String> names = new TreeSet<>();
		registry().tools().forEach(tool -> names.add(tool.name()));
		return names;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Resources

	@Test
	void everyGuideIsAResource() {
		JsonArray resources = rpc("resources/list", "{}").getAsJsonArray("resources");
		Set<String> uris = new LinkedHashSet<>();
		for (JsonElement element : resources) {
			JsonObject resource = element.getAsJsonObject();
			uris.add(resource.get("uri").getAsString());
			if (resource.get("uri").getAsString().startsWith(Knowledge.URI_PREFIX)) {
				assertEquals("text/markdown", resource.get("mimeType").getAsString());
				assertTrue(resource.get("description").getAsString().length() > 40, resource.toString());
			}
		}
		for (String name : List.of("index", "building", "tools", "terrain", "masks", "palettes", "lua")) {
			assertTrue(uris.contains("axiommcp://guide/" + name), "missing guide " + name + " in " + uris);
		}
		assertTrue(uris.contains("axiommcp://jobs"));
	}

	@Test
	void guidesAreReadable() {
		for (Knowledge.Guide guide : Knowledge.GUIDES) {
			JsonObject content = rpc("resources/read", "{\"uri\":\"" + guide.uri() + "\"}").getAsJsonArray("contents").get(0).getAsJsonObject();
			assertEquals(guide.uri(), content.get("uri").getAsString());
			assertEquals("text/markdown", content.get("mimeType").getAsString());
			String text = content.get("text").getAsString();
			assertTrue(text.startsWith("# "), guide.name() + " should start with a heading");
			assertTrue(text.length() > 3000, guide.name() + " is suspiciously short");
			assertFalse(text.contains("�"), guide.name() + " has broken characters (UTF-8)");
		}
		String index = rpc("resources/read", "{\"uri\":\"" + Knowledge.INDEX_URI + "\"}").getAsJsonArray("contents").get(0)
				.getAsJsonObject().get("text").getAsString();
		for (Knowledge.Guide guide : Knowledge.GUIDES) {
			assertTrue(index.contains(guide.uri()), "index should list " + guide.uri());
		}
		for (String prompt : BuildPrompts.NAMES) {
			assertTrue(index.contains(prompt), "index should name prompt " + prompt);
		}
	}

	@Test
	void instructionsAndServerInfoPointToTheGuides() {
		assertTrue(McpService.INSTRUCTIONS.contains("axiommcp://guide/building"));
		assertTrue(McpService.INSTRUCTIONS.contains("axiommcp://guide/tools"));
		JsonObject info = Knowledge.serverInfoJson();
		assertTrue(info.getAsJsonArray("guides").toString().contains("axiommcp://guide/building"));
		assertEquals(5, info.getAsJsonArray("prompts").size());
		JsonObject initialize = rpc("initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},"
				+ "\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}");
		assertTrue(initialize.get("instructions").getAsString().contains("axiommcp://guide/building"));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Prompts

	@Test
	void promptsAreListedWithOptionalArguments() {
		JsonArray prompts = rpc("prompts/list", "{}").getAsJsonArray("prompts");
		List<String> names = new ArrayList<>();
		for (JsonElement element : prompts) {
			JsonObject prompt = element.getAsJsonObject();
			names.add(prompt.get("name").getAsString());
			assertTrue(prompt.getAsJsonArray("arguments").size() >= 3, prompt.toString());
			for (JsonElement argument : prompt.getAsJsonArray("arguments")) {
				assertFalse(argument.getAsJsonObject().get("required").getAsBoolean(), "prompt arguments are optional: " + argument);
			}
		}
		assertEquals(BuildPrompts.NAMES, names);
	}

	private static String promptText(String name, String argumentsJson) {
		JsonObject result = rpc("prompts/get", "{\"name\":\"" + name + "\",\"arguments\":" + argumentsJson + "}");
		JsonObject message = result.getAsJsonArray("messages").get(0).getAsJsonObject();
		assertEquals("user", message.get("role").getAsString());
		return message.getAsJsonObject("content").get("text").getAsString();
	}

	@Test
	void promptsRenderWithAndWithoutArguments() {
		for (String name : BuildPrompts.NAMES) {
			String bare = promptText(name, "{}");
			assertTrue(bare.contains("not given"), name + " should tell the model to decide missing arguments");
			assertTrue(bare.contains("`screenshot`"), name + " must make the model look at its work");
			assertTrue(bare.contains("`revert_to`"), name + " should name the restore point");
			assertTrue(bare.contains("axiommcp://guide/building"), name + " should point to the building guide");
			assertTrue(bare.length() > 2500, name + " is too thin to be a workflow");
		}
		String terraform = promptText(BuildPrompts.TERRAFORM, "{\"request\":\"a volcano island\",\"center\":\"100, 200\","
				+ "\"size\":\"150\",\"theme\":\"volcanic\",\"water\":\"lava lake\"}");
		assertTrue(terraform.contains("a volcano island") && terraform.contains("100, 200") && terraform.contains("volcanic")
				&& terraform.contains("lava lake") && terraform.contains("150"), terraform);
		String build = promptText(BuildPrompts.BUILD, "{\"kind\":\"windmill\",\"style\":\"rustic\",\"location\":\"5, 70, -3\",\"size\":\"small\"}");
		assertTrue(build.contains("windmill") && build.contains("rustic") && build.contains("5, 70, -3"), build);
		String decorate = promptText(BuildPrompts.DECORATE, "{\"area\":\"0, 0, 64, 64\",\"density\":\"dense\",\"theme\":\"autumn\"}");
		assertTrue(decorate.contains("0, 0, 64, 64") && decorate.contains("dense") && decorate.contains("autumn"), decorate);
		String review = promptText(BuildPrompts.REVIEW, "{\"focus\":\"roof\",\"intent\":\"a cosy cottage\"}");
		assertTrue(review.contains("roof") && review.contains("a cosy cottage"), review);
		// blank values count as missing, long values are cut
		assertTrue(promptText(BuildPrompts.BUILD, "{\"kind\":\"   \"}").contains("Kind: not given"));
		String longText = "x".repeat(BuildPrompts.MAX_ARGUMENT_LENGTH + 500);
		assertFalse(promptText(BuildPrompts.REVIEW, "{\"intent\":\"" + longText + "\"}").contains(longText));
	}

	@Test
	void promptsNameOnlyRealTools() {
		Set<String> tools = toolNames();
		for (String name : BuildPrompts.NAMES) {
			String text = promptText(name, "{}");
			Matcher matcher = Pattern.compile("`([^`]+)`").matcher(text);
			int count = 0;
			while (matcher.find()) {
				assertTrue(tools.contains(matcher.group(1)), name + " names an unknown tool: " + matcher.group(1));
				count++;
			}
			assertTrue(count >= 12, name + " should walk through the real tools, found " + count);
		}
		assertEquals(-32602, errorCode("prompts/get", "{\"name\":\"no_such_prompt\"}"));
	}

	private static int errorCode(String method, String paramsJson) {
		McpDispatcher.Response response = dispatcher.handle(name -> "mcp-protocol-version".equalsIgnoreCase(name) ? "2025-06-18" : null,
				"{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + paramsJson + "}");
		return response.body().getAsJsonObject("error").get("code").getAsInt();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Guides against the tool schemas

	/** Tool names at the start of the per-tool bullets of tools.md ("- `a`, `b` — ..."). */
	static Set<String> toolsGuideBulletNames(String text) {
		Set<String> names = new TreeSet<>();
		Pattern bullet = Pattern.compile("^- ((?:`[a-z_0-9]+`(?:, | / | and )?)+)(?: \\(R\\))? —", Pattern.MULTILINE);
		Matcher matcher = bullet.matcher(text);
		while (matcher.find()) {
			Matcher name = Pattern.compile("`([a-z_0-9]+)`").matcher(matcher.group(1));
			while (name.find()) {
				names.add(name.group(1));
			}
		}
		return names;
	}

	@Test
	void toolsGuideCoversExactlyTheRegisteredTools() {
		Set<String> documented = toolsGuideBulletNames(Knowledge.text("tools"));
		Set<String> registered = toolNames();
		Set<String> missing = new TreeSet<>(registered);
		missing.removeAll(documented);
		Set<String> unknown = new TreeSet<>(documented);
		unknown.removeAll(registered);
		assertEquals(Set.of(), missing, "tools without a bullet in tools.md");
		assertEquals(Set.of(), unknown, "tools.md bullets for tools that do not exist");
		// the quick chooser table may only name real tools too
		Matcher matcher = Pattern.compile("\\| (`[^|]+`)(?: \\([^|]*\\))? \\|").matcher(Knowledge.text("tools"));
		while (matcher.find()) {
			Matcher name = Pattern.compile("`([a-z_0-9]+)`").matcher(matcher.group(1));
			while (name.find()) {
				assertTrue(registered.contains(name.group(1)), "chooser names unknown tool " + name.group(1));
			}
		}
	}

	/** The argument text outside any [], {} or () nesting, so only top-level argument names are checked. */
	static String topLevel(String args) {
		StringBuilder out = new StringBuilder();
		int depth = 0;
		for (char c : args.toCharArray()) {
			if (c == '[' || c == '{' || c == '(') {
				depth++;
			} else if (c == ']' || c == '}' || c == ')') {
				depth = Math.max(0, depth - 1);
			} else if (depth == 0) {
				out.append(c);
			}
		}
		return out.toString();
	}

	/**
	 * Finds calls written as {@code `tool(key=value, ...)`} in a document and returns the problems: argument names that
	 * are not top-level parameters of a registered tool. Spans whose name is not a tool (Lua and mask functions) are
	 * ignored; nested values ({@code target={...}}, lists) are not checked.
	 */
	static List<String> callProblems(String document, String text) {
		List<String> problems = new ArrayList<>();
		Matcher span = Pattern.compile("`([a-z_0-9]+)\\(([^`]*)\\)`", Pattern.DOTALL).matcher(text);
		Pattern key = Pattern.compile("(?<![\\w.<>!=\"])([a-z_][a-z0-9_]*)\\s*[=≈](?!=)");
		while (span.find()) {
			Tool tool = registry().tool(span.group(1)).orElse(null);
			if (tool == null) {
				continue;
			}
			Set<String> allowed = tool.inputSchema().getAsJsonObject("properties").keySet();
			// quoted strings are values (masks, scripts), not argument names
			String args = topLevel(span.group(2).replaceAll("\"[^\"]*\"", "\"\""));
			Matcher keys = key.matcher(args);
			while (keys.find()) {
				if (!allowed.contains(keys.group(1))) {
					problems.add(document + ": " + tool.name() + "(" + keys.group(1) + "=...) is not a parameter of " + tool.name());
				}
			}
		}
		return problems;
	}

	@Test
	void guideCallsUseRealParameters() {
		List<String> problems = new ArrayList<>();
		for (Knowledge.Guide guide : Knowledge.GUIDES) {
			problems.addAll(callProblems(guide.name(), Knowledge.text(guide.name())));
		}
		assertEquals(List.of(), problems);
	}

	@Test
	void callCheckerFindsMistakes() {
		assertEquals(1, callProblems("t", "`fill(target=box, block=stone, mask=\"block=stone\")`").size());
		assertEquals(0, callProblems("t", "`fill(target=box, palette=stone, mask=\"block = stone & angle>=60\")`").size());
		assertEquals(0, callProblems("t", "`getBlock(x=1)`").size());
		assertEquals(0, callProblems("t", "`sculpt(target={stroke: {points=[A, B], brush={radius=6}}}, strength=0.5)`").size());
		assertEquals(1, callProblems("t", "`weld(block=stone, strength=2)`").size());
	}

	/**
	 * Call notation {@code `snake_name(...)`} is only used for tools (Lua and mask functions are camelCase or a single
	 * word), so every such name must be a registered tool; so must backticked words with a tool-only prefix.
	 */
	@Test
	void guidesNameNoMissingTools() {
		Set<String> tools = toolNames();
		Pattern call = Pattern.compile("`([a-z0-9]+_[a-z0-9_]+)\\(");
		Pattern prefixed = Pattern.compile("`((?:list|get|run|draw|find|paint|remove|clear|save|load|spawn|import|export|make|revert)_[a-z_]+)`");
		List<String> problems = new ArrayList<>();
		for (Knowledge.Guide guide : Knowledge.GUIDES) {
			String text = Knowledge.text(guide.name());
			for (Pattern pattern : List.of(call, prefixed)) {
				Matcher matcher = pattern.matcher(text);
				while (matcher.find()) {
					if (!tools.contains(matcher.group(1))) {
						problems.add(guide.name() + ": " + matcher.group(1));
					}
				}
			}
		}
		assertEquals(List.of(), problems, "guides name tools that do not exist");
	}

	// ---------------------------------------------------------------------------------------------------------------
	// docs/examples.md

	@Test
	void examplesValidateAgainstTheSchemas() throws IOException {
		Path file = Path.of("docs", "examples.md");
		assertTrue(Files.exists(file), "docs/examples.md missing (working directory " + Path.of("").toAbsolutePath() + ")");
		String text = Files.readString(file, StandardCharsets.UTF_8);
		Matcher block = Pattern.compile("```json\\n(.*?)```", Pattern.DOTALL).matcher(text);
		int calls = 0;
		Set<String> used = new TreeSet<>();
		while (block.find()) {
			JsonObject call = JsonParser.parseString(block.group(1)).getAsJsonObject();
			String name = call.get("tool").getAsString();
			Tool tool = registry().tool(name).orElseThrow(() -> new AssertionError("examples.md calls unknown tool " + name));
			JsonObject arguments = call.has("arguments") ? call.getAsJsonObject("arguments") : new JsonObject();
			List<String> errors = SchemaValidator.validate(tool.inputSchema(), arguments);
			assertEquals(List.of(), errors, "examples.md call " + calls + " (" + name + ") " + arguments);
			calls++;
			used.add(name.toLowerCase(Locale.ROOT));
		}
		assertTrue(calls >= 30, "expected the worked examples to have at least 30 calls, found " + calls);
		assertTrue(used.size() >= 20, "examples should show many tools, used " + used);
	}
}
