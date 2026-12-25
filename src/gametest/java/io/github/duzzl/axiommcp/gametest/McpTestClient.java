package io.github.duzzl.axiommcp.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Calls Axiom MCP tools over real HTTP JSON-RPC, like an MCP client. In client game tests the game only ticks while
 * the test thread waits, so requests are sent asynchronously and the test keeps ticking until the answer arrives
 * (tools hop to the client thread and would otherwise never be served).
 */
final class McpTestClient implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("Axiom MCP test client");
	private static final int MAX_TICKS = 3000;

	private final ClientGameTestContext context;
	private final HttpClient http = HttpClient.newHttpClient();
	private final URI endpoint;
	private final AtomicInteger ids = new AtomicInteger();

	McpTestClient(ClientGameTestContext context) {
		this.context = context;
		this.endpoint = URI.create("http://127.0.0.1:" + port() + "/mcp");
	}

	/** The port the mod listens on: AXIOMMCP_PORT when set, else the default. */
	static int port() {
		String env = System.getenv("AXIOMMCP_PORT");
		if (env != null && !env.isBlank()) {
			try {
				return Integer.parseInt(env.trim());
			} catch (NumberFormatException ignored) {
				// fall back to the default
			}
		}
		return 25597;
	}

	/** Result of a tool call: the parsed JSON text (or the raw text) and the error flag. */
	record Result(boolean error, String text, JsonObject json, int images) {
		JsonObject ok() {
			if (error) {
				throw new AssertionError("tool returned an error: " + text);
			}
			return json;
		}
	}

	Result call(String tool, String argumentsJson) {
		String body = "{\"jsonrpc\":\"2.0\",\"id\":" + ids.incrementAndGet() + ",\"method\":\"tools/call\",\"params\":{\"name\":\""
				+ tool + "\",\"arguments\":" + argumentsJson + "}}";
		HttpRequest request = HttpRequest.newBuilder(endpoint)
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header("MCP-Protocol-Version", "2025-06-18")
				.timeout(Duration.ofSeconds(150))
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
		CompletableFuture<HttpResponse<String>> future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
		int ticks = 0;
		while (!future.isDone()) {
			if (ticks++ > MAX_TICKS) {
				future.cancel(true);
				throw new AssertionError(tool + " did not answer within " + MAX_TICKS + " ticks");
			}
			context.waitTick();
		}
		HttpResponse<String> response = future.join();
		if (response.statusCode() != 200) {
			throw new AssertionError(tool + ": HTTP " + response.statusCode() + " " + response.body());
		}
		JsonObject envelope = JsonParser.parseString(response.body()).getAsJsonObject();
		if (envelope.has("error")) {
			throw new AssertionError(tool + ": JSON-RPC error " + envelope.get("error"));
		}
		JsonObject result = envelope.getAsJsonObject("result");
		boolean error = result.has("isError") && result.get("isError").getAsBoolean();
		String text = result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
		JsonObject json = null;
		if (text.startsWith("{")) {
			json = JsonParser.parseString(text).getAsJsonObject();
		}
		String shown = text.length() > 600 ? text.substring(0, 600) + "..." : text;
		LOGGER.info("{} {} -> {}{}", tool, argumentsJson.length() > 200 ? argumentsJson.substring(0, 200) + "..." : argumentsJson,
				error ? "ERROR " : "", shown);
		int images = 0;
		for (com.google.gson.JsonElement block : result.getAsJsonArray("content")) {
			if (block.getAsJsonObject().has("type") && block.getAsJsonObject().get("type").getAsString().equals("image")) {
				images++;
			}
		}
		return new Result(error, text, json, images);
	}

	/** A plain JSON-RPC call (resources/list, prompts/get ...); returns the result object or fails on an error. */
	JsonObject rpc(String method, String paramsJson) {
		String body = "{\"jsonrpc\":\"2.0\",\"id\":" + ids.incrementAndGet() + ",\"method\":\"" + method + "\",\"params\":"
				+ paramsJson + "}";
		HttpRequest request = HttpRequest.newBuilder(endpoint)
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header("MCP-Protocol-Version", "2025-06-18")
				.timeout(Duration.ofSeconds(60))
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
		CompletableFuture<HttpResponse<String>> future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
		int ticks = 0;
		while (!future.isDone()) {
			if (ticks++ > MAX_TICKS) {
				future.cancel(true);
				throw new AssertionError(method + " did not answer within " + MAX_TICKS + " ticks");
			}
			context.waitTick();
		}
		HttpResponse<String> response = future.join();
		if (response.statusCode() != 200) {
			throw new AssertionError(method + ": HTTP " + response.statusCode() + " " + response.body());
		}
		JsonObject envelope = JsonParser.parseString(response.body()).getAsJsonObject();
		if (envelope.has("error")) {
			throw new AssertionError(method + ": JSON-RPC error " + envelope.get("error"));
		}
		LOGGER.info("{} {} -> {} chars", method, paramsJson.length() > 200 ? paramsJson.substring(0, 200) + "..." : paramsJson,
				response.body().length());
		return envelope.getAsJsonObject("result");
	}

	JsonObject ok(String tool, String argumentsJson) {
		return call(tool, argumentsJson).ok();
	}

	@Override
	public void close() {
		http.close();
	}
}
