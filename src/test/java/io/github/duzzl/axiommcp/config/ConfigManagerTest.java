package io.github.duzzl.axiommcp.config;

import io.github.duzzl.mcpcore.config.JsonConfig;
import io.github.duzzl.mcpcore.config.ServerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigManagerTest {
	@TempDir
	Path dir;

	private JsonConfig.Result<AxiomMcpConfig> load(String json) throws IOException {
		Path file = dir.resolve(ConfigManager.FILE_NAME);
		Files.writeString(file, json, StandardCharsets.UTF_8);
		return new ConfigManager(file).load();
	}

	private static boolean anyContains(List<String> warnings, String text) {
		return warnings.stream().anyMatch(w -> w.contains(text));
	}

	@Test
	void fileNameIsAxiomMcpJson() {
		assertEquals("axiommcp.json", ConfigManager.FILE_NAME);
	}

	@Test
	void createsDefaultFileWhenMissing() throws IOException {
		Path file = dir.resolve("sub").resolve(ConfigManager.FILE_NAME);
		JsonConfig.Result<AxiomMcpConfig> result = new ConfigManager(file).load();

		assertTrue(result.created());
		assertTrue(result.warnings().isEmpty());
		assertTrue(Files.exists(file));
		assertEquals(25597, result.config().server.port);
		assertEquals("standard", result.config().server.toolProfile);
		assertTrue(result.config().server.allowedOrigins.isEmpty());
		assertEquals(2_000_000, result.config().limits.maxBlocksPerEdit);
		assertEquals(4_000_000, result.config().limits.maxReadVolume);

		JsonConfig.Result<AxiomMcpConfig> reloaded = new ConfigManager(file).load();
		assertFalse(reloaded.created());
		assertTrue(reloaded.warnings().isEmpty(), () -> "default file should load cleanly: " + reloaded.warnings());
	}

	@Test
	void missingFieldsKeepDefaults() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> result = load("{\"server\": {\"port\": 30000}, \"limits\": {\"maxBlocksPerEdit\": 5000}}");

		assertTrue(result.warnings().isEmpty(), () -> result.warnings().toString());
		assertEquals(30000, result.config().server.port);
		assertEquals(AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES, result.config().server.maxRequestBytes);
		assertEquals(5000, result.config().limits.maxBlocksPerEdit);
		assertEquals(4_000_000, result.config().limits.maxReadVolume);
		assertEquals(8, result.config().jobs.maxActiveJobs);
	}

	@Test
	void invalidValuesFallBackWithWarnings() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> result = load("""
				{
				  "server": {"port": 80, "maxRequestBytes": 10, "toolProfile": "everything"},
				  "jobs": {"maxActiveJobs": 0},
				  "limits": {"maxBlocksPerEdit": 0, "maxReadVolume": -5, "maxLuaSeconds": 0, "maxLuaInstructions": 5}
				}
				""");
		AxiomMcpConfig config = result.config();

		assertEquals(25597, config.server.port);
		assertEquals(AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES, config.server.maxRequestBytes);
		assertEquals("standard", config.server.toolProfile);
		assertEquals(8, config.jobs.maxActiveJobs);
		assertEquals(2_000_000, config.limits.maxBlocksPerEdit);
		assertEquals(4_000_000, config.limits.maxReadVolume);
		assertTrue(anyContains(result.warnings(), "server.port"));
		assertTrue(anyContains(result.warnings(), "server.toolProfile"));
		assertTrue(anyContains(result.warnings(), "jobs.maxActiveJobs"));
		assertTrue(anyContains(result.warnings(), "limits.maxBlocksPerEdit"));
		assertTrue(anyContains(result.warnings(), "limits.maxReadVolume"));
		assertEquals(20, config.limits.maxLuaSeconds);
		assertEquals(1_000_000_000L, config.limits.maxLuaInstructions);
		assertTrue(anyContains(result.warnings(), "limits.maxLuaSeconds"));
		assertTrue(anyContains(result.warnings(), "limits.maxLuaInstructions"));
	}

	@Test
	void maxRequestBytesHasAnUpperBound() throws IOException {
		// The body buffer of up to 64 connections must stay bounded
		JsonConfig.Result<AxiomMcpConfig> huge = load("""
				{"server": {"maxRequestBytes": 2000000000}}
				""");
		assertEquals(AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES, huge.config().server.maxRequestBytes);
		assertTrue(anyContains(huge.warnings(), "maxRequestBytes"));
		JsonConfig.Result<AxiomMcpConfig> top = load("{\"server\": {\"maxRequestBytes\": " + ServerConfig.MAX_REQUEST_BYTES + "}}");
		assertEquals(ServerConfig.MAX_REQUEST_BYTES, top.config().server.maxRequestBytes);
		assertTrue(top.warnings().isEmpty(), top.warnings()::toString);
	}

	@Test
	void versionOneKeepsExplicitRequestSizesButMigratesTheOldDefault() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> old = load("{\"configVersion\": 1, \"server\": {\"maxRequestBytes\": 1048576}}");
		assertEquals(AxiomMcpConfig.DEFAULT_MAX_REQUEST_BYTES, old.config().server.maxRequestBytes);
		assertEquals(AxiomMcpConfig.CURRENT_VERSION, old.config().configVersion);
		assertTrue(old.warnings().isEmpty(), old.warnings()::toString);

		JsonConfig.Result<AxiomMcpConfig> chosen = load("{\"configVersion\": 1, \"server\": {\"maxRequestBytes\": 2000000}}");
		assertEquals(2_000_000, chosen.config().server.maxRequestBytes);
		assertTrue(chosen.warnings().isEmpty(), chosen.warnings()::toString);

		JsonConfig.Result<AxiomMcpConfig> current = load("{\"configVersion\": 2, \"server\": {\"maxRequestBytes\": 1048576}}");
		assertEquals(1_048_576, current.config().server.maxRequestBytes);
		assertTrue(current.warnings().isEmpty(), current.warnings()::toString);
	}

	@Test
	void unknownFieldsAreReportedWithValidNames() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> result = load("{\"bindAddress\": \"0.0.0.0\", \"server\": {\"host\": \"0.0.0.0\"}, \"controlMode\": \"x\"}");

		assertTrue(anyContains(result.warnings(), "unknown field 'bindAddress'"));
		assertTrue(anyContains(result.warnings(), "unknown field 'server.host'"));
		assertTrue(anyContains(result.warnings(), "unknown field 'controlMode'"));
		assertTrue(anyContains(result.warnings(), "port"), "warning should list valid fields");
	}

	@Test
	void originsAreNormalizedAndWildcardsRejected() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> result = load("""
				{"server": {"allowedOrigins": ["HTTP://LOCALHOST:6274/", "*", "null", "file://x", "https://inspector.local"]}}
				""");

		assertEquals(List.of("http://localhost:6274", "https://inspector.local"), result.config().server.allowedOrigins);
		assertEquals(3, result.warnings().stream().filter(w -> w.contains("allowedOrigins")).count());
	}

	@Test
	void malformedJsonUsesDefaultsAndKeepsFile() throws IOException {
		String broken = "{ \"server\": ";
		JsonConfig.Result<AxiomMcpConfig> result = load(broken);

		assertEquals(25597, result.config().server.port);
		assertTrue(anyContains(result.warnings(), "could not be read"));
		assertEquals(broken, Files.readString(dir.resolve(ConfigManager.FILE_NAME), StandardCharsets.UTF_8));
	}

	@Test
	void portOverrideUsesValidEnvironmentValue() {
		assertEquals(25700, ConfigManager.portOverride("25700", 25597));
		assertEquals(25597, ConfigManager.portOverride(null, 25597));
		assertEquals(25597, ConfigManager.portOverride(" ", 25597));
		assertEquals(25597, ConfigManager.portOverride("abc", 25597));
		assertEquals(25597, ConfigManager.portOverride("70000", 25597));
	}

	@Test
	void screenshotSizeLimitDefaultsAndValidates() throws IOException {
		JsonConfig.Result<AxiomMcpConfig> ok = load("{\"limits\": {\"maxScreenshotSize\": [1600, 900]}}");
		assertTrue(ok.warnings().isEmpty(), () -> ok.warnings().toString());
		assertEquals(1600, ok.config().limits.maxScreenshotSize[0]);
		assertEquals(900, ok.config().limits.maxScreenshotSize[1]);

		JsonConfig.Result<AxiomMcpConfig> bad = load("{\"limits\": {\"maxScreenshotSize\": [10, 5000]}}");
		assertEquals(1280, bad.config().limits.maxScreenshotSize[0]);
		assertEquals(720, bad.config().limits.maxScreenshotSize[1]);
		assertTrue(anyContains(bad.warnings(), "limits.maxScreenshotSize"));
	}
}
