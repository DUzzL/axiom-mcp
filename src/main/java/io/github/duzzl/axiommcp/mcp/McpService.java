package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.config.ConfigManager;
import io.github.duzzl.mcpcore.CoreTools;
import io.github.duzzl.mcpcore.McpDispatcher;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.ProtocolVersions;
import io.github.duzzl.mcpcore.http.McpHttpServer;
import io.github.duzzl.mcpcore.jobs.JobManager;

import java.io.IOException;
import java.util.Map;

/**
 * Owns the job manager, the registry and the HTTP server for the lifetime of the client.
 */
public final class McpService implements AutoCloseable {
	static final String INSTRUCTIONS = """
			Axiom MCP lets you build and terraform in the user's singleplayer Minecraft world with the Axiom building mod. \
			Before your first build, read the guides axiommcp://guide/building and axiommcp://guide/tools \
			(resources/read; axiommcp://guide/index lists all, including terrain, masks, palettes and lua). The prompts \
			terraform_landscape, build_structure, decorate_area and review_build give complete workflows. \
			Start with server_info (readiness, limits) and get_context (player position, history_index). Look before \
			and after you build: get_heightmap, top_down_map, analyze_blocks, screenshot (pass wait_seconds). Work large \
			to small: shapes and terrain brushes, then paint with noise and gradients, then details and scatter. Every \
			edit is one undoable Axiom history entry (undo, revert_to; dry_run previews counts); block updates and fluid \
			flow after an edit, annotations and saved files are not part of the history. Edits only work in \
			loaded chunks near the player and not while the game is paused (readiness tells the user what to do).
			""" + Conventions.TEXT;
	private static final CoreTools.Texts TEXTS = new CoreTools.Texts("axiommcp",
			"Returns Axiom MCP's version, the Minecraft, Axiom and Fabric Loader versions, the server endpoint, the "
					+ "conventions all tools share (coordinates, block states) and warnings, e.g. about an unsupported Axiom "
					+ "version. Call this first.", "", "");
	private static final String SPLIT_HINT = "Split the call into smaller ones, e.g. set_blocks in batches.";

	private final JobManager jobs;
	private final McpRegistry registry = new McpRegistry();
	private final McpHttpServer server;

	/**
	 * @param versions component name to version, e.g. "axiommcp", "minecraft", "axiom", "fabricloader"
	 */
	public McpService(AxiomMcpConfig config, int port, Map<String, String> versions) {
		this(config, port, versions, java.util.List::of);
	}

	/** @param warnings things the user should know before working, e.g. an unsupported Axiom version */
	public McpService(AxiomMcpConfig config, int port, Map<String, String> versions, java.util.function.Supplier<java.util.List<String>> warnings) {
		this(config, port, versions, warnings, JsonObject::new);
	}

	/**
	 * @param status live state merged into server_info (readiness, history position); must not throw and must answer
	 *               quickly even when the game is busy
	 */
	public McpService(AxiomMcpConfig config, int port, Map<String, String> versions, java.util.function.Supplier<java.util.List<String>> warnings,
					  java.util.function.Supplier<JsonObject> status) {
		this.jobs = new JobManager("Axiom MCP", config.jobs.maxActiveJobs, config.jobs.keepFinishedJobs);
		McpDispatcher.ServerInfo info = new McpDispatcher.ServerInfo("axiom-mcp", "Axiom MCP",
				versions.getOrDefault("axiommcp", "unknown"), INSTRUCTIONS);
		this.server = new McpHttpServer(new McpHttpServer.Options("Axiom MCP", port, config.server.allowedOrigins, config.server.maxRequestBytes,
				ConfigManager.FILE_NAME, SPLIT_HINT), new McpDispatcher(registry, info, config.server.structuredContent));
		Knowledge.register(registry);
		BuildPrompts.register(registry);
		CoreTools.register(registry, jobs, TEXTS, () -> {
			JsonObject json = new JsonObject();
			versions.forEach((name, version) -> json.addProperty(name + "_version", version));
			JsonArray protocols = new JsonArray();
			ProtocolVersions.all().forEach(protocols::add);
			json.add("mcp_protocol_versions", protocols);
			json.addProperty("endpoint", server.endpointUrl());
			json.addProperty("tool_profile", config.server.toolProfile);
			json.addProperty("conventions", Conventions.TEXT);
			json.add("knowledge", Knowledge.serverInfoJson());
			status.get().entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
			JsonObject limits = new JsonObject();
			limits.addProperty("max_blocks_per_edit", config.limits.maxBlocksPerEdit);
			limits.addProperty("max_read_volume", config.limits.maxReadVolume);
			JsonArray maxShot = new JsonArray();
			maxShot.add(config.limits.maxScreenshotSize[0]);
			maxShot.add(config.limits.maxScreenshotSize[1]);
			limits.add("max_screenshot_size", maxShot);
			limits.addProperty("max_lua_seconds", config.limits.maxLuaSeconds);
			limits.addProperty("max_lua_instructions", config.limits.maxLuaInstructions);
			limits.addProperty("max_request_bytes", config.server.maxRequestBytes);
			json.add("limits", limits);
			// Tool descriptions and errors name the limits by their config names (axiommcp.json).
			json.addProperty("limits_names", "Tool descriptions use the config names: limits.maxBlocksPerEdit = max_blocks_per_edit, "
					+ "limits.maxReadVolume = max_read_volume, limits.maxScreenshotSize = max_screenshot_size, "
					+ "limits.maxLuaSeconds = max_lua_seconds, limits.maxLuaInstructions = max_lua_instructions, "
					+ "server.maxRequestBytes = max_request_bytes (the largest request body; split bigger block lists).");
			java.util.List<String> current = warnings.get();
			if (!current.isEmpty()) {
				JsonArray list = new JsonArray();
				current.forEach(list::add);
				json.add("warnings", list);
			}
			return json;
		}, config.server.fullProfile());
	}

	public McpRegistry registry() {
		return registry;
	}

	public JobManager jobs() {
		return jobs;
	}

	public void start() throws IOException {
		server.start();
	}

	public String endpointUrl() {
		return server.endpointUrl();
	}

	@Override
	public void close() {
		server.stop();
		jobs.close();
	}
}
