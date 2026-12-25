package io.github.duzzl.axiommcp.mcp;

import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.mcpcore.config.ServerConfig;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The default request size must fit a set_blocks call with its maximum number of realistic entries. */
class RequestSizeTest {
	private static int requestBytes(String block, String separator) {
		StringBuilder json = new StringBuilder("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"set_blocks\","
				+ "\"arguments\":{\"blocks\":[");
		for (int i = 0; i < EditTools.MAX_SET_BLOCKS; i++) {
			if (i > 0) {
				json.append(',').append(separator);
			}
			// Six-digit coordinates and a negative y, as in a build far from spawn.
			json.append("{\"pos\":[").append(-123456 - i % 1000).append(',').append(separator).append(-45).append(',').append(separator)
					.append(678901 + i % 1000).append("],").append(separator).append("\"block\":").append(separator).append('"').append(block)
					.append("\"}");
		}
		json.append("]}}}");
		return json.toString().getBytes(StandardCharsets.UTF_8).length;
	}

	@Test
	void maximumSetBlocksRequestFitsTheDefault() {
		int leaves = requestBytes("oak_leaves[distance=7,persistent=true,waterlogged=false]", "");
		int leavesSpaced = requestBytes("oak_leaves[distance=7,persistent=true,waterlogged=false]", " ");
		int longWall = requestBytes("minecraft:polished_blackstone_brick_wall[east=low,north=none,south=tall,up=true,waterlogged=false,west=none]", " ");
		int limit = new AxiomMcpConfig().server.maxRequestBytes;
		assertTrue(leaves <= limit, () -> leaves + " > " + limit);
		assertTrue(leavesSpaced <= limit, () -> leavesSpaced + " > " + limit);
		assertTrue(longWall <= limit, () -> longWall + " > " + limit);
		assertTrue(limit <= ServerConfig.MAX_REQUEST_BYTES);
	}
}
