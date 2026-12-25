package io.github.duzzl.axiommcp;

import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.config.ConfigManager;
import io.github.duzzl.axiommcp.integration.AxiomBridge;
import io.github.duzzl.axiommcp.mcp.AllTools;
import io.github.duzzl.axiommcp.mcp.McpService;
import io.github.duzzl.mcpcore.jobs.Job;
import io.github.duzzl.mcpcore.text.PathScrubber;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client entrypoint. Axiom MCP is client-only because Axiom is client-only.
 *
 * <p>Axiom itself must never be touched from here: Fabric does not order client entrypoints between mods, so
 * Axiom's own initialization may not have run yet. Axiom is only reached lazily from tool calls, through
 * {@code integration/}.
 */
public final class AxiomMcpClient implements ClientModInitializer {
	public static final String MOD_ID = "axiommcp";
	public static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP");

	private static AxiomMcpConfig config;
	private static McpService service;

	@Override
	public void onInitializeClient() {
		// Error texts for the model never show the game directory.
		PathScrubber.hide(FabricLoader.getInstance().getGameDir(), "<game dir>");
		ConfigManager manager = new ConfigManager(FabricLoader.getInstance().getConfigDir().resolve(ConfigManager.FILE_NAME));
		config = manager.loadOrCreate();
		int port = ConfigManager.portOverride(System.getenv(ConfigManager.PORT_ENV), config.server.port);
		LOGGER.info("Axiom MCP loaded (port: {}, tool profile: {})", port, config.server.toolProfile);

		// Never crash the game because of the MCP server: log and continue without it.
		try {
			service = new McpService(config, port, versions(), java.util.List::of, AxiomMcpClient::status);
			AllTools.register(service.registry(), service.jobs(), config);
			service.start();
			LOGGER.info("MCP server listening on {}", service.endpointUrl());
		} catch (IOException e) {
			LOGGER.error("MCP server disabled: could not listen on 127.0.0.1:{} ({}). If another program or a second "
					+ "game uses the port, change server.port in config/{} and restart.", port, e.getMessage(), ConfigManager.FILE_NAME);
			shutdown();
		} catch (RuntimeException | LinkageError e) {
			LOGGER.error("MCP server disabled: failed to start", e);
			shutdown();
		}
		if (service != null && config.game.keepRunningUnfocused) {
			// A paused singleplayer world stops ticking and Axiom cannot finish edits; the AI usually works while the
			// game window is in the background. Kept in memory only (written if the user saves options here).
			ClientTickEvents.END_CLIENT_TICK.register(client -> client.options.pauseOnLostFocus = false);
		}
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (service != null) {
				shutdown();
				LOGGER.info("MCP server stopped");
			}
		});
	}

	/** Live part of server_info: readiness and history position. Never throws. */
	private static com.google.gson.JsonObject status() {
		com.google.gson.JsonObject json = new com.google.gson.JsonObject();
		try {
			AxiomBridge.Readiness readiness = AxiomBridge.readiness();
			json.add("readiness", readiness.toJson());
			if (readiness.worldLoaded()) {
				json.addProperty("history_index", AxiomBridge.historyPosition());
			}
		} catch (Exception | LinkageError e) {
			com.google.gson.JsonObject readiness = new com.google.gson.JsonObject();
			readiness.addProperty("ready", false);
			readiness.addProperty("reason", "The game did not answer the readiness check (" + Job.errorText(e) + "). It may be loading or frozen.");
			json.add("readiness", readiness);
		}
		return json;
	}

	private static void shutdown() {
		if (service != null) {
			try {
				service.close();
			} catch (RuntimeException | LinkageError e) {
				LOGGER.warn("Error while stopping the MCP server", e);
			}
			service = null;
		}
	}

	private static Map<String, String> versions() {
		Map<String, String> versions = new LinkedHashMap<>();
		for (String id : new String[]{MOD_ID, "minecraft", "axiom", "fabricloader"}) {
			versions.put(id, FabricLoader.getInstance().getModContainer(id)
					.map(mod -> mod.getMetadata().getVersion().getFriendlyString())
					.orElse("unknown"));
		}
		return versions;
	}

	public static AxiomMcpConfig config() {
		return config;
	}
}
