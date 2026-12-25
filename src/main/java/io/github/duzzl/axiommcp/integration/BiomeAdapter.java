package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.operations.SetBiomeOperation;
import com.google.gson.JsonObject;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.world_modification.BiomeBuffer;
import com.moulberry.axiom.world_modification.HistoryEntry;
import io.github.duzzl.axiommcp.integration.paintmixin.SetBiomeOperationAccessor;
import io.github.duzzl.axiommcp.paint.ColumnTiles;
import io.github.duzzl.axiommcp.paint.PointsStroke;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Changes biomes with Axiom's own set-biome operation (called on a box or a position set through a mixin invoker, one
 * bounded tile per client task; the captured history entries are merged and pushed once with our description). Undoable with Axiom's undo or our undo tool. On 26.4
 * biomes are stored per block, so every block position has its own biome.
 */
public final class BiomeAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(60);
	/** How many biome ids are listed in an "unknown biome" error. */
	private static final int SUGGESTIONS = 12;

	private BiomeAdapter() {
	}

	/** Biome positions Axiom's operation may handle in one client-thread task. */
	static final long POSITIONS_PER_TASK = 65_536;

	/** What the first client task found out. */
	private record Prepared(ResourceKey<Biome> biome, int minY, int maxY, net.minecraft.world.level.Level level) {
	}

	/** One batch's captured history entry. */
	private record Part(BiomeBuffer forwards, BiomeBuffer backwards) {
	}

	/**
	 * Sets the biome of every position of {@code shape}, or of the whole height of every column it touches.
	 *
	 * <p>The work is split into tiles of whole columns ({@link ColumnTiles}) of at most {@link #POSITIONS_PER_TASK}
	 * positions: the positions of a tile are computed on the job thread (shapes are pure), Axiom's operation runs on one
	 * tile per client task, and its captured buffers are merged here. Nothing reaches the world until the single
	 * commit at the end, so all tiles read the same old biomes and the change is one history entry.
	 *
	 * @param maxPositions upper bound of biome positions the operation may visit
	 */
	public static JsonObject setBiome(Shape shape, String biomeId, boolean fullHeight, boolean dryRun, long maxPositions,
									  String description, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		if (context != null) {
			context.progress(0.05, "Checking the target");
		}
		Box bounds = shape.bounds();
		Prepared prepared = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			WorldReader reader = WorldReader.current();
			ClientLevel level = reader.level();
			ResourceKey<Biome> biome = resolveNow(biomeId);
			long height = fullHeight ? level.getMaxY() - level.getMinY() + 1L : bounds.sizeY();
			long estimate = (long) bounds.sizeX() * bounds.sizeZ() * height;
			if (estimate > maxPositions) {
				throw new InvalidSpecException("The biome change would cover up to " + estimate + " positions; at most " + maxPositions
						+ " are allowed per call (limits.maxReadVolume). Make the target smaller or split it.");
			}
			requireLoaded(reader, bounds);
			return new Prepared(biome, level.getMinY(), level.getMaxY(), level);
		}, CLIENT_TIMEOUT);

		int minY = Math.max(prepared.minY(), bounds.minY());
		int maxY = Math.min(prepared.maxY(), bounds.maxY());
		long perColumn = fullHeight ? prepared.maxY() - prepared.minY() + 1L : Math.max(1, maxY - minY + 1L);
		List<Box> tiles = ColumnTiles.of(bounds, perColumn, POSITIONS_PER_TASK);
		BiomeBuffer forwards = null;
		BiomeBuffer backwards = null;
		for (int i = 0; i < tiles.size(); i++) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.05 + 0.5 * i / tiles.size(), "Computing the biome change (" + i + " of " + tiles.size() + " parts)");
			}
			Box tile = tiles.get(i);
			Part part = shape.isFullBox() ? boxPart(tile, prepared, fullHeight) : setPart(shape, tile, minY, maxY, prepared, fullHeight);
			if (part == null) {
				continue;
			}
			if (forwards == null) {
				forwards = part.forwards();
				backwards = part.backwards();
			} else {
				BiomeBuffer intoForwards = forwards;
				BiomeBuffer intoBackwards = backwards;
				part.forwards().forEachEntry(intoForwards::set);
				part.backwards().forEachEntry(intoBackwards::set);
			}
		}

		long changed = 0;
		Box changedBounds = null;
		if (forwards != null) {
			int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
			long[] count = {0};
			forwards.forEachEntry((x, y, z, key) -> {
				count[0]++;
				box[0] = Math.min(box[0], x);
				box[1] = Math.min(box[1], y);
				box[2] = Math.min(box[2], z);
				box[3] = Math.max(box[3], x);
				box[4] = Math.max(box[4], y);
				box[5] = Math.max(box[5], z);
			});
			changed = count[0];
			if (changed > 0) {
				changedBounds = new Box(box[0], box[1], box[2], box[3], box[4], box[5]);
			}
		}

		String id = normalized(biomeId);
		JsonObject result;
		if (changed == 0) {
			result = new JsonObject();
			result.addProperty("changed_biome_positions", 0);
			result.addProperty("note", "Every position already has biome " + id + ". No history entry was created.");
		} else if (dryRun) {
			result = new JsonObject();
			result.addProperty("dry_run", true);
			result.addProperty("would_change_biome_positions", changed);
			result.add("bounds", changedBounds.toJson());
		} else {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.6, "Committing " + changed + " biome positions to Axiom");
			}
			result = AxiomBridge.commitBiomes(forwards, backwards, (int) changed, changedBounds, description).toJson();
			result.add("changed_biome_positions", result.remove("changed_blocks"));
		}
		result.addProperty("biome", id);
		return result;
	}

	/** Axiom skips unloaded chunks silently; we refuse instead, so a change is never partial. Client thread. */
	private static void requireLoaded(WorldReader reader, Box area) {
		for (int cx = area.minX() >> 4; cx <= area.maxX() >> 4; cx++) {
			for (int cz = area.minZ() >> 4; cz <= area.maxZ() >> 4; cz++) {
				if (reader.chunk(cx, cz) == null) {
					throw new InvalidSpecException("Part of the target is in chunks the client has not loaded (outside the render "
							+ "distance), so nothing was changed. Move the player closer or make the target smaller.");
				}
			}
		}
	}

	/** Axiom's operation on one box tile, in one client task. */
	private static Part boxPart(Box tile, Prepared prepared, boolean fullHeight) throws Exception {
		return ClientThread.call(() -> {
			WorldReader reader = checkedReader(prepared, tile);
			SelectionBuffer.AABB box = new SelectionBuffer.AABB(new BlockPos(tile.minX(), tile.minY(), tile.minZ()),
					new BlockPos(tile.maxX(), tile.maxY(), tile.maxZ()));
			try {
				return part(PaintCapture.captureEntry(SetBiomeOperation.class, "setBiomeAABB",
						() -> SetBiomeOperationAccessor.axiommcp$setBiomeAABB(box, prepared.biome(), fullHeight)));
			} finally {
				box.close();
			}
		}, CLIENT_TIMEOUT);
	}

	/**
	 * The shape's positions in one tile, computed here (job thread), then Axiom's operation on them in one client task.
	 * Null when the tile holds none.
	 */
	private static Part setPart(Shape shape, Box tile, int minY, int maxY, Prepared prepared, boolean fullHeight) throws Exception {
		Shape local = shape instanceof PointsStroke stroke ? stroke.restrictedTo(tile) : shape;
		it.unimi.dsi.fastutil.ints.IntArrayList found = new it.unimi.dsi.fastutil.ints.IntArrayList();
		for (int x = tile.minX(); x <= tile.maxX(); x++) {
			for (int z = tile.minZ(); z <= tile.maxZ(); z++) {
				for (int y = minY; y <= maxY; y++) {
					if (local.contains(x, y, z)) {
						found.add(x);
						found.add(y);
						found.add(z);
					}
				}
			}
		}
		if (found.isEmpty()) {
			return null;
		}
		int[] coordinates = found.toIntArray();
		return ClientThread.call(() -> {
			checkedReader(prepared, tile);
			PositionSet positions = new PositionSet();
			for (int i = 0; i < coordinates.length; i += 3) {
				positions.add(coordinates[i], coordinates[i + 1], coordinates[i + 2]);
			}
			SelectionBuffer.Set set = new SelectionBuffer.Set(new ChunkedBooleanRegion(positions));
			try {
				return part(PaintCapture.captureEntry(SetBiomeOperation.class, "setBiomeSet",
						() -> SetBiomeOperationAccessor.axiommcp$setBiomeSet(set, prepared.biome(), fullHeight)));
			} finally {
				set.close();
			}
		}, CLIENT_TIMEOUT);
	}

	/** Client thread: the world is still ours, the same level as at the start, and the tile's chunks are loaded. */
	private static WorldReader checkedReader(Prepared prepared, Box tile) {
		AxiomBridge.requireWorldNow();
		WorldReader reader = WorldReader.current();
		WorldReader.pin(prepared.level(), reader.level());
		requireLoaded(reader, tile);
		return reader;
	}

	private static Part part(HistoryEntry<?> entry) {
		return entry == null ? null : new Part((BiomeBuffer) entry.forwards(), (BiomeBuffer) entry.backwards());
	}

	private static String normalized(String biomeId) {
		Identifier identifier = Identifier.tryParse(biomeId.trim().toLowerCase(Locale.ROOT));
		return identifier == null ? biomeId : identifier.toString();
	}

	/** The registry key of a biome id ("plains" or "minecraft:plains"). Client thread. */
	static ResourceKey<Biome> resolveNow(String biomeId) {
		String text = biomeId.trim().toLowerCase(Locale.ROOT);
		Identifier identifier = Identifier.tryParse(text);
		Registry<Biome> registry = WorldReader.current().level().registryAccess().lookupOrThrow(Registries.BIOME);
		if (identifier == null || !registry.containsKey(identifier)) {
			List<String> similar = new ArrayList<>();
			String needle = text.contains(":") ? text.substring(text.indexOf(':') + 1) : text;
			for (Identifier key : registry.keySet()) {
				if (key.getPath().contains(needle) || needle.contains(key.getPath())) {
					similar.add(key.toString());
				}
			}
			similar.sort(null);
			String hint = similar.isEmpty() ? " Use a biome id of this world such as plains, forest, desert, snowy_plains or cherry_grove."
					: " Similar: " + String.join(", ", similar.subList(0, Math.min(SUGGESTIONS, similar.size()))) + ".";
			throw new InvalidSpecException("Unknown biome '" + biomeId + "'." + hint);
		}
		return ResourceKey.create(Registries.BIOME, identifier);
	}
}
