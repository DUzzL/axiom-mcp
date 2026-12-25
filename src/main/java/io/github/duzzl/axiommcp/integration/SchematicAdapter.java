package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.editor.schematic.SchematicLoader;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.vanilla_structure_file.VanillaStructureHelper;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.SafePaths;
import io.github.duzzl.axiommcp.world.SpongeSchematic;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * Schematic files: import {@code .schem} / {@code .litematic} / {@code .schematic} from {@code <game dir>/schematics}
 * into Axiom's clipboard, export the clipboard as Sponge {@code .schem} or vanilla {@code .nbt} structure into
 * {@code <game dir>/axiommcp/exports}. File names follow {@link SafePaths}.
 *
 * <p>Sponge {@code .schem} export writes the public Sponge Schematic v2 format directly rather than invoking Axiom's
 * UI exporter.
 */
public final class SchematicAdapter {
	public static final List<String> IMPORT_EXTENSIONS = List.of(".schem", ".litematic", ".schematic");
	public static final List<String> EXPORT_EXTENSIONS = List.of(".schem", ".nbt");
	private static final long MAX_FILE_BYTES = 64L << 20;
	/** Memory the NBT reader may use before the block estimate is known (a 2M-block schematic needs far less). */
	private static final long MAX_NBT_BYTES = 128L << 20;
	private static final Duration CALL = Duration.ofSeconds(30);

	private SchematicAdapter() {
	}

	public static Path schematicsDir() {
		return FabricLoader.getInstance().getGameDir().resolve("schematics");
	}

	public static Path exportsDir() {
		return FabricLoader.getInstance().getGameDir().resolve("axiommcp").resolve("exports");
	}

	/** The schematic files that can be imported (relative names, newest first, at most {@code limit}). */
	public static JsonArray listImportable(int limit) throws IOException {
		Path root = schematicsDir();
		JsonArray files = new JsonArray();
		if (!Files.isDirectory(root)) {
			return files;
		}
		Path realRoot = root.toRealPath();
		try (Stream<Path> walk = Files.walk(root, 6)) {
			walk.filter(Files::isRegularFile).filter(path -> readable(realRoot, path)).filter(path -> !Files.isSymbolicLink(path)).filter(path -> importableName(root, path))
					.filter(path -> IMPORT_EXTENSIONS.stream().anyMatch(ext -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(ext)))
					.sorted((a, b) -> Long.compare(b.toFile().lastModified(), a.toFile().lastModified())).limit(limit)
					.forEach(path -> {
						JsonObject entry = new JsonObject();
						entry.addProperty("file", SafePaths.relativeName(root, path));
						entry.addProperty("bytes", path.toFile().length());
						files.add(entry);
					});
		}
		return files;
	}

	/** Whether import_schematic would open the file: not one that a Windows junction leads to outside the folder. */
	private static boolean readable(Path realRoot, Path path) {
		try {
			return SafePaths.isInside(realRoot, path);
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Whether import_schematic accepts this file's name: names it would refuse are not listed, so odd or long file names
	 * (possibly text meant for the model) never reach the result.
	 */
	private static boolean importableName(Path root, Path path) {
		try {
			SafePaths.checkName(SafePaths.relativeName(root, path), IMPORT_EXTENSIONS);
			return true;
		} catch (InvalidSpecException e) {
			return false;
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Import

	/** @param allowActive keep active content (command blocks, click events, ...) instead of neutralising it */
	public static JsonObject importSchematic(String file, int maxBlocks, boolean allowActive, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		SafePaths.Resolved resolved = SafePaths.resolveExisting(schematicsDir(), file, IMPORT_EXTENSIONS);
		if (Files.size(resolved.path()) > MAX_FILE_BYTES) {
			throw new InvalidSpecException("The file is larger than " + (MAX_FILE_BYTES >> 20) + " MiB.");
		}
		context.progress(0.1, "Reading " + resolved.relative());
		CompoundTag root = NbtIo.readCompressed(resolved.path(), NbtAccounter.create(MAX_NBT_BYTES));
		// Sponge v3 wraps everything in a single "Schematic" compound.
		if (root.size() == 1 && root.contains("Schematic") && root.getCompound("Schematic").isPresent()) {
			root = root.getCompound("Schematic").get();
		}
		long estimate = SpongeSchematic.estimateBlocks(width(root), height(root), length(root), litematicRegionVolume(root));
		if (estimate > maxBlocks) {
			throw new InvalidSpecException("The schematic holds about " + estimate + " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Import is refused so the game does not run out of memory.");
		}
		context.checkCancelled();
		context.progress(0.3, "Decoding blocks");
		ClipboardObject object;
		try {
			// Legacy files also carry a "Blocks" array, so the format keys are tested in this order only.
			if (root.contains("Regions")) {
				object = SchematicLoader.loadLitematic(root);
			} else if (root.contains("Version")) {
				object = SchematicLoader.loadSponge(root);
			} else if (root.contains("Materials")) {
				object = SchematicLoader.loadLegacy(root);
			} else if (root.contains("Palette")) {
				object = SchematicLoader.loadSponge(root);
			} else {
				throw new InvalidSpecException("Unknown schematic format: expected Sponge (.schem), Litematica (.litematic) or legacy (.schematic).");
			}
		} catch (InvalidSpecException e) {
			throw e;
		} catch (RuntimeException e) {
			// SchematicLoadException and anything a damaged file makes the loaders throw (missing tags, short arrays, bad block ids)
			throw new InvalidSpecException("Axiom could not load the schematic: " + io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
		if (object.blockRegion() == null || object.blockRegion().isEmpty()) {
			throw new InvalidSpecException("The schematic contains no blocks.");
		}
		// The header sizes are only a hint from the file: check what was really decoded.
		if (object.blockRegion().count() > maxBlocks) {
			throw new InvalidSpecException("The schematic has " + object.blockRegion().count() + " blocks, more than limits.maxBlocksPerEdit ("
					+ maxBlocks + ").");
		}
		context.checkCancelled();
		ActiveContentFilter.Result active = allowActive ? ActiveContentFilter.none(object.blockEntities(), object.entities())
				: ActiveContentFilter.filter(object.blockRegion(), object.blockEntities(), object.entities());
		ClipboardObject loaded = object;
		JsonObject json = ClientThread.call(() -> {
			if (active.changed()) {
				Clipboard.INSTANCE.setClipboard(loaded.blockRegion(), active.blockEntities(), active.entities(), loaded.name() == null ? "" : loaded.name(),
						loaded.preferredYaw(), loaded.containsAir());
			} else {
				Clipboard.INSTANCE.setClipboard(loaded);
			}
			return ClipboardAdapter.summary(Clipboard.INSTANCE.getClipboard());
		}, CALL);
		JsonObject neutralised = active.toJson();
		if (neutralised != null) {
			json.add("active_content", neutralised);
		}
		json.addProperty("file", resolved.relative());
		io.github.duzzl.axiommcp.mcp.Conventions.markUntrusted(json);
		json.addProperty("note", "The schematic is in the clipboard. Schematics contain their air, so paste with paste_air:false to keep the "
				+ "surroundings, or true to carve the exact shape.");
		return json;
	}

	/** The dimensions are unsigned shorts in Sponge files; a signed read would turn 40000 into a negative number. */
	private static int width(CompoundTag root) {
		return root.getShortOr("Width", (short) 0) & 0xFFFF;
	}

	private static int height(CompoundTag root) {
		return root.getShortOr("Height", (short) 0) & 0xFFFF;
	}

	private static int length(CompoundTag root) {
		return root.getShortOr("Length", (short) 0) & 0xFFFF;
	}

	/** Sum of the region volumes of a litematic file, or -1 for other formats. */
	private static long litematicRegionVolume(CompoundTag root) {
		if (!root.contains("Regions")) {
			return -1;
		}
		List<int[]> sizes = new java.util.ArrayList<>();
		CompoundTag regions = root.getCompoundOrEmpty("Regions");
		for (String name : regions.keySet()) {
			CompoundTag size = regions.getCompoundOrEmpty(name).getCompoundOrEmpty("Size");
			sizes.add(new int[]{size.getIntOr("x", 0), size.getIntOr("y", 0), size.getIntOr("z", 0)});
		}
		return SpongeSchematic.litematicVolume(sizes);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Export

	/**
	 * @param maxVolume the largest bounding box (width x height x length) a .schem export may have: the writer visits
	 *                  every position of it, so a sparse clipboard (two parts far apart, an upscaled copy) is refused
	 */
	public static JsonObject export(String file, String author, String name, boolean overwrite, int maxBlocks, long maxVolume,
									JobContext context) throws Exception {
		AxiomBridge.requireReady();
		SafePaths.Resolved resolved = SafePaths.prepareWrite(exportsDir(), file, EXPORT_EXTENSIONS, overwrite);
		boolean structure = resolved.relative().toLowerCase(java.util.Locale.ROOT).endsWith(".nbt");
		record Source(ClipboardObject object, CompoundTag structureNbt) {
		}
		Source source = ClientThread.call(() -> {
			ClipboardObject object = ClipboardAdapter.requireClipboard();
			if (object.blockRegion().count() > maxBlocks) {
				throw new InvalidSpecException("The clipboard has " + object.blockRegion().count() + " blocks, more than limits.maxBlocksPerEdit ("
						+ maxBlocks + ").");
			}
			BlockPos min = object.blockRegion().min();
			BlockPos max = object.blockRegion().max();
			long volume = new io.github.duzzl.axiommcp.world.Box(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ()).volume();
			if (volume > maxVolume) {
				throw new InvalidSpecException("The clipboard's bounding box has " + volume + " positions (" + (max.getX() - min.getX() + 1) + " x "
						+ (max.getY() - min.getY() + 1) + " x " + (max.getZ() - min.getZ() + 1) + "), more than " + maxVolume + " can be exported: "
						+ "the file stores every position of the box. Its blocks are spread far apart; copy smaller parts.");
			}
			return new Source(object, structure ? VanillaStructureHelper.toStructureNbt(object) : null);
		}, CALL);
		context.progress(0.4, "Writing " + resolved.relative());
		JsonObject json = new JsonObject();
		CompoundTag schematic = structure ? null : sponge(source.object().blockRegion(), source.object().blockEntities(), name, author, context);
		long bytes = SafePaths.write(resolved, overwrite, tmp -> {
			if (structure) {
				NbtIo.writeCompressed(source.structureNbt(), tmp);
			} else {
				try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))) {
					out.writeByte(Tag.TAG_COMPOUND);
					out.writeUTF("Schematic");
					schematic.write(out);
				}
			}
		});
		if (!structure && source.object().entities() != null && !source.object().entities().isEmpty()) {
			json.addProperty("note", "Entities are not part of .schem exports; use .nbt to keep them.");
		}
		json.addProperty("file", resolved.relative());
		json.addProperty("folder", "<game dir>/axiommcp/exports");
		json.addProperty("format", structure ? "nbt" : "schem");
		json.addProperty("bytes", bytes);
		json.addProperty("blocks", source.object().blockRegion().count());
		return json;
	}

	/**
	 * Encodes a region in the public Sponge Schematic Specification (version 2) format: Version, DataVersion, Metadata,
	 * Width/Height/Length (unsigned shorts), Offset, Palette + PaletteMax, BlockData (varints, index
	 * {@code x + z * Width + y * Width * Length}) and BlockEntities (each with Pos relative to the schematic, Id and the
	 * block entity's own data next to them). Positions without a block are written as air.
	 *
	 * @param name   stored in Metadata.Name when not blank
	 * @param author stored in Metadata.Author when not blank (no default)
	 */
	static CompoundTag sponge(ChunkedBlockRegion region, Long2ObjectMap<CompressedBlockEntity> blockEntities, String name, String author,
							  JobContext context) {
		BlockPos min = region.min();
		BlockPos max = region.max();
		int width = max.getX() - min.getX() + 1;
		int height = max.getY() - min.getY() + 1;
		int length = max.getZ() - min.getZ() + 1;
		SpongeSchematic.checkSize(width, height, length);
		Map<BlockState, Integer> indexOf = new java.util.HashMap<>();
		Map<String, Integer> palette = new LinkedHashMap<>();
		SpongeSchematic.VarIntWriter data = new SpongeSchematic.VarIntWriter((int) Math.min(Integer.MAX_VALUE - 16, (long) width * height * length));
		BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
		for (int y = min.getY(); y <= max.getY(); y++) {
			if (context != null) {
				context.checkCancelled();
			}
			for (int z = min.getZ(); z <= max.getZ(); z++) {
				for (int x = min.getX(); x <= max.getX(); x++) {
					BlockState state = region.getBlockStateOrAir(x, y, z);
					Integer index = indexOf.get(state);
					if (index == null) {
						String key = BlockStateParser.serialize(state == null ? air : state);
						index = palette.computeIfAbsent(key, k -> palette.size());
						indexOf.put(state, index);
					}
					data.write(index);
				}
			}
		}
		CompoundTag root = new CompoundTag();
		root.putInt("Version", 2);
		root.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
		root.put("Metadata", metadata(name, author));
		root.putShort("Width", (short) width);
		root.putShort("Height", (short) height);
		root.putShort("Length", (short) length);
		root.put("Offset", new IntArrayTag(new int[]{0, 0, 0}));
		CompoundTag paletteTag = new CompoundTag();
		palette.forEach(paletteTag::putInt);
		root.put("Palette", paletteTag);
		root.putInt("PaletteMax", palette.size());
		root.putByteArray("BlockData", data.toByteArray());
		root.put("BlockEntities", blockEntityList(region, blockEntities, min));
		return root;
	}

	/** Metadata compound: Name and Author (keys from the spec) when given, the creation time and our generator key. */
	private static CompoundTag metadata(String name, String author) {
		CompoundTag metadata = new CompoundTag();
		if (name != null && !name.isBlank()) {
			metadata.putString("Name", name);
		}
		if (author != null && !author.isBlank()) {
			metadata.putString("Author", author);
		}
		metadata.putLong("Date", System.currentTimeMillis());
		metadata.putString("Generator", "Axiom MCP");
		return metadata;
	}

	/** Keys a saved block entity may carry that the schematic stores in its own fields instead. */
	private static final List<String> POSITION_KEYS = List.of("x", "y", "z", "id", "keepPacked");

	/**
	 * The BlockEntities list, sorted by position (y, then z, then x) so equal clipboards give equal files. Each entry is
	 * the block entity's data without its world position and id, plus Pos (relative to the schematic's minimum corner)
	 * and Id (the block entity type). Entries whose block has no block entity type are left out.
	 */
	private static ListTag blockEntityList(ChunkedBlockRegion region, Long2ObjectMap<CompressedBlockEntity> blockEntities, BlockPos min) {
		ListTag list = new ListTag();
		if (blockEntities == null || blockEntities.isEmpty()) {
			return list;
		}
		long[] positions = blockEntities.keySet().toLongArray();
		java.util.Arrays.sort(positions);
		Long[] sorted = new Long[positions.length];
		for (int i = 0; i < positions.length; i++) {
			sorted[i] = positions[i];
		}
		java.util.Arrays.sort(sorted, java.util.Comparator.<Long>comparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ)
				.thenComparingInt(BlockPos::getX));
		Map<net.minecraft.world.level.block.Block, Identifier> types = new java.util.HashMap<>();
		for (long packed : sorted) {
			int x = BlockPos.getX(packed);
			int y = BlockPos.getY(packed);
			int z = BlockPos.getZ(packed);
			BlockState state = region.getBlockStateOrAir(x, y, z);
			CompoundTag saved = blockEntities.get(packed).decompress(null);
			Identifier type = saved.getString("id").map(Identifier::tryParse).orElseGet(() -> types.computeIfAbsent(state.getBlock(),
					block -> blockEntityType(state)));
			if (type == null) {
				continue;
			}
			CompoundTag entry = saved.copy();
			POSITION_KEYS.forEach(entry::remove);
			entry.putIntArray("Pos", new int[]{x - min.getX(), y - min.getY(), z - min.getZ()});
			entry.putString("Id", type.toString());
			list.add(entry);
		}
		return list;
	}

	/** The block entity type a block state creates (vanilla), or null when it has none. */
	private static Identifier blockEntityType(BlockState state) {
		if (!(state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock entityBlock)) {
			return null;
		}
		net.minecraft.world.level.block.entity.BlockEntity entity = entityBlock.newBlockEntity(BlockPos.ZERO, state);
		return entity == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType());
	}
}
