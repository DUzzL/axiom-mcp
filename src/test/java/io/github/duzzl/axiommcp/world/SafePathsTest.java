package io.github.duzzl.axiommcp.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafePathsTest {
	private static final List<String> BP = List.of(".bp");

	@Test
	void acceptsPlainAndNestedNames() {
		assertEquals("tree.bp", SafePaths.checkName("tree.bp", BP));
		assertEquals("trees/oak large (2).bp", SafePaths.checkName("trees/oak large (2).bp", BP));
		assertEquals("Ärger/Büro.BP", SafePaths.checkName("Ärger/Büro.BP", BP));
	}

	@Test
	void rejectsTraversalAbsoluteAndOddNames() {
		for (String bad : new String[]{"../x.bp", "a/../x.bp", "/etc/x.bp", "C:/x.bp", "C:\\x.bp", "~/x.bp", "a\\b.bp", "a//b.bp", "a/.bp", ".hidden.bp",
				"trailing./x.bp", " space.bp", "a/b/", "x\0.bp", "x\n.bp", "", "   ", "con.bp", "NUL", "a:b.bp", "a*b.bp", "a?b.bp", "a<b.bp"}) {
			assertThrows(InvalidSpecException.class, () -> SafePaths.checkName(bad, BP), "should reject: " + bad);
		}
		assertThrows(InvalidSpecException.class, () -> SafePaths.checkName("x".repeat(250) + ".bp", BP));
		assertThrows(InvalidSpecException.class, () -> SafePaths.checkName(null, BP));
	}

	@Test
	void requiresAnAllowedExtensionAndABaseName() {
		assertThrows(InvalidSpecException.class, () -> SafePaths.checkName("tree.txt", BP));
		assertThrows(InvalidSpecException.class, () -> SafePaths.checkName(".bp", BP));
		assertEquals("a.schem", SafePaths.checkName("a.schem", List.of(".schem", ".nbt")));
	}

	@Test
	void resolvesExistingFilesInsideTheRoot(@TempDir Path root) throws IOException {
		Files.createDirectories(root.resolve("trees"));
		Files.writeString(root.resolve("trees/oak.bp"), "x");
		SafePaths.Resolved resolved = SafePaths.resolveExisting(root, "trees/oak.bp", BP);
		assertEquals("trees/oak.bp", resolved.relative());
		assertTrue(resolved.path().startsWith(root.toRealPath()));
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(root, "trees/missing.bp", BP));
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(root, "trees", BP));
	}

	@Test
	void rejectsSymbolicLinks(@TempDir Path root, @TempDir Path outside) throws IOException {
		Files.writeString(outside.resolve("secret.bp"), "secret");
		try {
			Files.createSymbolicLink(root.resolve("link.bp"), outside.resolve("secret.bp"));
			Files.createSymbolicLink(root.resolve("linked"), outside);
		} catch (UnsupportedOperationException | IOException e) {
			return; // no symbolic links on this file system
		}
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(root, "link.bp", BP));
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(root, "linked/secret.bp", BP));
		assertThrows(InvalidSpecException.class, () -> SafePaths.prepareWrite(root, "linked/new.bp", BP, true));
		assertThrows(InvalidSpecException.class, () -> SafePaths.prepareWrite(root, "link.bp", BP, true));
		assertTrue(Files.notExists(outside.resolve("new.bp")));
	}

	@Test
	void prepareWriteValidatesWithoutCreatingAnything(@TempDir Path root) throws IOException {
		SafePaths.Resolved resolved = SafePaths.prepareWrite(root, "a/b/new.bp", BP, false);
		assertEquals("a/b/new.bp", resolved.relative());
		// A refused or abandoned call leaves no folders behind
		assertFalse(Files.exists(root.resolve("a")));
		long bytes = SafePaths.write(resolved, false, tmp -> Files.writeString(tmp, "x"));
		assertEquals(1, bytes);
		assertTrue(Files.isRegularFile(root.resolve("a/b/new.bp")));
		InvalidSpecException exists = assertThrows(InvalidSpecException.class, () -> SafePaths.prepareWrite(root, "a/b/new.bp", BP, false));
		assertTrue(exists.getMessage().contains("overwrite"));
		SafePaths.Resolved again = SafePaths.prepareWrite(root, "a/b/new.bp", BP, true);
		SafePaths.write(again, true, tmp -> Files.writeString(tmp, "yy"));
		assertEquals("yy", Files.readString(root.resolve("a/b/new.bp")));
		Files.writeString(root.resolve("plain"), "x");
		assertThrows(InvalidSpecException.class, () -> SafePaths.prepareWrite(root, "plain/inside.bp", BP, true));
		try (var files = Files.list(root.resolve("a/b"))) {
			assertEquals(1, files.count(), "no temporary file is left behind");
		}
	}

	@Test
	void writeWithoutOverwriteNeverReplacesAFileThatAppearedMeanwhile(@TempDir Path root) throws IOException {
		SafePaths.Resolved first = SafePaths.prepareWrite(root, "race.bp", BP, false);
		SafePaths.Resolved second = SafePaths.prepareWrite(root, "race.bp", BP, false);
		SafePaths.write(first, false, tmp -> Files.writeString(tmp, "first"));
		InvalidSpecException refused = assertThrows(InvalidSpecException.class,
				() -> SafePaths.write(second, false, tmp -> Files.writeString(tmp, "second")));
		assertTrue(refused.getMessage().contains("already exists"));
		assertEquals("first", Files.readString(root.resolve("race.bp")));
		try (var files = Files.list(root)) {
			assertEquals(1, files.count(), "the refused write removed its temporary file");
		}
	}

	@Test
	void writeRemovesStaleTemporaryFilesOnly(@TempDir Path root) throws IOException {
		Path stale = root.resolve(SafePaths.TEMP_PREFIX + "old" + SafePaths.TEMP_SUFFIX);
		Path fresh = root.resolve(SafePaths.TEMP_PREFIX + "new" + SafePaths.TEMP_SUFFIX);
		Path other = root.resolve("other.tmp");
		for (Path path : List.of(stale, fresh, other)) {
			Files.writeString(path, "x");
		}
		long old = System.currentTimeMillis() - SafePaths.STALE_TEMP_AGE.toMillis() - 60_000;
		Files.setLastModifiedTime(stale, java.nio.file.attribute.FileTime.fromMillis(old));
		Files.setLastModifiedTime(other, java.nio.file.attribute.FileTime.fromMillis(old));
		SafePaths.write(SafePaths.prepareWrite(root, "x.bp", BP, false), false, tmp -> Files.writeString(tmp, "x"));
		assertFalse(Files.exists(stale));
		assertTrue(Files.exists(fresh), "a temporary file of a write in progress stays");
		assertTrue(Files.exists(other), "files that are not ours stay");
	}

	@Test
	void sessionLimitsRefuseFurtherWrites() {
		SafePaths.SessionLimits limits = new SafePaths.SessionLimits();
		for (int i = 0; i < SafePaths.SessionLimits.MAX_FILES; i++) {
			limits.reserve("f.bp");
		}
		assertThrows(InvalidSpecException.class, () -> limits.reserve("f.bp"));
		SafePaths.SessionLimits bytes = new SafePaths.SessionLimits();
		bytes.written(SafePaths.SessionLimits.MAX_BYTES);
		assertThrows(InvalidSpecException.class, () -> bytes.reserve("f.bp"));
	}

	@Test
	void windowsReservedNamesWithSuperscriptDigitsAreRefused() {
		// Windows treats COM¹-COM³ and LPT¹-LPT³ as devices
		for (String bad : List.of("COM\u00b9.bp", "com\u00b2.bp", "LPT\u00b3.bp", "trees/lpt\u00b9.bp", "COM1.bp", "nul.bp")) {
			assertThrows(InvalidSpecException.class, () -> SafePaths.checkName(bad, BP), "should reject: " + bad);
		}
		assertEquals("COM10.bp", SafePaths.checkName("COM10.bp", BP));
		assertEquals("tower\u00b2.bp", SafePaths.checkName("tower\u00b2.bp", BP));
	}

	@Test
	void fontsUseTheSameRulesAndASizeCap(@TempDir Path tempDir) throws Exception {
		// draw_text fonts go through these rules too
		List<String> ttf = List.of(".ttf");
		Path fonts = tempDir.resolve("fonts");
		Files.createDirectories(fonts.resolve("sub"));
		Path validFont = fonts.resolve("myfont.ttf");
		Files.writeString(validFont, "fake-ttf");
		Files.writeString(fonts.resolve("sub/nested.ttf"), "fake-ttf");
		Path outside = tempDir.resolve("secret.ttf");
		Files.writeString(outside, "secret");
		assertEquals(validFont.toRealPath(), SafePaths.resolveExisting(fonts, "myfont.ttf", ttf, 1024).path());
		assertEquals("sub/nested.ttf", SafePaths.resolveExisting(fonts, "sub/nested.ttf", ttf, 1024).relative());
		for (String bad : List.of("../secret.ttf", "/etc/passwd.ttf", "sub\\nested.ttf", "myfont.otf", "missing.ttf", "C:/x.ttf")) {
			assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(fonts, bad, ttf, 1024), "should reject: " + bad);
		}
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(fonts, "myfont.ttf", ttf, 4));
		try {
			Files.createSymbolicLink(fonts.resolve("link.ttf"), outside);
		} catch (UnsupportedOperationException | IOException e) {
			return;
		}
		assertThrows(InvalidSpecException.class, () -> SafePaths.resolveExisting(fonts, "link.ttf", ttf, 1024));
	}

	@Test
	void ioErrorsAreDescribedWithoutAbsolutePaths() {
		String home = System.getProperty("user.home");
		String noSuch = SafePaths.ioReason(new java.nio.file.NoSuchFileException(home + "/secret/game/config/axiom/blueprints/x.bp"));
		assertEquals("not found ('x.bp')", noSuch);
		String denied = SafePaths.ioReason(new java.nio.file.AccessDeniedException("/Users/someone/game/exports", null, null));
		assertEquals("access denied ('exports')", denied);
		String other = SafePaths.ioReason(new java.nio.file.FileSystemException("/Users/someone/a.bp", null, "Disk full"));
		assertEquals("Disk full ('a.bp')", other);
		String plain = SafePaths.ioReason(new IOException("broken stream at " + home + "/x"));
		assertFalse(plain.contains(home), plain);
	}

	@Test
	void slugsAreFileSafe() {
		assertEquals("oak_tree_large", SafePaths.slug("Oak Tree (Large)!"));
		assertEquals("unnamed", SafePaths.slug("///"));
		assertTrue(SafePaths.slug("x".repeat(300)).length() <= 80);
	}

	@Test
	void insideMeansTheRealLocation(@TempDir Path root, @TempDir Path outside) throws IOException {
		Path real = root.toRealPath();
		Path file = Files.writeString(root.resolve("a.bp"), "a");
		Files.writeString(outside.resolve("b.bp"), "b");
		assertTrue(SafePaths.isInside(real, file));
		try {
			Files.createSymbolicLink(root.resolve("linked"), outside);
		} catch (UnsupportedOperationException | IOException e) {
			return; // no symbolic links on this file system
		}
		assertFalse(SafePaths.isInside(real, root.resolve("linked/b.bp")));
	}
}
