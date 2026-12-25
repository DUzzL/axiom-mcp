package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import io.github.duzzl.axiommcp.nbt.ActiveContent;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Applies {@link ActiveContent} to clipboard data (block entities keyed by region position, entity NBT) before it is
 * put into the clipboard from a file or placed by paste/stamp. Works on private copies: the maps and lists passed in are
 * never changed. Any thread (the region is only read).
 */
public final class ActiveContentFilter {
	/** Parameter name shared by every tool that loads or places clipboard data. */
	public static final String ALLOW_ARG = "allow_active_block_entities";
	public static final String ALLOW_DESCRIPTION = "Keep the data of command blocks, structure blocks, jigsaws, test blocks and (trial) "
			+ "spawners, click events of signs and books, command block/spawner minecarts and entities that explode or destroy blocks by themselves (primed TNT, fireballs, withers). Default false: they are neutralised (the "
			+ "blocks are placed without their data, click events and those entities are removed), because such content from a "
			+ "downloaded file acts on its own outside Axiom's history. Set true only when the user asked for it.";

	private ActiveContentFilter() {
	}

	/**
	 * The filtered data and what was neutralised. {@code blockEntities}/{@code entities} are the originals when nothing
	 * changed.
	 */
	public record Result(Long2ObjectMap<CompressedBlockEntity> blockEntities, List<CompoundTag> entities, int blockEntitiesCleared,
						 int clickEventsRemoved, int entitiesRemoved) {
		public boolean changed() {
			return blockEntitiesCleared + clickEventsRemoved + entitiesRemoved > 0;
		}

		public Result plus(Result other) {
			return new Result(blockEntities, entities, blockEntitiesCleared + other.blockEntitiesCleared, clickEventsRemoved + other.clickEventsRemoved,
					entitiesRemoved + other.entitiesRemoved);
		}

		/** The result field, or null when nothing was neutralised. */
		public JsonObject toJson() {
			if (!changed()) {
				return null;
			}
			JsonObject json = new JsonObject();
			json.addProperty("block_entities_cleared", blockEntitiesCleared);
			json.addProperty("click_events_removed", clickEventsRemoved);
			json.addProperty("entities_removed", entitiesRemoved);
			json.addProperty("note", "Active content was neutralised: command blocks, structure blocks, jigsaws, test blocks and spawners keep "
					+ "their block but lose their data, click events, active data stored in items and active entities (command block/spawner minecarts, primed TNT and the like) were removed. Pass "
					+ ALLOW_ARG + ":true only if the user wants them kept.");
			return json;
		}
	}

	public static Result none(Long2ObjectMap<CompressedBlockEntity> blockEntities, List<CompoundTag> entities) {
		return new Result(blockEntities, entities, 0, 0, 0);
	}

	/**
	 * @param region        the blocks the block entities belong to (same coordinates as the map keys)
	 * @param blockEntities may be null
	 * @param entities      may be null
	 */
	public static Result filter(ChunkedBlockRegion region, Long2ObjectMap<CompressedBlockEntity> blockEntities, List<CompoundTag> entities) {
		int cleared = 0;
		int clicks = 0;
		Long2ObjectMap<CompressedBlockEntity> keptBlockEntities = blockEntities;
		if (blockEntities != null && !blockEntities.isEmpty()) {
			Long2ObjectMap<CompressedBlockEntity> copy = new Long2ObjectOpenHashMap<>(blockEntities.size());
			ByteArrayOutputStream buffer = new ByteArrayOutputStream();
			for (Long2ObjectMap.Entry<CompressedBlockEntity> entry : blockEntities.long2ObjectEntrySet()) {
				long packed = entry.getLongKey();
				BlockState state = region == null ? null
						: region.getBlockStateOrAir(BlockPos.getX(packed), BlockPos.getY(packed), BlockPos.getZ(packed));
				String blockId = state == null ? null : BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
				if (blockId != null && ActiveContent.isActiveBlock(blockId)) {
					// The block is placed without data and gets the game's empty default block entity.
					cleared++;
					continue;
				}
				CompoundTag data = entry.getValue().decompress(null);
				if (ActiveContent.isActiveBlockEntity(blockId, data)) {
					cleared++;
					continue;
				}
				int removed = ActiveContent.stripClickEvents(data);
				if (removed > 0) {
					clicks += removed;
					buffer.reset();
					copy.put(packed, CompressedBlockEntity.compress(data, buffer));
				} else {
					copy.put(packed, entry.getValue());
				}
			}
			if (cleared > 0 || clicks > 0) {
				keptBlockEntities = copy;
			}
		}
		int entitiesRemoved = 0;
		int entityClicks = 0;
		List<CompoundTag> keptEntities = entities;
		if (entities != null && !entities.isEmpty()) {
			List<CompoundTag> copy = new ArrayList<>(entities.size());
			for (CompoundTag entity : entities) {
				if (ActiveContent.isActiveEntity(entity)) {
					entitiesRemoved++;
					continue;
				}
				CompoundTag cleaned = entity.copy();
				int removed = ActiveContent.stripClickEvents(cleaned);
				entityClicks += removed;
				copy.add(removed > 0 ? cleaned : entity);
			}
			if (entitiesRemoved > 0 || entityClicks > 0) {
				keptEntities = copy;
			}
		}
		return new Result(keptBlockEntities, keptEntities, cleared, clicks + entityClicks, entitiesRemoved);
	}
}
