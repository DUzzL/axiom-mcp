package io.github.duzzl.axiommcp.nbt;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * "Active" content from files and clipboards: data that makes the game act on its own once placed, outside Axiom's
 * history:
 * <ul>
 *   <li>active blocks: command blocks (all three), structure blocks, jigsaws, test blocks, spawners and trial
 *   spawners. Their block entity data (command, structure name, spawn entity) is dropped; the block itself is placed
 *   and gets the game's empty default data, which does nothing;</li>
 *   <li>click events in text components (signs, books, names): {@code click_event} (current format) and
 *   {@code clickEvent} (older JSON format) are removed wherever they appear, also inside JSON text stored as a string;</li>
 *   <li>active entities: command block and spawner minecarts; entities that explode or destroy blocks by themselves
 *   (primed TNT, fireballs, wither skulls, lightning, withers, ender dragons, TNT minecarts with a burning fuse,
 *   ignited creepers); falling blocks that would land as an active block or carry block entity data; and any entity
 *   that has such a passenger. Items (e.g. spawn eggs in a dispenser) lose stored data of such an entity or of an
 *   active block. End crystals and idle TNT minecarts stay: they need someone to set them off.</li>
 * </ul>
 */
public final class ActiveContent {
	/** Block ids (path without namespace) whose block entity can run commands, load structures or spawn mobs. */
	public static final Set<String> ACTIVE_BLOCKS = Set.of("command_block", "chain_command_block", "repeating_command_block", "structure_block",
			"jigsaw", "spawner", "trial_spawner", "test_block", "test_instance_block");
	/** Block entity type ids (path) of the active blocks; a saved block entity may name its type in "id". */
	public static final Set<String> ACTIVE_BLOCK_ENTITY_TYPES = Set.of("command_block", "structure_block", "jigsaw", "mob_spawner",
			"trial_spawner", "test_block", "test_instance_block");
	/** Entity type ids (path) that run commands, spawn mobs, or explode or destroy blocks without anyone's action. */
	public static final Set<String> ACTIVE_ENTITIES = Set.of("command_block_minecart", "spawner_minecart", "tnt", "fireball",
			"small_fireball", "wither_skull", "lightning_bolt", "wither", "ender_dragon");
	private static final Set<String> CLICK_KEYS = Set.of("click_event", "clickEvent");
	/** Keys under which a falling block carries its state and its block entity data (current and older names). */
	private static final List<String> FALLING_STATE_KEYS = List.of("BlockState");
	private static final List<String> FALLING_DATA_KEYS = List.of("TileEntityData", "block_entity_data");
	/** Item data that the entity or block made with the item gets (component names, and the names of older versions). */
	private static final List<String> ITEM_ENTITY_KEYS = List.of("minecraft:entity_data", "entity_data", "EntityTag");
	private static final List<String> ITEM_BLOCK_ENTITY_KEYS = List.of("minecraft:block_entity_data", "block_entity_data", "BlockEntityTag");
	/** NBT readers stop at depth 512; deeper data is treated as unsafe rather than walked. */
	private static final int MAX_DEPTH = 512;

	private ActiveContent() {
	}

	/** The path of an id ("minecraft:spawner" and "spawner" give "spawner"); other namespaces keep theirs. */
	public static String path(String id) {
		if (id == null) {
			return "";
		}
		String lower = id.trim().toLowerCase(Locale.ROOT);
		return lower.startsWith("minecraft:") ? lower.substring("minecraft:".length()) : lower;
	}

	/** Whether a block (id like "minecraft:command_block") is an active block. */
	public static boolean isActiveBlock(String blockId) {
		return ACTIVE_BLOCKS.contains(path(blockId));
	}

	/**
	 * Whether a saved block entity must lose its data: its block is active, or its own "id" names an active block entity
	 * type (the id may be missing, so the block decides first).
	 *
	 * @param blockId the block at the block entity's position, or null when unknown
	 */
	public static boolean isActiveBlockEntity(String blockId, CompoundTag data) {
		if (blockId != null && isActiveBlock(blockId)) {
			return true;
		}
		return data != null && data.getString("id").map(id -> ACTIVE_BLOCK_ENTITY_TYPES.contains(path(id))).orElse(false);
	}

	/** Whether an entity (saved with its "id") is active itself or carries an active passenger (recursively). */
	public static boolean isActiveEntity(CompoundTag entity) {
		return isActiveEntity(entity, 0);
	}

	private static boolean isActiveEntity(CompoundTag entity, int depth) {
		if (entity == null) {
			return false;
		}
		if (depth > MAX_DEPTH) {
			return true;
		}
		String id = path(entity.getStringOr("id", ""));
		if (ACTIVE_ENTITIES.contains(id)) {
			return true;
		}
		if (id.equals("tnt_minecart") && entity.getIntOr("fuse", -1) >= 0) {
			return true;
		}
		if (id.equals("creeper") && entity.getBooleanOr("ignited", false)) {
			return true;
		}
		if (id.equals("falling_block")) {
			for (String key : FALLING_DATA_KEYS) {
				if (entity.get(key) != null) {
					return true;
				}
			}
			for (String key : FALLING_STATE_KEYS) {
				String name = entity.getCompoundOrEmpty(key).getStringOr("Name", "");
				if (isActiveBlock(name)) {
					return true;
				}
			}
		}
		for (Tag passenger : entity.getListOrEmpty("Passengers")) {
			if (passenger instanceof CompoundTag tag && isActiveEntity(tag, depth + 1)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Removes click events from a tag tree in place: {@code click_event}/{@code clickEvent} keys of compounds, and the
	 * same keys inside strings that hold JSON text components. A string that mentions a click key but is not readable JSON
	 * is emptied (fail closed). Also removes entity and block entity data of items (spawn eggs, block items) that would
	 * create active content when a player or a dispenser uses the item; the item stays.
	 *
	 * @return the number of click events and active item data removed (strings count once each)
	 */
	public static int stripClickEvents(Tag tag) {
		return strip(tag, 0);
	}

	private static int strip(Tag tag, int depth) {
		if (depth > MAX_DEPTH) {
			return 0;
		}
		int removed = 0;
		if (tag instanceof CompoundTag compound) {
			for (String key : CLICK_KEYS) {
				if (compound.remove(key) != null) {
					removed++;
				}
			}
			removed += stripItemData(compound);
			for (String key : new ArrayList<>(compound.keySet())) {
				Tag child = compound.get(key);
				if (child instanceof StringTag string) {
					String cleaned = cleanString(string.value());
					if (cleaned != null) {
						compound.put(key, StringTag.valueOf(cleaned));
						removed++;
					}
				} else {
					removed += strip(child, depth + 1);
				}
			}
		} else if (tag instanceof ListTag list) {
			for (int i = 0; i < list.size(); i++) {
				Tag child = list.get(i);
				if (child instanceof StringTag string) {
					String cleaned = cleanString(string.value());
					if (cleaned != null) {
						list.set(i, StringTag.valueOf(cleaned));
						removed++;
					}
				} else {
					removed += strip(child, depth + 1);
				}
			}
		}
		return removed;
	}

	private static int stripItemData(CompoundTag compound) {
		int removed = 0;
		for (String key : ITEM_ENTITY_KEYS) {
			if (compound.get(key) instanceof CompoundTag entity && isActiveEntity(entity)) {
				compound.remove(key);
				removed++;
			}
		}
		for (String key : ITEM_BLOCK_ENTITY_KEYS) {
			if (compound.get(key) instanceof CompoundTag data && isActiveBlockEntity(null, data)) {
				compound.remove(key);
				removed++;
			}
		}
		return removed;
	}

	/**
	 * A string without its click events, or null when it has none. Only strings that mention a click key, or have a
	 * Unicode escape that could spell one, are parsed; JSON text keeps everything else.
	 */
	static String cleanString(String value) {
		if (value == null || (CLICK_KEYS.stream().noneMatch(value::contains) && !value.contains("\\u"))) {
			return null;
		}
		String trimmed = value.trim();
		if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
			try {
				JsonElement json = JsonParser.parseString(trimmed);
				if (stripJson(json, 0) > 0) {
					return json.toString();
				}
				// Only text that mentions a click key, no real click event: unchanged.
				return null;
			} catch (RuntimeException e) {
				return "";
			}
		}
		// Plain text that merely contains the word (a sign reading "clickEvent") is no component.
		return null;
	}

	private static int stripJson(JsonElement json, int depth) {
		if (depth > MAX_DEPTH) {
			// cleanString empties the text: what is this deep was not checked.
			throw new IllegalArgumentException("text component nested too deeply");
		}
		int removed = 0;
		if (json instanceof JsonObject object) {
			for (String key : CLICK_KEYS) {
				if (object.remove(key) != null) {
					removed++;
				}
			}
			for (String key : new ArrayList<>(object.keySet())) {
				JsonElement child = object.get(key);
				String nested = nestedString(child);
				if (nested != null) {
					object.addProperty(key, nested);
					removed++;
				} else {
					removed += stripJson(child, depth + 1);
				}
			}
		} else if (json instanceof JsonArray array) {
			for (int i = 0; i < array.size(); i++) {
				JsonElement child = array.get(i);
				String nested = nestedString(child);
				if (nested != null) {
					array.set(i, new JsonPrimitive(nested));
					removed++;
				} else {
					removed += stripJson(child, depth + 1);
				}
			}
		}
		return removed;
	}

	/** JSON text nested as a string inside JSON (book pages of old files) without its click events, or null. */
	private static String nestedString(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
			return cleanString(json.getAsString());
		}
		return null;
	}
}
