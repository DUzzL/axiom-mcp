package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Blueprints saved by the AI always land in their own subfolder of the library. */
class BlueprintNamesTest {
	@Test
	void savesGoIntoTheAiFolder() {
		assertEquals("Axiom MCP/tree.bp", BlueprintNames.saveName("tree", null));
		assertEquals("Axiom MCP/trees/oak large.bp", BlueprintNames.saveName("trees/oak large.bp", null));
		assertEquals("Axiom MCP/oak_tree_large.bp", BlueprintNames.saveName(null, "Oak Tree (Large)"));
		// a name returned by an earlier save or by list_blueprints is not nested twice
		assertEquals("Axiom MCP/tree.bp", BlueprintNames.saveName("Axiom MCP/tree.bp", null));
		assertEquals("Axiom MCP/tree.bp", BlueprintNames.saveName("axiom mcp/tree", null));
	}

	@Test
	void namesThatTryToLeaveTheFolderAreRefused() {
		for (String bad : List.of("../user_blueprint", "../../evil", "/tmp/evil", "a/../../b", "C:/x", "trees\\\\x")) {
			assertThrows(InvalidSpecException.class, () -> BlueprintNames.saveName(bad, null), "should reject: " + bad);
		}
	}

	@Test
	void overwriteCannotReachTheUsersBlueprints(@TempDir Path library) throws IOException {
		Files.writeString(library.resolve("castle.bp"), "user");
		SafePaths.Resolved target = SafePaths.prepareWrite(library, BlueprintNames.saveName("castle", null), List.of(".bp"), true);
		SafePaths.write(target, true, tmp -> Files.writeString(tmp, "ai"));
		assertEquals("user", Files.readString(library.resolve("castle.bp")));
		assertEquals("ai", Files.readString(library.resolve("Axiom MCP/castle.bp")));
		assertTrue(target.path().startsWith(library.toRealPath().resolve(BlueprintNames.AI_FOLDER)));
	}
}
