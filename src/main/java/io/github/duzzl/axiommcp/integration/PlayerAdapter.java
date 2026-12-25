package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Moves the player inside the current dimension of the integrated server, so edits can reach chunks around a far
 * site (edits only work in chunks the client has loaded). Not a world change: nothing goes into the history.
 */
public final class PlayerAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration SERVER_TIMEOUT = Duration.ofSeconds(30);

	private PlayerAdapter() {
	}

	private record Before(UUID player, ResourceKey<Level> dimension, IntegratedServer server, double x, double y, double z, float yaw,
						  float pitch, int minY, int maxY) {
	}

	/**
	 * Teleports the player's feet to the centre of block {@code (x, y, z)} and waits (bounded) until the client has
	 * the chunks within {@code chunkRadius} of it.
	 *
	 * @param yaw   new yaw in degrees, or null to keep it
	 * @param pitch new pitch in degrees, or null to keep it
	 */
	public static JsonObject teleport(int x, int y, int z, Float yaw, Float pitch, int chunkRadius, double waitSeconds) throws Exception {
		Before before = ClientThread.call(() -> {
			AxiomBridge.requireNoReplayNow();
			Minecraft mc = Minecraft.getInstance();
			if (mc.isPaused()) {
				throw new InvalidSpecException(AxiomBridge.PAUSED_REASON);
			}
			var player = mc.player;
			return new Before(player.getUUID(), mc.level.dimension(), mc.getSingleplayerServer(), player.getX(), player.getY(), player.getZ(),
					player.getYRot(), player.getXRot(), mc.level.getMinY(), mc.level.getMaxY());
		}, CLIENT_TIMEOUT);
		if (y < before.minY() || y + 1 > before.maxY()) {
			throw new InvalidSpecException("y = " + y + " is outside this dimension's build height " + before.minY() + ".." + before.maxY()
					+ " (the player needs two blocks of room).");
		}
		float newYaw = yaw != null ? yaw : before.yaw();
		float newPitch = pitch != null ? pitch : before.pitch();
		IntegratedServer server = before.server();
		String blocked = server.submit(() -> {
			ServerLevel level = server.getLevel(before.dimension());
			ServerPlayer player = server.getPlayerList().getPlayer(before.player());
			if (level == null || player == null) {
				return "The player is not on the integrated server.";
			}
			BlockPos feet = new BlockPos(x, y, z);
			if (!level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
					|| !level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) {
				int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
				return "The player would be stuck inside blocks at " + x + "," + y + "," + z + " (feet and head need free space). "
						+ "The ground surface there is at y = " + (ground - 1) + ", so y = " + ground + " stands on it.";
			}
			player.teleportTo(level, x + 0.5, y, z + 0.5, Set.of(), newYaw, newPitch, true);
			return null;
		}).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		if (blocked != null) {
			throw new InvalidSpecException(blocked + " Nothing was changed.");
		}
		long deadline = System.nanoTime() + (long) (waitSeconds * 1e9);
		int cx = x >> 4;
		int cz = z >> 4;
		int total = (2 * chunkRadius + 1) * (2 * chunkRadius + 1);
		int loaded;
		boolean arrived;
		while (true) {
			int[] state = ClientThread.call(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level == null || mc.player == null) {
					return new int[]{0, 0};
				}
				boolean here = Math.abs(mc.player.getX() - (x + 0.5)) < 1 && Math.abs(mc.player.getZ() - (z + 0.5)) < 1
						&& Math.abs(mc.player.getY() - y) < 2;
				int count = 0;
				for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
					for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
						if (mc.level.getChunkSource().getChunk(cx + dx, cz + dz, ChunkStatus.FULL, false) != null) {
							count++;
						}
					}
				}
				return new int[]{here ? 1 : 0, count};
			}, CLIENT_TIMEOUT);
			arrived = state[0] == 1;
			loaded = state[1];
			if ((arrived && loaded == total) || System.nanoTime() > deadline) {
				break;
			}
			Thread.sleep(100);
		}
		JsonObject json = new JsonObject();
		JsonObject previous = new JsonObject();
		previous.add("position", point(before.x(), before.y(), before.z()));
		previous.addProperty("yaw", round(net.minecraft.util.Mth.wrapDegrees(before.yaw())));
		previous.addProperty("pitch", round(before.pitch()));
		json.add("previous", previous);
		json.add("position", point(x + 0.5, y, z + 0.5));
		json.addProperty("yaw", round(net.minecraft.util.Mth.wrapDegrees(newYaw)));
		json.addProperty("pitch", round(newPitch));
		json.addProperty("chunks_loaded", loaded);
		json.addProperty("chunks_expected", total);
		if (!arrived || loaded < total) {
			json.addProperty("note", (arrived ? "" : "The client has not shown the new position yet. ") + "Only " + loaded + " of the "
					+ total + " chunks within " + chunkRadius + " chunks of the target are loaded on the client so far; edits "
					+ "there may be refused until they arrive. Wait a moment and retry, or check with get_context.");
		}
		return json;
	}

	private static JsonArray point(double x, double y, double z) {
		JsonArray array = new JsonArray();
		array.add(round(x));
		array.add(round(y));
		array.add(round(z));
		return array;
	}

	private static double round(double value) {
		return Math.round(value * 100.0) / 100.0;
	}
}
