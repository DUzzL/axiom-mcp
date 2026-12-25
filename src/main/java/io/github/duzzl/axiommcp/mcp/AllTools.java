package io.github.duzzl.axiommcp.mcp;

import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;

/**
 * Registers every Axiom tool group in the order tools/list shows them. Core tools, resources and prompts are
 * registered by {@link McpService} itself. Shared by the client entrypoint and the unit tests, so the tests see the
 * same tool set as the game.
 */
public final class AllTools {
	private AllTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		WorldTools.register(registry, config);
		BlockTools.register(registry);
		EditTools.register(registry, jobs, config);
		GeometryTools.register(registry, jobs, config);
		HistoryTools.register(registry);
		TerrainTools.register(registry, jobs, config);
		SelectionTools.register(registry, jobs, config);
		ClipboardTools.register(registry, jobs, config);
		BlueprintTools.register(registry, jobs, config);
		SchematicTools.register(registry, jobs, config);
		VisionEntitiesTools.register(registry, jobs, config);
		PaintTools.register(registry, jobs, config);
		LuaTools.register(registry, jobs, config);
	}
}
