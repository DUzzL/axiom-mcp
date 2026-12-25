package io.github.duzzl.axiommcp.world;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Game rule names as Minecraft 26.4 uses them (snake_case registry ids such as {@code advance_weather}), and help for
 * the old camelCase names models still know ({@code doWeatherCycle}). Old names are never accepted silently: the
 * error names the current one, so the caller learns the real id.
 */
public final class GameRuleNames {
	/**
	 * Old names whose current id is not their snake_case form, as the game's own world upgrade (GameRuleRegistryFix)
	 * renames them. Only renames with the same meaning are here; {@link #INVERTED} and doFireTick are handled apart.
	 */
	static final Map<String, String> RENAMED = Map.ofEntries(
			Map.entry("doWeatherCycle", "advance_weather"),
			Map.entry("doDaylightCycle", "advance_time"),
			Map.entry("doMobSpawning", "spawn_mobs"),
			Map.entry("doTileDrops", "block_drops"),
			Map.entry("doEntityDrops", "entity_drops"),
			Map.entry("doMobLoot", "mob_drops"),
			Map.entry("doInsomnia", "spawn_phantoms"),
			Map.entry("doPatrolSpawning", "spawn_patrols"),
			Map.entry("doTraderSpawning", "spawn_wandering_traders"),
			Map.entry("doWardenSpawning", "spawn_wardens"),
			Map.entry("doImmediateRespawn", "immediate_respawn"),
			Map.entry("doLimitedCrafting", "limited_crafting"),
			Map.entry("doVinesSpread", "spread_vines"),
			Map.entry("naturalRegeneration", "natural_health_regeneration"),
			Map.entry("snowAccumulationHeight", "max_snow_accumulation_height"),
			Map.entry("spawnRadius", "respawn_radius"),
			Map.entry("announceAdvancements", "show_advancement_messages"),
			Map.entry("minecartMaxSpeed", "max_minecart_speed"),
			Map.entry("maxCommandChainLength", "max_command_sequence_length"),
			Map.entry("commandModificationBlockLimit", "max_block_modifications"),
			Map.entry("maxCommandForkCount", "max_command_forks"),
			Map.entry("enableCommandBlocks", "command_blocks_work"),
			Map.entry("commandBlocksEnabled", "command_blocks_work"),
			Map.entry("spawnerBlocksEnabled", "spawner_blocks_work"));
	/** Old "disable..." names whose current rule means the opposite: true and false swap. */
	static final Map<String, String> INVERTED = Map.of(
			"disableRaids", "raids",
			"disableElytraMovementCheck", "elytra_movement_check",
			"disablePlayerMovementCheck", "player_movement_check");

	private GameRuleNames() {
	}

	/** The id without the "minecraft:" namespace, trimmed. */
	public static String shortName(String input) {
		String name = input.trim();
		return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
	}

	/** camelCase to snake_case ("keepInventory" to "keep_inventory"). */
	static String snake(String name) {
		StringBuilder out = new StringBuilder(name.length() + 8);
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			if (Character.isUpperCase(c)) {
				if (i > 0) {
					out.append('_');
				}
				out.append(Character.toLowerCase(c));
			} else {
				out.append(c);
			}
		}
		return out.toString().toLowerCase(Locale.ROOT);
	}

	/**
	 * The error for a name that is not a valid id: the current name of an old one if known, else close matches, and
	 * always the full list of valid names.
	 */
	public static String unknownMessage(String input, Collection<String> valid) {
		String name = shortName(input);
		String renamed = RENAMED.get(name);
		String hint;
		String inverted = INVERTED.get(name);
		if (renamed != null && valid.contains(renamed)) {
			hint = " In Minecraft 26.4 it is called '" + renamed + "'.";
		} else if (inverted != null && valid.contains(inverted)) {
			hint = " In Minecraft 26.4 it is '" + inverted + "' with the opposite meaning: " + name + "=true is " + inverted + "=false.";
		} else if (name.equals("doFireTick") && valid.contains("fire_spread_radius_around_player")) {
			hint = " In Minecraft 26.4 fire spread is the integer rule 'fire_spread_radius_around_player' (0 = no fire spread; "
					+ "the world upgrade turns doFireTick=false into 0).";
		} else if (valid.contains(snake(name))) {
			hint = " In Minecraft 26.4 it is called '" + snake(name) + "' (game rule ids are snake_case now).";
		} else {
			List<String> close = Suggest.closest(snake(name), valid, 3);
			hint = close.isEmpty() ? "" : " Did you mean: " + String.join(", ", close) + "?";
		}
		return "Unknown game rule '" + input + "'." + hint + " Valid game rules: " + String.join(", ", new TreeSet<>(valid)) + ".";
	}
}
