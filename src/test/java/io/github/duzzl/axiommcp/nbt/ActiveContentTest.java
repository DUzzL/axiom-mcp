package io.github.duzzl.axiommcp.nbt;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Active content from files and clipboards. */
class ActiveContentTest {
	@Test
	void activeBlocksAreRecognisedWithAndWithoutNamespace() {
		for (String id : new String[]{"minecraft:command_block", "chain_command_block", "minecraft:repeating_command_block", "structure_block",
				"minecraft:jigsaw", "minecraft:spawner", "trial_spawner", "MINECRAFT:Command_Block", "test_instance_block"}) {
			assertTrue(ActiveContent.isActiveBlock(id), id);
		}
		for (String id : new String[]{"minecraft:chest", "minecraft:oak_sign", "minecraft:vault", "othermod:command_block", "", null}) {
			assertFalse(ActiveContent.isActiveBlock(id), String.valueOf(id));
		}
	}

	@Test
	void blockEntityIsActiveByItsBlockOrByItsOwnId() {
		CompoundTag command = new CompoundTag();
		command.putString("Command", "fill ~ ~ ~ ~10 ~10 ~10 air");
		command.putByte("auto", (byte) 1);
		assertTrue(ActiveContent.isActiveBlockEntity("minecraft:repeating_command_block", command));
		// the saved id decides when the block is unknown or does not match
		CompoundTag spawner = new CompoundTag();
		spawner.putString("id", "minecraft:mob_spawner");
		assertTrue(ActiveContent.isActiveBlockEntity(null, spawner));
		assertTrue(ActiveContent.isActiveBlockEntity("minecraft:chest", spawner));
		CompoundTag chest = new CompoundTag();
		chest.putString("id", "minecraft:chest");
		assertFalse(ActiveContent.isActiveBlockEntity("minecraft:chest", chest));
		assertFalse(ActiveContent.isActiveBlockEntity("minecraft:chest", null));
	}

	@Test
	void activeEntitiesIncludePassengersAndFallingBlocks() {
		assertTrue(ActiveContent.isActiveEntity(entity("minecraft:command_block_minecart")));
		assertTrue(ActiveContent.isActiveEntity(entity("spawner_minecart")));
		assertFalse(ActiveContent.isActiveEntity(entity("minecraft:armor_stand")));
		assertFalse(ActiveContent.isActiveEntity(entity("minecraft:item_frame")));

		CompoundTag pig = entity("minecraft:pig");
		ListTag passengers = new ListTag();
		CompoundTag stand = entity("minecraft:armor_stand");
		ListTag inner = new ListTag();
		inner.add(entity("minecraft:command_block_minecart"));
		stand.put("Passengers", inner);
		passengers.add(stand);
		pig.put("Passengers", passengers);
		assertTrue(ActiveContent.isActiveEntity(pig), "a command block minecart riding two levels deep");

		CompoundTag falling = entity("minecraft:falling_block");
		CompoundTag state = new CompoundTag();
		state.putString("Name", "minecraft:command_block");
		falling.put("BlockState", state);
		assertTrue(ActiveContent.isActiveEntity(falling), "lands as a command block");
		CompoundTag sand = entity("minecraft:falling_block");
		CompoundTag sandState = new CompoundTag();
		sandState.putString("Name", "minecraft:sand");
		sand.put("BlockState", sandState);
		assertFalse(ActiveContent.isActiveEntity(sand));
		sand.put("TileEntityData", new CompoundTag());
		assertTrue(ActiveContent.isActiveEntity(sand), "falling blocks with block entity data are dropped too");
	}

	@Test
	void clickEventsAreRemovedFromComponentsAndJsonStrings() {
		// current format: components as NBT compounds
		CompoundTag sign = new CompoundTag();
		CompoundTag front = new CompoundTag();
		ListTag messages = new ListTag();
		CompoundTag line = new CompoundTag();
		line.putString("text", "Click me");
		CompoundTag click = new CompoundTag();
		click.putString("action", "run_command");
		click.putString("command", "/op @a");
		line.put("click_event", click);
		messages.add(line);
		messages.add(StringTag.valueOf("plain line"));
		// older files: JSON text in a string, with the legacy key
		messages.add(StringTag.valueOf("{\"text\":\"old\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/kill @e\"},\"color\":\"red\"}"));
		messages.add(StringTag.valueOf("clickEvent is just a word here"));
		front.put("messages", messages);
		sign.put("front_text", front);
		CompoundTag back = new CompoundTag();
		ListTag backMessages = new ListTag();
		CompoundTag nested = new CompoundTag();
		ListTag extra = new ListTag();
		CompoundTag part = new CompoundTag();
		part.putString("text", "x");
		part.put("click_event", click.copy());
		extra.add(part);
		nested.put("extra", extra);
		backMessages.add(nested);
		back.put("messages", backMessages);
		sign.put("back_text", back);

		assertEquals(3, ActiveContent.stripClickEvents(sign));
		String text = sign.toString();
		assertFalse(text.contains("click_event"), text);
		assertFalse(text.contains("run_command"), text);
		assertTrue(text.contains("Click me") && text.contains("plain line") && text.contains("red"), text);
		assertTrue(text.contains("clickEvent is just a word here"), "plain text is not a component: " + text);
		assertEquals(0, ActiveContent.stripClickEvents(sign), "nothing left to remove");
	}

	@Test
	void unreadableJsonWithAClickKeyIsEmptied() {
		CompoundTag tag = new CompoundTag();
		tag.putString("CustomName", "{\"text\":\"x\",\"clickEvent\":{broken");
		assertEquals(1, ActiveContent.stripClickEvents(tag));
		assertEquals("", tag.getStringOr("CustomName", "?"));
	}

	@Test
	void jsonNestedInJsonIsCleanedToo() {
		// book pages of old files: a JSON list whose entries are JSON strings
		assertEquals("[\"{\\\"text\\\":\\\"p\\\"}\"]",
				ActiveContent.cleanString("[\"{\\\"text\\\":\\\"p\\\",\\\"clickEvent\\\":{\\\"action\\\":\\\"run_command\\\",\\\"value\\\":\\\"/x\\\"}}\"]"));
		assertEquals(null, ActiveContent.cleanString("{\"text\":\"no events\"}"));
	}

	private static CompoundTag entity(String id) {
		CompoundTag tag = new CompoundTag();
		tag.putString("id", id);
		return tag;
	}

	@Test
	void entitiesThatExplodeByThemselvesAreActive() {
		for (String id : new String[]{"tnt", "minecraft:fireball", "small_fireball", "wither_skull", "lightning_bolt", "wither", "ender_dragon"}) {
			assertTrue(ActiveContent.isActiveEntity(entity(id)), id);
		}
		CompoundTag cart = entity("minecraft:tnt_minecart");
		assertFalse(ActiveContent.isActiveEntity(cart), "an idle TNT minecart is scenery");
		cart.putInt("fuse", -1);
		assertFalse(ActiveContent.isActiveEntity(cart), "the game saves -1 while it is not lit");
		cart.putInt("fuse", 40);
		assertTrue(ActiveContent.isActiveEntity(cart));
		CompoundTag creeper = entity("minecraft:creeper");
		assertFalse(ActiveContent.isActiveEntity(creeper));
		creeper.putBoolean("ignited", true);
		assertTrue(ActiveContent.isActiveEntity(creeper));
		CompoundTag pig = entity("minecraft:pig");
		ListTag riders = new ListTag();
		riders.add(entity("tnt"));
		pig.put("Passengers", riders);
		assertTrue(ActiveContent.isActiveEntity(pig));
		assertFalse(ActiveContent.isActiveEntity(entity("minecraft:end_crystal")));
	}

	@Test
	void escapedClickKeysAreFoundToo() {
		assertEquals("{\"text\":\"x\"}",
				ActiveContent.cleanString("{\"text\":\"x\",\"\\u0063lick_event\":{\"action\":\"run_command\",\"command\":\"/x\"}}"));
		assertEquals(null, ActiveContent.cleanString("{\"text\":\"\\u00e4\"}"), "an escape alone changes nothing");
		assertEquals(null, ActiveContent.cleanString("C:\\users"), "plain text stays");
	}

	@Test
	void textNestedTooDeeplyIsEmptied() {
		String open = "{\"text\":\"\",\"extra\":[";
		String inner = "{\"text\":\"x\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/x\"}}";
		assertEquals("", ActiveContent.cleanString(open.repeat(600) + inner + "]}".repeat(600)));
	}

	@Test
	void activeDataOfStoredItemsIsRemoved() {
		CompoundTag cart = entity("minecraft:command_block_minecart");
		cart.putString("Command", "/x");
		CompoundTag eggComponents = new CompoundTag();
		eggComponents.put("minecraft:entity_data", cart);
		eggComponents.putInt("minecraft:max_stack_size", 1);
		CompoundTag egg = entity("minecraft:pig_spawn_egg");
		egg.put("components", eggComponents);
		CompoundTag blockComponents = new CompoundTag();
		blockComponents.put("minecraft:block_entity_data", entity("minecraft:command_block"));
		CompoundTag block = entity("minecraft:stone");
		block.put("components", blockComponents);
		CompoundTag harmlessComponents = new CompoundTag();
		harmlessComponents.put("minecraft:entity_data", entity("minecraft:armor_stand"));
		CompoundTag harmless = entity("minecraft:armor_stand");
		harmless.put("components", harmlessComponents);
		ListTag items = new ListTag();
		items.add(egg);
		items.add(block);
		items.add(harmless);
		CompoundTag dispenser = entity("minecraft:dispenser");
		dispenser.put("Items", items);

		assertEquals(2, ActiveContent.stripClickEvents(dispenser));
		String text = dispenser.toString();
		assertFalse(text.contains("command_block"), text);
		assertTrue(text.contains("pig_spawn_egg") && text.contains("max_stack_size"), "the items stay: " + text);
		assertTrue(harmlessComponents.contains("minecraft:entity_data"), text);
	}
}
