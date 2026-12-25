package io.github.duzzl.axiommcp.config;

import io.github.duzzl.mcpcore.config.JobsConfig;
import io.github.duzzl.mcpcore.config.ServerConfig;

/**
 * Contents of {@code config/axiommcp.json}. Field initializers are the defaults; Gson keeps them for
 * fields missing from the file. The bind address is not configurable: the server always binds to 127.0.0.1.
 */
public final class AxiomMcpConfig {
	/**
	 * 2: the default of server.maxRequestBytes rose from 1 MiB to 16 MiB. A version 1 file that still holds the old
	 * default (written there by the first start, not chosen by the user) is read with the new default.
	 */
	public static final int CURRENT_VERSION = 2;
	/** The default of server.maxRequestBytes up to config version 1. */
	public static final int LEGACY_MAX_REQUEST_BYTES = 1_048_576;
	/**
	 * Default request size: a set_blocks request with its maximum of 100,000 entries needs about 9.3 MB for entries like
	 * {"pos":[123,-45,678],"block":"oak_leaves[distance=7,persistent=true,waterlogged=false]"} and about 15 MB with long
	 * wall states and spaces after separators; 16 MiB leaves about 167 bytes per entry.
	 */
	public static final int DEFAULT_MAX_REQUEST_BYTES = 16 << 20;

	public int configVersion = CURRENT_VERSION;
	public Server server = new Server();
	public JobsConfig jobs = new JobsConfig();
	public Limits limits = new Limits();
	public Game game = new Game();

	/** Port 25597 and 16 MiB requests; the other fields and their checks are the shared ones. */
	public static final class Server extends ServerConfig {
		public Server() {
			super(25597, DEFAULT_MAX_REQUEST_BYTES);
		}
	}

	public static final class Limits {
		/** Maximum number of blocks a single edit may change. */
		public int maxBlocksPerEdit = 2_000_000;
		/** Maximum volume, in blocks, a single read of the world may cover. */
		public int maxReadVolume = 4_000_000;
		/** Maximum screenshot dimensions [width, height] in pixels. */
		public int[] maxScreenshotSize = new int[]{1280, 720};
		/** Maximum wall-clock seconds one run_lua script may run. */
		public int maxLuaSeconds = 20;
		/** Maximum Lua VM instructions one run_lua call may execute (across all positions). */
		public long maxLuaInstructions = 1_000_000_000L;
	}

	public static final class Game {
		/**
		 * Keep Minecraft running while its window is in the background (sets the vanilla "pause on lost focus"
		 * option to off in memory). A paused singleplayer world stops ticking, and Axiom then cannot finish edits.
		 * The vanilla option is only written to options.txt if the options are saved in this session.
		 */
		public boolean keepRunningUnfocused = true;
	}
}
