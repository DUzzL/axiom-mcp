package io.github.duzzl.axiommcp.world;

import io.github.duzzl.mcpcore.text.IoErrors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;

/**
 * File names from tool arguments: only a relative name inside a fixed folder is accepted. Absolute paths,
 * {@code ..}, backslashes, hidden or odd names and symbolic links are rejected, and the resolved real path must stay
 * inside the folder. Validation ({@link #checkName}, {@link #resolveExisting}, {@link #prepareWrite}) never creates or
 * changes anything except the fixed root folder itself; {@link #write} creates the missing parent folders, writes a
 * temporary file and moves it into place. The single implementation of these rules for every file tool (blueprints,
 * schematics, exports, fonts).
 */
public final class SafePaths {
	public static final int MAX_NAME_LENGTH = 200;

	private SafePaths() {
	}

	/** A validated file inside a folder. */
	public record Resolved(Path root, Path path, String relative) {
	}

	/**
	 * Validates the shape of a relative name and returns it with forward slashes.
	 *
	 * @param extensions allowed extensions in lower case including the dot, e.g. {@code ".bp"}; the name must end with one
	 * @throws InvalidSpecException with a message for the model
	 */
	public static String checkName(String name, List<String> extensions) {
		String text = checkRelative(name);
		String lower = text.toLowerCase(Locale.ROOT);
		for (String extension : extensions) {
			if (lower.endsWith(extension) && lower.length() > extension.length()) {
				return text;
			}
		}
		throw new InvalidSpecException("File name '" + text + "' must end with " + String.join(" or ", extensions) + ".");
	}

	/** Validates a relative path (a file or folder name) without an extension rule. */
	public static String checkRelative(String name) {
		if (name == null || name.isBlank()) {
			throw new InvalidSpecException("A file name is required.");
		}
		if (name.length() > MAX_NAME_LENGTH) {
			throw new InvalidSpecException("File name is longer than " + MAX_NAME_LENGTH + " characters.");
		}
		if (name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0 || name.chars().anyMatch(c -> c < 32 || c == 127)) {
			throw new InvalidSpecException("File name must not contain backslashes or control characters; use / between folders.");
		}
		if (name.startsWith("/") || name.matches("^[A-Za-z]:.*") || name.startsWith("~")) {
			throw new InvalidSpecException("File name must be relative to the tool's folder, not an absolute path.");
		}
		for (String segment : name.split("/", -1)) {
			if (segment.isEmpty()) {
				throw new InvalidSpecException("File name has an empty path segment (double or trailing slash).");
			}
			if (segment.equals(".") || segment.equals("..")) {
				throw new InvalidSpecException("File name must not contain '.' or '..' segments.");
			}
			if (segment.startsWith(".") || segment.endsWith(".") || segment.endsWith(" ") || segment.startsWith(" ")) {
				throw new InvalidSpecException("File name segments must not start or end with a dot or space ('" + segment + "').");
			}
			if (!segment.matches("[\\p{L}\\p{N} _\\-.()\\[\\]+,'!&#]+")) {
				throw new InvalidSpecException("File name segment '" + segment + "' has characters that are not allowed; use letters, "
						+ "digits, space and _-.()[]+,'!&#.");
			}
			// Windows also reserves COM and LPT with the superscript digits 1-3.
			if (segment.toUpperCase(Locale.ROOT).matches("(CON|PRN|AUX|NUL|COM[0-9\u00b9\u00b2\u00b3]|LPT[0-9\u00b9\u00b2\u00b3])(\\..*)?")) {
				throw new InvalidSpecException("File name segment '" + segment + "' is reserved.");
			}
		}
		return name;
	}

	/**
	 * Resolves an existing regular file inside {@code root}.
	 *
	 * @throws InvalidSpecException when the name is invalid, the file does not exist, or a link is involved
	 */
	public static Resolved resolveExisting(Path root, String name, List<String> extensions) {
		return resolveExisting(root, name, extensions, Long.MAX_VALUE);
	}

	/**
	 * Resolves an existing regular file inside {@code root} that is at most {@code maxBytes} long.
	 *
	 * @throws InvalidSpecException when the name is invalid, the file does not exist or is too large, or a link is involved
	 */
	public static Resolved resolveExisting(Path root, String name, List<String> extensions, long maxBytes) {
		String relative = checkName(name, extensions);
		Path real = realRoot(root);
		Path path = real;
		for (String segment : relative.split("/")) {
			path = path.resolve(segment);
			if (Files.isSymbolicLink(path)) {
				throw new InvalidSpecException("'" + relative + "' goes through a symbolic link, which is not allowed.");
			}
		}
		if (!Files.isRegularFile(path)) {
			throw new InvalidSpecException("File '" + relative + "' does not exist in " + describe(root) + ".");
		}
		checkInside(real, path, relative);
		try {
			if (Files.size(path) > maxBytes) {
				throw new InvalidSpecException("File '" + relative + "' is larger than " + (maxBytes >> 20) + " MiB.");
			}
		} catch (IOException e) {
			throw new InvalidSpecException("Could not read '" + relative + "': " + ioReason(e));
		}
		return new Resolved(real, path, relative);
	}

	/**
	 * Validates a file that is about to be written: no link on the way, every existing segment but the last is a
	 * folder, and an existing file is only accepted with {@code overwrite}. Creates nothing (except the root); the
	 * missing folders are created by {@link #write}.
	 *
	 * @param overwrite whether an existing file may be replaced
	 */
	public static Resolved prepareWrite(Path root, String name, List<String> extensions, boolean overwrite) {
		String relative = checkName(name, extensions);
		Path real = realRoot(root);
		walkForWrite(real, relative);
		Path path = real.resolve(relative);
		checkInside(real, path, relative);
		if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
			if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
				throw new InvalidSpecException("'" + relative + "' exists and is not a file.");
			}
			if (!overwrite) {
				throw new InvalidSpecException("File '" + relative + "' already exists in " + describe(root)
						+ ". Pick another name or pass overwrite:true to replace it.");
			}
		}
		return new Resolved(real, path, relative);
	}

	/** Checks the segments of a name to be written; with {@code create} also creates the missing folders. */
	private static void walkForWrite(Path realRoot, String relative) {
		walkForWrite(realRoot, relative, false);
	}

	private static void walkForWrite(Path realRoot, String relative, boolean create) {
		String[] segments = relative.split("/");
		Path path = realRoot;
		try {
			for (int i = 0; i < segments.length; i++) {
				path = path.resolve(segments[i]);
				if (Files.isSymbolicLink(path)) {
					throw new InvalidSpecException("'" + relative + "' goes through a symbolic link, which is not allowed.");
				}
				if (i == segments.length - 1) {
					break;
				}
				if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
					if (create) {
						Files.createDirectory(path);
					}
				} else if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
					throw new InvalidSpecException("'" + String.join("/", java.util.Arrays.copyOfRange(segments, 0, i + 1)) + "' is a file, not a folder.");
				}
			}
		} catch (IOException e) {
			throw new InvalidSpecException("Could not create the folder for '" + relative + "': " + ioReason(e));
		}
	}

	/** Writes the content of a file into the temporary file it is given. */
	@FunctionalInterface
	public interface Content {
		void writeTo(Path temporary) throws IOException;
	}

	/**
	 * Writes a file validated by {@link #prepareWrite}: creates the missing parent folders (never through a link),
	 * removes stale temporary files of earlier crashed writes in that folder, writes a fresh temporary file and moves it
	 * into place. The final existence check and the move happen under one lock, so two saves of the same new name cannot
	 * both succeed without {@code overwrite}. Counts against the per-session write limits.
	 *
	 * @return the size of the written file in bytes
	 */
	public static long write(Resolved target, boolean overwrite, Content content) {
		walkForWrite(target.root(), target.relative(), true);
		checkInside(target.root(), target.path(), target.relative());
		Path folder = target.path().getParent();
		removeStaleTemporaryFiles(folder);
		SESSION.reserve(target.relative());
		Path tmp = null;
		try {
			// A fresh temporary file in the target folder (never an existing file or link), moved into place when complete.
			tmp = Files.createTempFile(folder, TEMP_PREFIX, TEMP_SUFFIX);
			content.writeTo(tmp);
			long bytes = Files.size(tmp);
			synchronized (WRITE_LOCK) {
				if (Files.isSymbolicLink(target.path())) {
					throw new InvalidSpecException("'" + target.relative() + "' became a symbolic link, which is not allowed.");
				}
				if (Files.exists(target.path(), LinkOption.NOFOLLOW_LINKS) && !overwrite) {
					throw new InvalidSpecException("File '" + target.relative() + "' already exists. Pick another name or pass overwrite:true to replace it.");
				}
				if (overwrite) {
					Files.move(tmp, target.path(), StandardCopyOption.REPLACE_EXISTING);
				} else {
					Files.move(tmp, target.path());
				}
			}
			SESSION.written(bytes);
			return bytes;
		} catch (IOException e) {
			throw new InvalidSpecException("Could not write '" + target.relative() + "': " + ioReason(e));
		} finally {
			if (tmp != null) {
				try {
					Files.deleteIfExists(tmp);
				} catch (IOException ignored) {
					// best effort: removed by the stale file clean-up of a later write
				}
			}
		}
	}

	static final String TEMP_PREFIX = ".axiommcp-";
	static final String TEMP_SUFFIX = ".tmp";
	/** Temporary files older than this are left over from a crash (a write takes seconds). */
	static final java.time.Duration STALE_TEMP_AGE = java.time.Duration.ofHours(1);
	private static final Object WRITE_LOCK = new Object();

	/** Deletes our own temporary files older than {@link #STALE_TEMP_AGE} in one folder (not recursive, never links). */
	static int removeStaleTemporaryFiles(Path folder) {
		int removed = 0;
		long cutoff = System.currentTimeMillis() - STALE_TEMP_AGE.toMillis();
		try (var files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				String name = file.getFileName().toString();
				if (name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
						&& Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis() < cutoff) {
					Files.deleteIfExists(file);
					removed++;
				}
			}
		} catch (IOException ignored) {
			// best effort
		}
		return removed;
	}

	/**
	 * Limits on what the file tools may write during one game session: a model in a loop can
	 * otherwise fill the disk slowly, each file bounded only by limits.maxBlocksPerEdit.
	 */
	public static final class SessionLimits {
		public static final int MAX_FILES = 2_000;
		public static final long MAX_BYTES = 8L << 30;
		private int files;
		private long bytes;

		synchronized void reserve(String relative) {
			if (files >= MAX_FILES || bytes >= MAX_BYTES) {
				throw new InvalidSpecException("Not writing '" + relative + "': this game session already wrote " + files + " files ("
						+ (bytes >> 20) + " MiB), the limit is " + MAX_FILES + " files or " + (MAX_BYTES >> 30) + " GiB. Restart the game to reset it.");
			}
			files++;
		}

		synchronized void written(long size) {
			bytes += size;
		}
	}

	static final SessionLimits SESSION = new SessionLimits();

	/**
	 * A description of a file system error without absolute paths: Java's file exceptions put the
	 * full path into their message, which would show the game directory and the OS user name to the model.
	 */
	public static String ioReason(IOException e) {
		return IoErrors.reason(e);
	}

	/** The folder's real path; the folder is created when it does not exist yet. */
	private static Path realRoot(Path root) {
		try {
			Files.createDirectories(root);
			return root.toRealPath();
		} catch (IOException e) {
			throw new InvalidSpecException("Folder " + describe(root) + " is not accessible: " + ioReason(e));
		}
	}

	/** Whether an existing file or folder really lies below {@code realRoot}, links and Windows junctions resolved. */
	public static boolean isInside(Path realRoot, Path existing) throws IOException {
		return existing.toRealPath().startsWith(realRoot);
	}

	private static void checkInside(Path realRoot, Path path, String relative) {
		Path normalized = path.toAbsolutePath().normalize();
		if (!normalized.startsWith(realRoot)) {
			throw new InvalidSpecException("'" + relative + "' resolves outside the allowed folder.");
		}
		try {
			// For a new file its folder decides: Windows junctions are not reported as symbolic links.
			Path existing = path;
			while (!Files.exists(existing)) {
				existing = existing.getParent();
			}
			if (!isInside(realRoot, existing)) {
				throw new InvalidSpecException("'" + relative + "' resolves outside the allowed folder.");
			}
		} catch (IOException e) {
			throw new InvalidSpecException("Could not check '" + relative + "': " + ioReason(e));
		}
	}

	private static String describe(Path root) {
		return "the " + root.getFileName() + " folder";
	}

	/** The relative name with forward slashes for a path below the root. */
	public static String relativeName(Path root, Path file) {
		return root.relativize(file).toString().replace('\\', '/');
	}

	/** A file name for a display name: lower-case letters, digits and underscores. */
	public static String slug(String name) {
		String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "");
		return slug.isEmpty() ? "unnamed" : slug.length() > 80 ? slug.substring(0, 80) : slug;
	}
}
