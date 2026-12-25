package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameRuleNamesTest {
	/** A part of the 26.4 rule ids (from the game's GameRules class). */
	private static final List<String> VALID = List.of("advance_time", "advance_weather", "keep_inventory", "mob_griefing",
			"random_tick_speed", "spawn_mobs", "fire_spread_radius_around_player", "raids", "command_blocks_work");

	@Test
	void oldNamesPointToTheCurrentId() {
		String weather = GameRuleNames.unknownMessage("doWeatherCycle", VALID);
		assertTrue(weather.contains("called 'advance_weather'"), weather);
		assertTrue(weather.contains("Valid game rules: advance_time, advance_weather, command_blocks_work, fire_spread_radius_around_player"), weather);
		assertTrue(GameRuleNames.unknownMessage("doDaylightCycle", VALID).contains("'advance_time'"));
		assertTrue(GameRuleNames.unknownMessage("doMobSpawning", VALID).contains("'spawn_mobs'"));
	}

	@Test
	void invertedAndChangedRulesAreExplained() {
		String raids = GameRuleNames.unknownMessage("disableRaids", VALID);
		assertTrue(raids.contains("'raids' with the opposite meaning: disableRaids=true is raids=false"), raids);
		assertTrue(GameRuleNames.unknownMessage("doFireTick", VALID).contains("'fire_spread_radius_around_player' (0 = no fire spread"));
		assertTrue(GameRuleNames.unknownMessage("commandBlocksEnabled", VALID).contains("'command_blocks_work'"));
	}

	@Test
	void camelCaseNamesPointToTheirSnakeCaseForm() {
		String message = GameRuleNames.unknownMessage("keepInventory", VALID);
		assertTrue(message.contains("called 'keep_inventory'"), message);
		assertTrue(GameRuleNames.unknownMessage("minecraft:randomTickSpeed", VALID).contains("'random_tick_speed'"));
	}

	@Test
	void misspeltNamesGetSuggestionsAndTheList() {
		String message = GameRuleNames.unknownMessage("mob_grieving", VALID);
		assertTrue(message.contains("Did you mean: mob_griefing"), message);
		String none = GameRuleNames.unknownMessage("zzzzzzzz", VALID);
		assertTrue(none.contains("Valid game rules: "), none);
	}

	@Test
	void namespaceIsOptional() {
		assertEquals("advance_weather", GameRuleNames.shortName(" minecraft:advance_weather "));
		assertEquals("keep_inventory", GameRuleNames.snake("keepInventory"));
	}
}
