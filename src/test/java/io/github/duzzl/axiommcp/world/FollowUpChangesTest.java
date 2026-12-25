package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FollowUpChangesTest {
	private static FollowUpChanges.Change reshape(int x) {
		return new FollowUpChanges.Change(x, 0, 0, "glass_pane[east=false]", "glass_pane[east=true]", false, false, false);
	}

	@Test
	void nothingChangedGivesNoResultAndNoWarning() {
		FollowUpChanges changes = new FollowUpChanges();
		assertTrue(changes.isEmpty());
		assertNull(changes.toJson());
		assertNull(changes.warning());
	}

	@Test
	void shapeChangesAreCountedWithoutWarning() {
		FollowUpChanges changes = new FollowUpChanges();
		changes.add(reshape(1));
		changes.add(reshape(2));
		JsonObject json = changes.toJson();
		assertEquals(2, json.get("changed").getAsInt());
		assertEquals(2, json.get("reshaped").getAsInt());
		assertEquals(0, json.get("replaced").getAsInt());
		assertEquals(2, json.getAsJsonArray("examples").size());
		assertNull(changes.warning());
	}

	@Test
	void replacedBlocksAreListedInFullWithTheirOldState() {
		FollowUpChanges changes = new FollowUpChanges();
		for (int i = 0; i < FollowUpChanges.MAX_EXAMPLES + 2; i++) {
			changes.add(reshape(i));
		}
		changes.add(new FollowUpChanges.Change(5, 6, 7, "lantern[hanging=false]", "air", true, true, false));
		for (int i = 0; i < 15; i++) {
			changes.add(new FollowUpChanges.Change(i, 5, 7, "dirt_path", "dirt", false, true, false));
		}
		JsonObject json = changes.toJson();
		assertEquals(16, json.get("replaced").getAsInt());
		assertEquals(1, json.get("replaced_written").getAsInt());
		assertEquals(FollowUpChanges.MAX_EXAMPLES, json.getAsJsonArray("examples").size());
		assertEquals(16, json.getAsJsonArray("replaced_blocks").size());
		assertFalse(json.has("replaced_blocks_truncated"));
		JsonObject first = json.getAsJsonArray("replaced_blocks").get(0).getAsJsonObject();
		assertEquals("lantern[hanging=false]", first.get("before").getAsString());
		assertEquals("air", first.get("after").getAsString());
		assertTrue(first.get("written_by_edit").getAsBoolean());
		JsonObject path = json.getAsJsonArray("replaced_blocks").get(15).getAsJsonObject();
		assertEquals("dirt_path", path.get("before").getAsString());
		assertFalse(path.has("written_by_edit"));
		String warning = changes.warning();
		assertTrue(warning.contains("replaced 16 block(s)"), warning);
		assertTrue(warning.contains("5,6,7"), warning);
		assertTrue(warning.contains("1 of them were written by this edit"), warning);
		assertTrue(warning.contains("replaced_blocks"), warning);
	}

	@Test
	void replacedBlocksListIsCapped() {
		FollowUpChanges changes = new FollowUpChanges();
		for (int i = 0; i < FollowUpChanges.MAX_REPLACED + 5; i++) {
			changes.add(new FollowUpChanges.Change(i, 0, 0, "torch", "air", false, true, false));
		}
		JsonObject json = changes.toJson();
		assertEquals(FollowUpChanges.MAX_REPLACED + 5, json.get("replaced").getAsInt());
		assertEquals(FollowUpChanges.MAX_REPLACED, json.getAsJsonArray("replaced_blocks").size());
		assertTrue(json.get("replaced_blocks_truncated").getAsBoolean());
		assertEquals(0, json.getAsJsonArray("examples").size());
	}

	@Test
	void fluidSpreadIsCountedSeparatelyWithoutExamples() {
		FollowUpChanges changes = new FollowUpChanges();
		changes.add(new FollowUpChanges.Change(0, 0, 0, "air", "water[level=1]", false, true, true));
		JsonObject json = changes.toJson();
		assertEquals(1, json.get("fluid_spread").getAsInt());
		assertEquals(0, json.get("replaced").getAsInt());
		assertEquals(0, json.getAsJsonArray("examples").size());
		assertFalse(json.has("replaced_blocks"));
		assertNull(changes.warning());
		assertFalse(changes.isEmpty());
	}

	@Test
	void leafDistanceUpdatesAreCountedSeparately() {
		FollowUpChanges changes = new FollowUpChanges();
		for (int i = 0; i < 500; i++) {
			changes.add(new FollowUpChanges.Change(i, 70, 0, "oak_leaves[distance=7,persistent=false,waterlogged=false]",
					"oak_leaves[distance=2,persistent=false,waterlogged=false]", true, false, false, true));
		}
		changes.add(reshape(1));
		JsonObject json = changes.toJson();
		assertEquals(501, json.get("changed").getAsInt());
		assertEquals(1, json.get("reshaped").getAsInt());
		assertEquals(500, json.get("leaf_distance_updates").getAsInt());
		assertEquals(1, json.getAsJsonArray("examples").size());
		assertEquals("glass_pane[east=true]", json.getAsJsonArray("examples").get(0).getAsJsonObject().get("after").getAsString());
		assertTrue(json.get("note").getAsString().contains("leaf_distance_updates"));
		assertNull(changes.warning());
	}

	@Test
	void noLeafCountWithoutLeafUpdates() {
		FollowUpChanges changes = new FollowUpChanges();
		changes.add(reshape(1));
		assertFalse(changes.toJson().has("leaf_distance_updates"));
	}
}
