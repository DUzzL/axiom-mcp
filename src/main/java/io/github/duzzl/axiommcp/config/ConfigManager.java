package io.github.duzzl.axiommcp.config;

import io.github.duzzl.mcpcore.config.JsonConfig;
import io.github.duzzl.mcpcore.config.ServerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Loads, validates and creates the config file. Invalid values are replaced by defaults and reported as
 * warnings; an existing file is never overwritten so user edits are preserved.
 */
public final class ConfigManager {
	public static final String FILE_NAME = "axiommcp.json";
	/** Environment variable that overrides the configured port (e.g. for game tests or multiple instances). */
	public static final String PORT_ENV = "AXIOMMCP_PORT";

	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP");

	private final JsonConfig<AxiomMcpConfig> file;

	public ConfigManager(Path file) {
		this.file = new JsonConfig<>(file, AxiomMcpConfig.class, AxiomMcpConfig::new, Set.of(), new Rules(), LOGGER);
	}

	/** The port from the environment variable if it is a valid port, else the configured one. */
	public static int portOverride(String value, int configured) {
		return ServerConfig.portOverride(PORT_ENV, value, configured, LOGGER);
	}

	/** Loads the config, creating the file with defaults if it does not exist. Logs all warnings. */
	public AxiomMcpConfig loadOrCreate() {
		return file.loadOrCreate();
	}

	public JsonConfig.Result<AxiomMcpConfig> load() {
		return file.load();
	}

	public void write(AxiomMcpConfig config) throws IOException {
		file.write(config);
	}

	private static final class Rules implements JsonConfig.Rules<AxiomMcpConfig> {
		/** The file is never rewritten, so an old one is brought to the current version on every start. */
		@Override
		public String migrate(AxiomMcpConfig config) {
			if (config.configVersion != 1) {
				return null;
			}
			config.configVersion = AxiomMcpConfig.CURRENT_VERSION;
			if (config.server != null && config.server.maxRequestBytes == AxiomMcpConfig.LEGACY_MAX_REQUEST_BYTES) {
				config.server.maxRequestBytes = AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES;
				return "server.maxRequestBytes " + AxiomMcpConfig.LEGACY_MAX_REQUEST_BYTES + " is the old default of config version 1 "
						+ "and is read as the new default " + AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES + ". To keep 1 MiB, set configVersion "
						+ "to " + AxiomMcpConfig.CURRENT_VERSION + ".";
			}
			return null;
		}

		@Override
		public void validate(AxiomMcpConfig config, AxiomMcpConfig defaults, List<String> warnings) {
			if (config.configVersion != AxiomMcpConfig.CURRENT_VERSION) {
				warnings.add("configVersion " + config.configVersion + " is not supported, expected " + AxiomMcpConfig.CURRENT_VERSION);
				config.configVersion = AxiomMcpConfig.CURRENT_VERSION;
			}
			if (config.server == null) {
				config.server = defaults.server;
			}
			if (config.jobs == null) {
				config.jobs = defaults.jobs;
			}
			if (config.limits == null) {
				config.limits = defaults.limits;
			}
			if (config.game == null) {
				config.game = defaults.game;
			}
			config.server.validate(defaults.server, warnings);
			config.jobs.validate(defaults.jobs, warnings);
			validateLimits(config.limits, defaults.limits, warnings);
		}

		private static void validateLimits(AxiomMcpConfig.Limits limits, AxiomMcpConfig.Limits defaults, List<String> warnings) {
			if (limits.maxBlocksPerEdit < 1 || limits.maxBlocksPerEdit > 100_000_000) {
				warnings.add("limits.maxBlocksPerEdit must be between 1 and 100000000, using " + defaults.maxBlocksPerEdit);
				limits.maxBlocksPerEdit = defaults.maxBlocksPerEdit;
			}
			if (limits.maxReadVolume < 1 || limits.maxReadVolume > 100_000_000) {
				warnings.add("limits.maxReadVolume must be between 1 and 100000000, using " + defaults.maxReadVolume);
				limits.maxReadVolume = defaults.maxReadVolume;
			}
			if (limits.maxScreenshotSize == null || limits.maxScreenshotSize.length != 2
					|| limits.maxScreenshotSize[0] < 64 || limits.maxScreenshotSize[0] > 3840
					|| limits.maxScreenshotSize[1] < 64 || limits.maxScreenshotSize[1] > 2160) {
				warnings.add("limits.maxScreenshotSize must be [width, height] with width 64..3840 and height 64..2160, using [1280, 720]");
				limits.maxScreenshotSize = defaults.maxScreenshotSize;
			}
			if (limits.maxLuaSeconds < 1 || limits.maxLuaSeconds > 600) {
				warnings.add("limits.maxLuaSeconds must be between 1 and 600, using " + defaults.maxLuaSeconds);
				limits.maxLuaSeconds = defaults.maxLuaSeconds;
			}
			if (limits.maxLuaInstructions < 1_000 || limits.maxLuaInstructions > 100_000_000_000L) {
				warnings.add("limits.maxLuaInstructions must be between 1000 and 100000000000, using " + defaults.maxLuaInstructions);
				limits.maxLuaInstructions = defaults.maxLuaInstructions;
			}
		}
	}
}
