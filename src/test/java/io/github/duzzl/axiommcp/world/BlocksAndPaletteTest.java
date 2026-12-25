package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlocksAndPaletteTest {
	@Test
	void blockSpecParsing() {
		BlockSpec stone = BlockSpec.parse(" Stone ");
		assertEquals("minecraft:stone", stone.id());
		assertTrue(stone.properties().isEmpty());
		BlockSpec stairs = BlockSpec.parse("minecraft:oak_stairs[facing=east, half=top]");
		assertEquals("minecraft:oak_stairs", stairs.id());
		assertEquals(Map.of("facing", "east", "half", "top"), stairs.properties());
		assertEquals("oak_stairs[facing=east,half=top]", stairs.toString());
		assertEquals("mymod:thing", BlockSpec.parse("mymod:thing[]").id());
	}

	@Test
	void blockSpecErrors() {
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse(""));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse("#minecraft:logs"));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse("oak_stairs[facing=east"));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse("oak_stairs[facing]"));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse("oak_stairs[facing=east,facing=west]"));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parse("stone block"));
	}

	@Test
	void suggestionsFindCloseNames() {
		List<String> ids = List.of("minecraft:stone", "minecraft:stone_bricks", "minecraft:cobblestone", "minecraft:dirt",
				"minecraft:oak_planks", "minecraft:spruce_planks");
		assertEquals("stone_bricks", Suggest.closest("stone_brick", ids, 3).getFirst());
		assertEquals("dirt", Suggest.closest("dirtt", ids, 3).getFirst());
		assertTrue(Suggest.closest("planks", ids, 3).containsAll(List.of("oak_planks", "spruce_planks")));
		assertTrue(Suggest.closest("zzzzzzzz", ids, 3).isEmpty());
		assertEquals(1, Suggest.distance("kitten", "sitten", 5));
	}

	@Test
	void paletteIsDeterministicAndWeighted() {
		Palette<String> palette = BlockSpec.parsePalette(JsonParser.parseString(
				"[{\"block\":\"stone\",\"weight\":3},{\"block\":\"andesite\"}]"), 42).map(BlockSpec::shortId);
		Map<String, Integer> counts = new HashMap<>();
		for (int x = 0; x < 100; x++) {
			for (int z = 0; z < 100; z++) {
				String block = palette.pick(x, 64, z);
				assertEquals(block, palette.pick(x, 64, z));
				counts.merge(block, 1, Integer::sum);
			}
		}
		double stoneShare = counts.get("stone") / 10000.0;
		assertTrue(stoneShare > 0.72 && stoneShare < 0.78, "share " + stoneShare);
		assertEquals("75% stone, 25% andesite", palette.describe(s -> s));

		Palette<String> otherSeed = BlockSpec.parsePalette(JsonParser.parseString(
				"[{\"block\":\"stone\",\"weight\":3},{\"block\":\"andesite\"}]"), 43).map(BlockSpec::shortId);
		int differences = 0;
		for (int x = 0; x < 100; x++) {
			if (!palette.pick(x, 0, 0).equals(otherSeed.pick(x, 0, 0))) {
				differences++;
			}
		}
		assertTrue(differences > 10);
	}

	@Test
	void paletteParsingErrors() {
		assertEquals(1, BlockSpec.parsePalette(JsonParser.parseString("\"stone\""), 0).entries().size());
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parsePalette(JsonParser.parseString("[]"), 0));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parsePalette(JsonParser.parseString("[{\"weight\":2}]"), 0));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parsePalette(JsonParser.parseString("[{\"block\":\"a\",\"weight\":0}]"), 0));
		assertThrows(InvalidSpecException.class, () -> BlockSpec.parsePalette(JsonParser.parseString("5"), 0));
	}

	@Test
	void positionHashIsUniformEnough() {
		double sum = 0;
		for (int i = 0; i < 10000; i++) {
			double v = PositionHash.unit(i, i * 7, -i, 1);
			assertTrue(v >= 0 && v < 1);
			sum += v;
		}
		assertEquals(0.5, sum / 10000, 0.02);
		assertNotEquals(PositionHash.hash(1, 2, 3, 0), PositionHash.hash(3, 2, 1, 0));
	}

	@Test
	void runLengthRoundTrip() {
		int[] row = {0, 0, 0, 2, 2, -1, 5};
		JsonArray encoded = Encoders.runLength(row);
		assertEquals("[0,3,2,2,-1,1,5,1]", encoded.toString());
		assertArrayEquals(row, Encoders.decodeRunLength(encoded, row.length));
		Encoders.NamePalette palette = new Encoders.NamePalette();
		assertEquals(0, palette.indexOf("air"));
		assertEquals(1, palette.indexOf("stone"));
		assertEquals(0, palette.indexOf("air"));
	}

	@Test
	void gradientInterpolation() {
		List<double[]> ramp = ColourMath.interpolate(List.of(new double[]{0, 0, 0}, new double[]{100, 10, -10}), 5);
		assertEquals(5, ramp.size());
		assertArrayEquals(new double[]{0, 0, 0}, ramp.getFirst(), 1e-9);
		assertArrayEquals(new double[]{50, 5, -5}, ramp.get(2), 1e-9);
		assertArrayEquals(new double[]{100, 10, -10}, ramp.getLast(), 1e-9);
		List<double[]> three = ColourMath.interpolate(List.of(new double[]{0, 0, 0}, new double[]{10, 0, 0}, new double[]{10, 10, 0}), 5);
		assertArrayEquals(new double[]{10, 0, 0}, three.get(2), 1e-9);
		assertEquals(0x7a9e3b, ColourMath.parseHex("#7A9E3B"));
		assertEquals("#07a9e3", ColourMath.toHex(0x07a9e3));
		assertThrows(InvalidSpecException.class, () -> ColourMath.parseHex("red"));
	}
}
