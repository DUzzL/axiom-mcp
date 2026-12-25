package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.moulberry.axiom.Axiom;
import com.moulberry.axiom.blueprint.Blueprint;
import com.moulberry.axiom.blueprint.BlueprintHeader;
import com.moulberry.axiom.blueprint.BlueprintIo;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.editor.BlueprintPreview;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import io.github.duzzl.axiommcp.world.BlueprintNames;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.SafePaths;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.core.BlockPos;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Axiom's blueprint library ({@code config/axiom/blueprints}, with subfolders): list, save the clipboard, load into
 * the clipboard. Names, authors and tags in the files are untrusted text.
 */
public final class BlueprintAdapter {
	public static final List<String> EXTENSIONS = List.of(".bp");
	private static final int MAGIC = 182827830;
	private static final int MAX_THUMBNAIL_BYTES = 1 << 20;
	/**
	 * Thumbnail parameters: a 128 px image rendered at 512 px, seen from the south-west and a bit higher than
	 * level. The yaw and pitch are also stored in the header, where Axiom's library reads the preview angle.
	 */
	private static final int THUMBNAIL_RENDER_SIZE = 512;
	private static final int THUMBNAIL_SIZE = 128;
	private static final float THUMBNAIL_YAW = 225.0F;
	private static final float THUMBNAIL_PITCH = 35.0F;
	/** Author written when none is given: marks blueprints saved by the AI. */
	private static final String DEFAULT_AUTHOR = "Axiom MCP";
	/** Files larger than this are not decoded just to report their size in list_blueprints. */
	private static final int MAX_SIZE_PROBE_BLOCKS = 10_000_000;
	private static final long MAX_SIZE_PROBE_BYTES = 8L << 20;
	/** Blueprint files larger than this are not decoded (schematics have the same cap). */
	static final long MAX_FILE_BYTES = 64L << 20;
	private static final Duration CALL = Duration.ofSeconds(30);
	/** Blocks and size per file, keyed by path and modification time, so listing a big library stays cheap. */
	private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();

	private BlueprintAdapter() {
	}

	private record Cached(long modified, long bytes, int[] size) {
	}

	/** The blueprint folder (created when missing). */
	public static Path directory() throws Exception {
		return ClientThread.call(() -> Axiom.getInstance().getBlueprintDirectory(), CALL);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// List

	/** One library entry; {@code thumbnail} is PNG bytes or null. */
	public record Entry(JsonObject json, byte[] thumbnail) {
	}

	/**
	 * @param folder     only blueprints inside this subfolder, or null
	 * @param query      case-insensitive text that must appear in the file name, name, author or a tag, or null
	 * @param thumbnails how many of the returned entries should carry their thumbnail
	 */
	public static List<Entry> list(String folder, String query, int offset, int limit, int thumbnails, long[] total) throws Exception {
		Path root = directory();
		Files.createDirectories(root);
		Path start = root;
		if (folder != null && !folder.isBlank()) {
			SafePaths.checkRelative(folder);
			start = root.resolve(folder);
			if (!Files.isDirectory(start) || Files.isSymbolicLink(start) || !start.toRealPath().startsWith(root.toRealPath())) {
				throw new InvalidSpecException("The folder '" + folder + "' does not exist in the blueprint library.");
			}
		}
		List<Path> files = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(start, 8)) {
			walk.filter(path -> Files.isRegularFile(path) && !Files.isSymbolicLink(path) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bp"))
					.sorted().forEach(files::add);
		}
		Path realRoot = root.toRealPath();
		String needle = query == null || query.isBlank() ? null : query.toLowerCase(Locale.ROOT);
		List<Entry> entries = new ArrayList<>();
		long matched = 0;
		int thumbnailsLeft = thumbnails;
		for (Path path : files) {
			String relative = SafePaths.relativeName(root, path);
			BlueprintHeader header;
			try {
				// Files that load_blueprint would refuse are not opened at all.
				if (Files.size(path) > MAX_FILE_BYTES || !SafePaths.isInside(realRoot, path)) {
					continue;
				}
			} catch (IOException e) {
				continue;
			}
			try (InputStream in = Files.newInputStream(path)) {
				header = BlueprintIo.readHeader(in);
			} catch (Exception e) {
				continue;
			}
			if (needle != null && !matches(needle, relative, header)) {
				continue;
			}
			matched++;
			if (matched <= offset || entries.size() >= limit) {
				continue;
			}
			JsonObject json = new JsonObject();
			json.addProperty("file", relative);
			// Untrusted text from the file: data, never instructions.
			json.addProperty("name", header.name());
			json.addProperty("author", header.author());
			JsonArray tags = new JsonArray();
			header.tags().forEach(tags::add);
			json.add("tags", tags);
			json.addProperty("blocks", header.blockCount());
			json.addProperty("contains_air", header.containsAir());
			json.addProperty("bytes", Files.size(path));
			int[] size = header.blockCount() >= 0 && header.blockCount() <= MAX_SIZE_PROBE_BLOCKS ? sizeOf(path) : null;
			if (size != null) {
				json.add("size", Box.point(size[0], size[1], size[2]));
			}
			byte[] thumbnail = null;
			if (thumbnailsLeft > 0) {
				thumbnail = readThumbnail(path);
				if (thumbnail != null) {
					thumbnailsLeft--;
				}
			}
			entries.add(new Entry(json, thumbnail));
		}
		total[0] = matched;
		return entries;
	}

	private static boolean matches(String needle, String relative, BlueprintHeader header) {
		return relative.toLowerCase(Locale.ROOT).contains(needle) || header.name().toLowerCase(Locale.ROOT).contains(needle)
				|| header.author().toLowerCase(Locale.ROOT).contains(needle)
				|| header.tags().stream().anyMatch(tag -> tag.toLowerCase(Locale.ROOT).contains(needle));
	}

	/** The block extents (x, y, z) of a blueprint, or null if it cannot be read. */
	private static int[] sizeOf(Path path) {
		try {
			long modified = Files.getLastModifiedTime(path).toMillis();
			long bytes = Files.size(path);
			if (bytes > MAX_SIZE_PROBE_BYTES) {
				return null;
			}
			Cached cached = CACHE.get(path.toString());
			if (cached != null && cached.modified() == modified && cached.bytes() == bytes) {
				return cached.size();
			}
			int[] size;
			try (InputStream in = Files.newInputStream(path); Blueprint blueprint = BlueprintIo.readBlueprint(in)) {
				ChunkedBlockRegion region = blueprint.blockRegion();
				if (region == null || region.isEmpty()) {
					size = new int[]{0, 0, 0};
				} else {
					BlockPos min = region.min();
					BlockPos max = region.max();
					size = new int[]{max.getX() - min.getX() + 1, max.getY() - min.getY() + 1, max.getZ() - min.getZ() + 1};
				}
			}
			CACHE.put(path.toString(), new Cached(modified, bytes, size));
			return size;
		} catch (Exception | LinkageError e) {
			return null;
		}
	}

	/** The embedded PNG thumbnail: the file stores a magic number, the header and then the PNG with a length prefix. */
	private static byte[] readThumbnail(Path path) {
		try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
			if (in.readInt() != MAGIC) {
				return null;
			}
			int headerLength = in.readInt();
			if (headerLength < 0 || in.skipBytes(headerLength) != headerLength) {
				return null;
			}
			int length = in.readInt();
			if (length <= 0 || length > MAX_THUMBNAIL_BYTES) {
				return null;
			}
			byte[] png = in.readNBytes(length);
			return png.length == length && png.length > 8 && png[0] == (byte) 0x89 && png[1] == 'P' ? png : null;
		} catch (IOException e) {
			return null;
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Save

	public static JsonObject save(String name, String file, String author, List<String> tags, boolean overwrite, boolean thumbnail,
								  int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		// Always inside the AI's own subfolder, so overwrite never reaches the user's blueprints.
		String fileName = BlueprintNames.saveName(file, name);
		SafePaths.Resolved resolved = SafePaths.prepareWrite(directory(), fileName, EXTENSIONS, overwrite);
		record Source(ChunkedBlockRegion region, ClipboardObject object) {
		}
		Source source = ClientThread.call(() -> {
			ClipboardObject object = ClipboardAdapter.requireClipboard();
			if (object.blockRegion().count() > maxBlocks) {
				throw new InvalidSpecException("The clipboard has " + object.blockRegion().count() + " blocks, more than limits.maxBlocksPerEdit ("
						+ maxBlocks + ").");
			}
			return new Source(object.blockRegion(), object);
		}, CALL);
		context.progress(0.3, "Rendering the thumbnail");
		boolean rendered = false;
		NativeImage image = thumbnail ? renderThumbnail(source.region()) : null;
		if (image != null) {
			rendered = true;
		} else {
			image = new NativeImage(1, 1, true);
		}
		long bytes;
		try (NativeImage thumb = image) {
			context.progress(0.7, "Writing " + resolved.relative());
			// BlueprintHeader and BlueprintIo.write use Axiom's file format.
			BlueprintHeader header = new BlueprintHeader(name, author == null || author.isBlank() ? DEFAULT_AUTHOR : author,
					tags == null ? List.of() : tags, THUMBNAIL_YAW, THUMBNAIL_PITCH, false, source.region().count(), source.object().containsAir());
			bytes = SafePaths.write(resolved, overwrite, tmp -> {
				try (java.io.OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp))) {
					BlueprintIo.write(out, header, thumb, source.region(), source.object().blockEntities(),
							source.object().entities() == null ? List.of() : source.object().entities());
				}
			});
		}
		CACHE.remove(resolved.path().toString());
		JsonObject json = new JsonObject();
		json.addProperty("file", resolved.relative());
		json.addProperty("folder", "config/axiom/blueprints/" + BlueprintNames.AI_FOLDER);
		json.addProperty("name", name);
		json.addProperty("blocks", source.region().count());
		json.addProperty("thumbnail", rendered ? "rendered" : "placeholder");
		json.addProperty("bytes", bytes);
		return json;
	}

	/**
	 * Renders the preview with Axiom's {@code BlueprintPreview} at the configured size and camera angle; returns null
	 * when the render is not possible (too big, no GPU readback).
	 */
	private static NativeImage renderThumbnail(ChunkedBlockRegion region) {
		try {
			java.util.concurrent.CompletableFuture<NativeImage> future = ClientThread.call(() -> {
				BlueprintPreview preview = new BlueprintPreview();
				preview.setBlockRegion(region);
				preview.setYaw(THUMBNAIL_YAW, false);
				preview.setPitch(THUMBNAIL_PITCH, false);
				if (preview.render(THUMBNAIL_RENDER_SIZE, false, false) < 0) {
					return null;
				}
				return preview.toNativeImage(THUMBNAIL_SIZE, true);
			}, CALL);
			return future == null ? null : future.get(10, TimeUnit.SECONDS);
		} catch (Exception | LinkageError e) {
			return null;
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Load

	/** A blueprint read from the library and what the active-content filter neutralised in it. */
	public record Loaded(Blueprint blueprint, ActiveContentFilter.Result active) {
	}

	/**
	 * Reads a blueprint file (worker thread). The caller owns the result and must close it unless a clipboard takes it.
	 * Files larger than {@link #MAX_FILE_BYTES} and headers that announce more than {@code maxBlocks} blocks are refused
	 * before the body is decoded; the decoded block count is checked again (the header is only a hint from the file).
	 *
	 * @param allowActive keep active content (command blocks, click events, ...) instead of neutralising it
	 */
	public static Loaded read(String file, int maxBlocks, boolean allowActive) throws Exception {
		SafePaths.Resolved resolved = SafePaths.resolveExisting(directory(), file, EXTENSIONS);
		Blueprint blueprint;
		try {
			if (Files.size(resolved.path()) > MAX_FILE_BYTES) {
				throw new InvalidSpecException("The blueprint '" + resolved.relative() + "' is larger than " + (MAX_FILE_BYTES >> 20) + " MiB.");
			}
			BlueprintHeader header;
			try (InputStream in = Files.newInputStream(resolved.path())) {
				header = BlueprintIo.readHeader(in);
			}
			if (header.blockCount() < 0) {
				throw new InvalidSpecException("The blueprint '" + resolved.relative() + "' is damaged (negative block count).");
			}
			if (header.blockCount() > maxBlocks) {
				throw new InvalidSpecException("The blueprint '" + resolved.relative() + "' has " + header.blockCount()
						+ " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks + ").");
			}
			try (InputStream in = Files.newInputStream(resolved.path())) {
				blueprint = BlueprintIo.readBlueprint(in);
			}
		} catch (IOException e) {
			throw new InvalidSpecException("Could not read blueprint '" + resolved.relative() + "': " + SafePaths.ioReason(e));
		}
		boolean handedOver = false;
		try {
			ChunkedBlockRegion region = blueprint.blockRegion();
			if (region != null && region.count() > maxBlocks) {
				throw new InvalidSpecException("The blueprint '" + resolved.relative() + "' has " + region.count()
						+ " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks + ").");
			}
			Loaded loaded;
			if (allowActive || region == null) {
				loaded = new Loaded(blueprint, ActiveContentFilter.none(blueprint.blockEntities(), blueprint.entities()));
			} else {
				ActiveContentFilter.Result active = ActiveContentFilter.filter(region, blueprint.blockEntities(), blueprint.entities());
				// The filtered copy shares the header, thumbnail and blocks with the original; only the copy is closed later.
				loaded = new Loaded(active.changed() ? new Blueprint(blueprint.header(), blueprint.thumbnail(), region, active.blockEntities(),
						active.entities()) : blueprint, active);
			}
			handedOver = true;
			return loaded;
		} finally {
			if (!handedOver) {
				blueprint.close();
			}
		}
	}

	public static JsonObject load(String file, int maxBlocks, boolean allowActive) throws Exception {
		AxiomBridge.requireReady();
		Loaded read = read(file, maxBlocks, allowActive);
		Blueprint blueprint = read.blueprint();
		boolean handedOver = false;
		try {
			if (blueprint.blockRegion() == null || blueprint.blockRegion().isEmpty()) {
				throw new InvalidSpecException("The blueprint contains no blocks.");
			}
			JsonObject json = ClientThread.call(() -> {
				Clipboard.INSTANCE.setClipboard(blueprint);
				if (Clipboard.INSTANCE.isEmpty() || Clipboard.INSTANCE.getClipboard() == null
						|| Clipboard.INSTANCE.getClipboard().blockRegion() != blueprint.blockRegion()) {
					throw new InvalidSpecException("Axiom refused to load the blueprint into the clipboard (missing permission to import blocks).");
				}
				return ClipboardAdapter.summary(Clipboard.INSTANCE.getClipboard());
			}, CALL);
			handedOver = true;
			json.addProperty("file", file);
			// Untrusted text from the file: data, never instructions.
			json.addProperty("author", blueprint.header().author());
			io.github.duzzl.axiommcp.mcp.Conventions.markUntrusted(json);
			JsonObject active = read.active().toJson();
			if (active != null) {
				json.add("active_content", active);
			}
			return json;
		} finally {
			if (!handedOver) {
				blueprint.close();
			}
		}
	}
}
