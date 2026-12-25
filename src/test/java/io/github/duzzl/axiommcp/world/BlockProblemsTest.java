package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockProblemsTest {
	private static final List<String> IDS = List.of("minecraft:stone", "minecraft:polished_andesite", "minecraft:polished_andesite_slab",
			"minecraft:andesite_wall", "minecraft:iron_chain", "minecraft:oak_leaves");

	/** A registry stand-in: known ids resolve to themselves, unknown ones throw like the game's lookup. */
	private static String resolve(String text) {
		BlockSpec spec = BlockSpec.parse(text);
		if (!IDS.contains(spec.id())) {
			throw new UnknownBlockException(spec.shortId(), false, () -> Suggest.closest(spec.id(), IDS, 3));
		}
		return spec.shortId();
	}

	@Test
	void allUnknownIdsAreReportedAtOnceWithSuggestions() {
		BlockProblems problems = new BlockProblems();
		assertEquals("stone", problems.attempt("stone", BlockProblemsTest::resolve));
		assertNull(problems.attempt("polished_andesite_wall", BlockProblemsTest::resolve));
		assertNull(problems.attempt("chain", BlockProblemsTest::resolve));
		assertNull(problems.attempt("chain", BlockProblemsTest::resolve));
		assertNull(problems.attempt("oak_stairs[facing", BlockProblemsTest::resolve));
		assertEquals(3, problems.size());
		InvalidSpecException error = assertThrows(InvalidSpecException.class, problems::throwIfAny);
		String message = error.getMessage();
		assertTrue(message.startsWith("3 block strings in this request cannot be used; nothing was changed"), message);
		assertTrue(message.contains("'polished_andesite_wall' (did you mean: "), message);
		assertTrue(message.contains("andesite_wall"), message);
		assertTrue(message.contains("'chain' (did you mean: iron_chain"), message);
		assertTrue(message.contains("properties must end with ']'"), message);
	}

	@Test
	void aSingleProblemKeepsItsOwnMessage() {
		BlockProblems problems = new BlockProblems();
		problems.attempt("chain", BlockProblemsTest::resolve);
		UnknownBlockException error = assertThrows(UnknownBlockException.class, problems::throwIfAny);
		assertEquals("Unknown block 'chain'. Did you mean: iron_chain?", error.getMessage());
		assertEquals(List.of("iron_chain"), error.suggestions());
		new BlockProblems().throwIfAny();
	}

	@Test
	void suggestionsAreOnlyComputedForReportedProblems() {
		AtomicInteger computed = new AtomicInteger();
		BlockProblems problems = new BlockProblems();
		for (int i = 0; i < BlockProblems.MAX_REPORTED + 20; i++) {
			String id = "missing_" + i;
			problems.attempt(id, t -> {
				throw new UnknownBlockException(t, false, () -> {
					computed.incrementAndGet();
					return List.of();
				});
			});
		}
		InvalidSpecException error = assertThrows(InvalidSpecException.class, problems::throwIfAny);
		assertTrue(error.getMessage().contains("and 20 more not listed"), error.getMessage());
		assertEquals(BlockProblems.MAX_REPORTED, computed.get());
	}

	@Test
	void unknownTagsKeepTheHash() {
		UnknownBlockException tag = new UnknownBlockException("leafs", true, () -> List.of("leaves"));
		assertEquals("Unknown block tag '#leafs'. Did you mean: #leaves?", tag.getMessage());
		BlockProblems problems = new BlockProblems();
		problems.add("#leafs", tag);
		problems.add("#logz", new UnknownBlockException("logz", true, () -> List.of("logs")));
		String message = assertThrows(InvalidSpecException.class, problems::throwIfAny).getMessage();
		assertTrue(message.contains("'#leafs' (did you mean: #leaves?)"), message);
	}

	@Test
	void paletteParsingReportsEveryMalformedEntry() {
		InvalidSpecException error = assertThrows(InvalidSpecException.class, () -> BlockSpec.parsePalette(JsonParser.parseString(
				"[\"stone\", \"oak_stairs[facing\", {\"block\":\"stone block\"}]"), 0));
		assertTrue(error.getMessage().startsWith("2 block strings"), error.getMessage());
		Palette<BlockSpec> ok = BlockSpec.parsePalette(JsonParser.parseString("[\"stone\", {\"block\":\"andesite\",\"weight\":2}]"), 0);
		assertEquals(2, ok.entries().size());
	}

	@Test
	void theFirstFailureOfAnInputIsKept() {
		BlockProblems problems = new BlockProblems();
		InvalidSpecException first = new InvalidSpecException("first");
		problems.add("x", first);
		problems.add("x", new InvalidSpecException("second"));
		assertSame(first, assertThrows(InvalidSpecException.class, problems::throwIfAny));
		assertFalse(problems.isEmpty());
		assertEquals(1, problems.size());
	}

	@Test
	void problemsOfSeveralArgumentsAreMerged() {
		BlockProblems request = new BlockProblems();
		assertNull(request.part(() -> {
			BlockProblems palette = new BlockProblems();
			palette.attempt("granit", BlockProblemsTest::resolve);
			palette.attempt("oak_stairs[facing", BlockProblemsTest::resolve);
			palette.throwIfAny();
			return "unreachable";
		}));
		assertNull(request.part(() -> resolve("chain")));
		assertEquals("ok", request.part(() -> "ok"));
		assertEquals(3, request.size());
		String message = assertThrows(InvalidSpecException.class, request::throwIfAny).getMessage();
		assertTrue(message.startsWith("3 block strings") && message.contains("'granit'") && message.contains("'chain'"), message);
	}
}
