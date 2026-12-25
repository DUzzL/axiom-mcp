package io.github.duzzl.axiommcp.gametest;

import com.moulberry.axiom.AxiomClient;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import com.moulberry.axiomclientapi.service.RegionProvider;
import com.moulberry.axiomclientapi.service.ToolService;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ServiceLoader;

/**
 * Smoke test: proves that Axiom loads in the dev client, that a block region pushed through Axiom's official client API
 * reaches the world in singleplayer, and that it can be undone through Axiom's history.
 *
 * <p>Test code: it may touch Axiom directly. The mod itself only does that through {@code integration/}.
 */
public class SpikeGameTest implements FabricClientGameTest {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP spike");

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(mc -> mc.options.pauseOnLostFocus = false);
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getServer().runCommand("gamemode creative @a");
			context.waitTicks(40);
			context.waitFor(mc -> AxiomClient.hasPermission(AxiomPermission.BUILD_SECTION), 400);
			boolean active = context.computeOnClient(mc -> AxiomClient.isAxiomActive());
			LOGGER.info("Axiom active: {}", active);

			BlockPos base = context.computeOnClient(mc -> mc.player.blockPosition().offset(4, 0, 0));
			int before = context.computeOnClient(mc -> Dispatcher.getHistoryPosition(false));
			context.runOnClient(mc -> {
				RegionProvider regions = ServiceLoader.load(RegionProvider.class, RegionProvider.class.getClassLoader()).findFirst().orElseThrow();
				ToolService tools = ServiceLoader.load(ToolService.class, ToolService.class.getClassLoader()).findFirst().orElseThrow();
				BlockRegion region = regions.createBlock();
				for (int x = 0; x < 4; x++) {
					for (int y = 0; y < 4; y++) {
						for (int z = 0; z < 4; z++) {
							region.addBlock(base.getX() + x, base.getY() + y, base.getZ() + z, Blocks.GOLD_BLOCK.defaultBlockState());
						}
					}
				}
				LOGGER.info("Pushing {} blocks at {} (thread {})", region.count(), base, Thread.currentThread().getName());
				tools.pushBlockRegionChange(region);
				LOGGER.info("Client block right after push: {}", mc.level.getBlockState(base));
			});
			context.waitTicks(10);
			String serverBlock = singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(base.offset(3, 3, 3)).toString());
			int after = context.computeOnClient(mc -> Dispatcher.getHistoryPosition(false));
			LOGGER.info("Server block after push: {}, history {} -> {}", serverBlock, before, after);
			check(serverBlock.contains("gold_block"), "push did not reach the server world: " + serverBlock);

			context.runOnClient(mc -> Dispatcher.setHistoryPosition(Dispatcher.getHistoryPosition(false) - 1));
			context.waitTicks(10);
			String undone = singleplayer.getServer().computeOnServer(server -> server.overworld().getBlockState(base.offset(3, 3, 3)).toString());
			LOGGER.info("Server block after undo: {}", undone);
			check(!undone.contains("gold_block"), "undo did not remove the blocks: " + undone);
			checkMcpServer();
			LOGGER.info("SPIKE OK");
		}
	}

	/** Calls server_info over HTTP from the test thread, like an MCP client would. */
	private static void checkMcpServer() {
		String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"server_info\",\"arguments\":{}}}";
		try (HttpClient http = HttpClient.newHttpClient()) {
			HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + McpTestClient.port() + "/mcp"))
					.header("Content-Type", "application/json")
					.header("Accept", "application/json, text/event-stream")
					.header("MCP-Protocol-Version", "2025-06-18")
					.timeout(Duration.ofSeconds(10))
					.POST(HttpRequest.BodyPublishers.ofString(body))
					.build();
			HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
			LOGGER.info("server_info answered {}: {}", response.statusCode(), response.body());
			check(response.statusCode() == 200, "server_info HTTP status " + response.statusCode());
			check(response.body().contains("axiommcp_version") && response.body().contains("axiom_version"),
					"server_info lacks version info: " + response.body());
		} catch (IOException e) {
			throw new AssertionError("MCP server not reachable: " + e, e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("interrupted", e);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
