package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Tool;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every tool with dry_run accepts the shared history description, as the guides say. The block writers without dry_run
 * are not covered: run_operation keeps Axiom's own history description (documented in tools.md).
 */
class EditOptionsCoverageTest {
	/** paste is not wired yet: left out while the clipboard code is being changed elsewhere (documented in tools.md). */
	private static final Set<String> WITHOUT_DESCRIPTION = Set.of("paste");

	@Test
	void everyWritingToolAcceptsDescription() {
		McpRegistry registry = new McpRegistry();
		List<String> writing = new ArrayList<>();
		List<String> missing = new ArrayList<>();
		try (JobManager jobs = new JobManager("test", 4, 10)) {
			AllTools.register(registry, jobs, new AxiomMcpConfig());
			for (Tool tool : registry.tools()) {
				JsonObject properties = tool.inputSchema().getAsJsonObject("properties");
				if (properties == null || !properties.has("dry_run")) {
					continue;
				}
				writing.add(tool.name());
				if (!properties.has("description") && !WITHOUT_DESCRIPTION.contains(tool.name())) {
					missing.add(tool.name());
				}
			}
		}
		assertTrue(writing.size() >= 35, "writing tools found: " + writing);
		assertEquals(List.of(), missing, "writing tools without description");
	}
}
