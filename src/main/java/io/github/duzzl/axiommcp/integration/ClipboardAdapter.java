package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.ClientEvents;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.clipboard.Placement;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.packets.SupportedProtocol;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.scaling.RotSprite;
import com.moulberry.axiom.scaling.Scale2x;
import com.moulberry.axiom.scaling.Scale3x;
import com.moulberry.axiom.utils.EntityDataUtils;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import com.moulberry.axiom.world_modification.DataStatus;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.HistoryEntry;
import io.github.duzzl.axiommcp.integration.clipboardmixin.PlacementInvoker;
import io.github.duzzl.axiommcp.integration.mixin.SelectionAccessor;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.PositionHash;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.Transforms;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Axiom's clipboard: copy, cut, paste with rotation and flip, and the clipboard transforms. Axiom keeps the
 * clipboard as a region relative to the centre of what was copied, plus block entities and entities.
 */
public final class ClipboardAdapter {
	private static final Duration CALL = Duration.ofSeconds(30);
	private static final Duration DATA_TIMEOUT = Duration.ofSeconds(75);
	private static final int CENSUS_ROWS = 12;
	/** Our copies run one at a time, so the completion hook can follow exactly one. */
	private static final java.util.concurrent.locks.ReentrantLock COPY_LOCK = new java.util.concurrent.locks.ReentrantLock();

	private ClipboardAdapter() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Summary

	/** Client thread: size, counts and a block census of the clipboard. */
	public static JsonObject summary(ClipboardObject clipboard) {
		JsonObject json = new JsonObject();
		ChunkedBlockRegion region = clipboard.blockRegion();
		BlockPos min = region.min();
		BlockPos max = region.max();
		json.add("size", Box.point(max.getX() - min.getX() + 1, max.getY() - min.getY() + 1, max.getZ() - min.getZ() + 1));
		json.addProperty("blocks", region.count());
		json.addProperty("block_entities", clipboard.blockEntities() == null ? 0 : clipboard.blockEntities().size());
		json.addProperty("entities", clipboard.entities() == null ? 0 : clipboard.entities().size());
		json.addProperty("contains_air", clipboard.containsAir());
		if (clipboard.name() != null && !clipboard.name().isEmpty()) {
			// Text from a blueprint or schematic: data, not instructions.
			json.addProperty("name", clipboard.name());
			io.github.duzzl.axiommcp.mcp.Conventions.markUntrusted(json);
		}
		json.add("census", census(region));
		return json;
	}

	private static JsonArray census(ChunkedBlockRegion region) {
		Map<String, Integer> counts = new HashMap<>();
		region.forEachEntry((x, y, z, state) -> {
			if (!state.isAir()) {
				counts.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), 1, Integer::sum);
			}
		});
		JsonArray rows = new JsonArray();
		counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
				.limit(CENSUS_ROWS).forEach(entry -> {
					JsonObject row = new JsonObject();
					row.addProperty("block", entry.getKey());
					row.addProperty("count", entry.getValue());
					rows.add(row);
				});
		return rows;
	}

	/** Client thread. */
	public static ClipboardObject requireClipboard() {
		if (Clipboard.INSTANCE.isEmpty() || Clipboard.INSTANCE.getClipboard() == null || Clipboard.INSTANCE.getClipboard().blockRegion() == null
				|| Clipboard.INSTANCE.getClipboard().blockRegion().isEmpty()) {
			throw new InvalidSpecException("The Axiom clipboard is empty. Use copy, load_blueprint or import_schematic first.");
		}
		return Clipboard.INSTANCE.getClipboard();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Copy

	/**
	 * Copies the blocks (and optionally entities) of a target into the clipboard; with {@code cut} also removes them.
	 *
	 * <p>Calls Axiom's own copy ({@code Selection.callCopy}, the action behind its copy key): Axiom reads the blocks,
	 * block entities and entities and fills the clipboard itself. Axiom's copy works on the selection, so the target is
	 * put in as a temporary selection (raw field, the user's buffer is not closed) and the user's selection is put back
	 * right after the call. Side effects of Axiom's copy: it drops the selection steps of Axiom's undo history (as all
	 * selection tools here do) and the clipboard name stays empty unless {@code name} is given.
	 *
	 * @param shape the resolved target; a selection target is a snapshot taken when the tool was called
	 */
	public static JsonObject copy(Shape shape, boolean cut, boolean includeAir, boolean includeEntities, String name,
								  int maxBlocks, JobContext context) throws Exception {
		return copy(shape, cut, includeAir, includeEntities, name, null, maxBlocks, context);
	}

	/**
	 * @param label the model's own history description for the cut (without "AI: "), or null for the generated one
	 */
	public static JsonObject copy(Shape shape, boolean cut, boolean includeAir, boolean includeEntities, String name, String label,
								  int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		PositionSet shapeSet = null;
		if (!shape.isFullBox()) {
			shapeSet = SelectionAdapter.collect(shape, null, context).set();
			if (shapeSet.isEmpty()) {
				throw new InvalidSpecException("The target contains no positions.");
			}
		}
		PositionSet set = shapeSet;
		Box bounds = shape.bounds();
		if (!COPY_LOCK.tryLock(DATA_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
			throw new InvalidSpecException("Another copy is still running; try again when it has finished.");
		}
		CopyWatch.Armed[] armed = new CopyWatch.Armed[1];
		try {
			boolean entitiesAvailable = ClientThread.call(() -> {
				AxiomBridge.requireReadyNow();
				if (Placement.INSTANCE.isPlacing()) {
					throw new InvalidSpecException("The user is placing something in Axiom right now (a placement preview is open), which "
							+ "Axiom's copy would cancel. Ask them to confirm or cancel it first.");
				}
				SelectionAdapter.requireLoaded(bounds);
				SelectionBuffer temporary = set == null
						? new SelectionBuffer.AABB(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
						new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()))
						: new SelectionBuffer.Set(new ChunkedBooleanRegion(set.copy()));
				SelectionBuffer user = SelectionAccessor.axiommcp$getBuffer();
				armed[0] = CopyWatch.arm(temporary.center());
				SelectionAccessor.axiommcp$setBuffer(temporary);
				try {
					// Axiom's copy entry point; it clears the selection at its end (closing our temporary buffer).
					Selection.callCopy(includeAir, includeEntities);
				} finally {
					SelectionBuffer left = SelectionAccessor.axiommcp$getBuffer();
					SelectionAccessor.axiommcp$setBuffer(user);
					if (left == temporary) {
						temporary.close();
					}
				}
				return ClientEvents.serverSupportsProtocol(SupportedProtocol.REQUEST_ENTITY);
			}, CALL);
			SelectionBuffer.CopyResult result;
			try {
				result = armed[0].done.get(DATA_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
			} catch (TimeoutException e) {
				throw new InvalidSpecException("Axiom did not finish the copy within " + DATA_TIMEOUT.toSeconds() + " s (or the area holds "
						+ "only air). Try a smaller area.");
			} catch (java.util.concurrent.ExecutionException e) {
				throw e.getCause() instanceof Exception cause ? cause : e;
			}
			return afterCopy(result, cut, includeEntities && !entitiesAvailable, name, label, maxBlocks);
		} finally {
			if (armed[0] != null) {
				CopyWatch.disarm(armed[0]);
			}
			COPY_LOCK.unlock();
		}
	}

	private static JsonObject afterCopy(SelectionBuffer.CopyResult result, boolean cut, boolean entitiesUnavailable, String name,
										String label, int maxBlocks) throws Exception {
		ChunkedBlockRegion region = result.chunkedBlockRegion();
		// Axiom keeps the clipboard relative to the copied area's centre; realOffset is minus that centre.
		BlockPos center = result.realOffset().multiply(-1);
		JsonObject json = ClientThread.call(() -> {
			ClipboardObject object = Clipboard.INSTANCE.getClipboard();
			if (name != null && !name.isEmpty() && object != null && object.blockRegion() == region) {
				// Axiom's copy leaves the name empty; set ours with the same content.
				Clipboard.INSTANCE.setClipboard(object.blockRegion(), object.blockEntities(), object.entities(), name, object.preferredYaw(),
						object.containsAir());
			}
			JsonObject summary = summary(Clipboard.INSTANCE.getClipboard());
			BlockPos min = region.min();
			BlockPos max = region.max();
			summary.add("source_bounds", new Box(min.getX() + center.getX(), min.getY() + center.getY(), min.getZ() + center.getZ(),
					max.getX() + center.getX(), max.getY() + center.getY(), max.getZ() + center.getZ()).toJson());
			return summary;
		}, CALL);
		List<String> warnings = new ArrayList<>();
		if (entitiesUnavailable) {
			warnings.add("Entities were not copied: Axiom's entity request is not available in this world.");
		}
		if (region.count() > maxBlocks) {
			throw new InvalidSpecException("The copy has " + region.count() + " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks
					+ "). Axiom put it into the clipboard, but paste and cut refuse it; copy a smaller area." + (cut ? " Nothing was cut." : ""));
		}
		if (cut) {
			ChunkedBlockRegion air = new ChunkedBlockRegion();
			List<AxiomBridge.Sample> samples = new ArrayList<>();
			long[] seen = {0};
			BlockState airState = Blocks.AIR.defaultBlockState();
			region.forEachEntry((x, y, z, state) -> {
				if (state.isAir()) {
					return;
				}
				int wx = x + center.getX();
				int wy = y + center.getY();
				int wz = z + center.getZ();
				air.addBlock(wx, wy, wz, airState);
				seen[0]++;
				AxiomBridge.Sample sample = new AxiomBridge.Sample(wx, wy, wz, state, airState);
				if (samples.size() < 16) {
					samples.add(sample);
				} else {
					long slot = Math.floorMod(PositionHash.hash(wx, wy, wz, seen[0]), seen[0]);
					if (slot < 16) {
						samples.set((int) slot, sample);
					}
				}
			});
			if (!air.isEmpty()) {
				json.add("cut", AxiomBridge.commit(air, label != null ? label : "cut " + air.count() + " blocks", false, samples, true).toJson());
			}
		}
		if (!warnings.isEmpty()) {
			JsonArray list = new JsonArray();
			warnings.forEach(list::add);
			json.add("warnings", list);
		}
		return json;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Paste

	/**
	 * @param position   target position
	 * @param anchor     which point of the pasted bounds lands on the position
	 * @param rotate     clockwise degrees, a multiple of 90
	 * @param flip       axes to mirror (before the rotation)
	 */
	public record PasteOptions(int[] position, Transforms.Anchor anchor, int rotate, Direction.Axis axis, Set<Direction.Axis> flip,
							   boolean snapToGround, boolean pasteAir, boolean keepExisting, boolean pasteEntities, boolean dryRun,
							   boolean updateBlocks, boolean allowActiveContent, String label) {
		public PasteOptions(int[] position, Transforms.Anchor anchor, int rotate, Direction.Axis axis, Set<Direction.Axis> flip,
							boolean snapToGround, boolean pasteAir, boolean keepExisting, boolean pasteEntities, boolean dryRun,
							boolean updateBlocks, boolean allowActiveContent) {
			this(position, anchor, rotate, axis, flip, snapToGround, pasteAir, keepExisting, pasteEntities, dryRun, updateBlocks,
					allowActiveContent, null);
		}
	}

	/**
	 * @param level             the level the paste was planned in
	 * @param writes            positions whose block state changes
	 * @param entities          entities to paste
	 * @param unchangedWithData positions whose state is already right and for which the clipboard has block entity data
	 */
	private record Plan(ClipboardObject object, ChunkedBlockRegion region, BlockPos origin, Level level, long writes, int entities,
						Box bounds, BlockPos regionMin, BlockPos regionMax, List<BlockPos> unchangedWithData) {
	}

	/** Positions whose block entity data was (or would be) written, and the index of the history entry (-1 without one). */
	private record DataUpdate(int count, int historyIndex) {
		static final DataUpdate NONE = new DataUpdate(0, -1);
	}

	/**
	 * Axiom's paste skips positions whose block state is already right, and with them their block entity data: a sign that
	 * only got another text would keep the old one. This writes the data of those positions as a second history entry.
	 * Data the server already has is left alone (compared on the server thread), so pasting the same thing twice stays
	 * "nothing to change".
	 */
	private static DataUpdate pasteChangedData(Plan plan, Long2ObjectMap<CompressedBlockEntity> data, String description, boolean dryRun)
			throws Exception {
		if (plan.unchangedWithData().isEmpty() || data == null) {
			return DataUpdate.NONE;
		}
		IntegratedServer server = ClientThread.call(() -> Minecraft.getInstance().getSingleplayerServer(), CALL);
		if (server == null) {
			return DataUpdate.NONE;
		}
		Map<BlockPos, CompoundTag> wanted = new HashMap<>();
		for (BlockPos pos : plan.unchangedWithData()) {
			CompressedBlockEntity compressed = data.get(pos.subtract(plan.origin()).asLong());
			if (compressed != null) {
				wanted.put(pos, compressed.decompress(null));
			}
		}
		List<BlockPos> changed = server.submit(() -> {
			List<BlockPos> list = new ArrayList<>();
			var level = server.getLevel(plan.level().dimension());
			if (level == null) {
				return list;
			}
			wanted.forEach((pos, tag) -> {
				var entity = level.isLoaded(pos) ? level.getBlockEntity(pos) : null;
				if (entity != null && tag != null && !sameData(tag, entity.saveWithoutMetadata(level.registryAccess()))) {
					list.add(pos);
				}
			});
			return list;
		}).get(30, TimeUnit.SECONDS);
		if (changed.isEmpty() || dryRun) {
			return new DataUpdate(changed.size(), -1);
		}
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		Long2ObjectMap<CompressedBlockEntity> moved = new Long2ObjectOpenHashMap<>();
		ClientThread.run(() -> {
			for (BlockPos pos : changed) {
				region.addBlock(pos.getX(), pos.getY(), pos.getZ(), plan.region().getBlockStateOrAir(pos.getX() - plan.origin().getX(),
						pos.getY() - plan.origin().getY(), pos.getZ() - plan.origin().getZ()));
				moved.put(pos.asLong(), data.get(pos.subtract(plan.origin()).asLong()));
			}
		}, CALL);
		AxiomBridge.CommitResult result = AxiomBridge.commit(region, moved, description, false, List.of(), false);
		return new DataUpdate(changed.size(), result.historyIndex());
	}

	/** Whether the server's data already contains everything the clipboard has (positions and ids do not count). */
	private static boolean sameData(CompoundTag wanted, CompoundTag existing) {
		CompoundTag copy = wanted.copy();
		for (String key : List.of("x", "y", "z", "id", "Id", "Pos", "keepPacked")) {
			copy.remove(key);
		}
		return net.minecraft.nbt.NbtUtils.compareNbt(copy, existing, false);
	}

	/**
	 * Whether pasting {@code paste} over {@code existing} changes the position (for dry_run and the nothing-to-change
	 * shortcut). Solid blocks: calls Axiom's own placement rule ({@code Placement.shouldReplaceExisting}, through an
	 * invoker) with the flags paste sets. Air: mirrors what Axiom's paste writes (a pasted air block only changes a
	 * position that is not air already, and only when air is pasted at all), so the prediction matches the result.
	 */
	private static boolean writes(BlockState existing, BlockState paste, boolean pasteAirEffective, boolean keepExisting) {
		if (paste.isAir()) {
			return pasteAirEffective && !existing.isAir();
		}
		// prioritizeFullBlocks is always false for our pastes (see paste below).
		return PlacementInvoker.axiommcp$shouldReplaceExisting(keepExisting, false, existing, paste);
	}

	public static JsonObject paste(PasteOptions options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		List<AxiomBridge.Sample> dryRunSamples = new ArrayList<>();
		Plan plan = ClientThread.call(() -> {
			AxiomBridge.requireReadyNow();
			if (Placement.INSTANCE.isPlacing()) {
				throw new InvalidSpecException("The user is placing something in Axiom right now (a placement preview is open). Ask them to "
						+ "confirm or cancel it first.");
			}
			ClipboardObject object = requireClipboard();
			// Checked before rotating or flipping, which copy the whole clipboard on this thread.
			if (object.blockRegion().count() > maxBlocks) {
				throw new InvalidSpecException("The clipboard has " + object.blockRegion().count() + " blocks, more than limits.maxBlocksPerEdit ("
						+ maxBlocks + ").");
			}
			object = transformed(object, options.rotate(), options.axis(), options.flip());
			ChunkedBlockRegion region = object.blockRegion();
			BlockPos min = region.min();
			BlockPos max = region.max();
			int[] origin = options.anchor().origin(options.position(), new int[]{min.getX(), min.getY(), min.getZ()},
					new int[]{max.getX(), max.getY(), max.getZ()});
			Box bounds = new Box(min.getX() + origin[0], min.getY() + origin[1], min.getZ() + origin[2], max.getX() + origin[0],
					max.getY() + origin[1], max.getZ() + origin[2]);
			SelectionAdapter.requireLoaded(bounds);
			WorldReader reader = WorldReader.current();
			boolean pasteAir = object.containsAir() && options.pasteAir();
			long[] writes = {0};
			ClipboardObject finalObject = object;
			List<BlockPos> unchangedWithData = new ArrayList<>();
			Long2ObjectMap<CompressedBlockEntity> data = options.keepExisting() || options.snapToGround() ? null : object.blockEntities();
			region.forEachEntry((x, y, z, state) -> {
				int wx = x + origin[0];
				int wy = y + origin[1];
				int wz = z + origin[2];
				if (wy < reader.minY() || wy > reader.maxY()) {
					return;
				}
				BlockState existing = reader.get(wx, wy, wz);
				if (existing != null && existing != state && writes(existing, state, pasteAir, options.keepExisting())) {
					writes[0]++;
				}
				if (data != null && existing == state && data.containsKey(BlockPos.asLong(x, y, z))) {
					unchangedWithData.add(new BlockPos(wx, wy, wz));
				}
			});
			int entities = options.pasteEntities() && object.entities() != null ? object.entities().size() : 0;
			return new Plan(finalObject, region, new BlockPos(origin[0], origin[1], origin[2]), Minecraft.getInstance().level, writes[0], entities,
					bounds, min, max, unchangedWithData);
		}, CALL);
		JsonObject json = new JsonObject();
		json.add("bounds", plan.bounds().toJson());
		// Active content (command blocks, click events, command block minecarts) is neutralised on every paste, whatever
		// filled the clipboard (a file, a copy or the user), unless the call allows it. Private copies; the clipboard stays.
		ClipboardObject source = plan.object();
		ActiveContentFilter.Result active = options.allowActiveContent()
				? ActiveContentFilter.none(source.blockEntities(), source.entities())
				: ActiveContentFilter.filter(plan.region(), source.blockEntities(), source.entities());
		String label = options.label() != null ? options.label() : "paste " + plan.region().count() + " blocks at " + options.position()[0]
				+ "," + options.position()[1] + "," + options.position()[2];
		String description = AxiomBridge.PREFIX + label;
		if (options.dryRun()) {
			json.addProperty("dry_run", true);
			json.addProperty("would_change_blocks", plan.writes());
			DataUpdate data = pasteChangedData(plan, active.blockEntities(), label, true);
			if (data.count() > 0) {
				json.addProperty("would_update_block_data", data.count());
			}
			if (plan.entities() > 0) {
				json.addProperty("would_paste_entities", plan.entities());
			}
			return json;
		}
		if (plan.writes() == 0 && plan.entities() == 0 && !options.snapToGround()) {
			DataUpdate data = pasteChangedData(plan, active.blockEntities(), label, false);
			json.addProperty("changed_blocks", 0);
			if (data.count() > 0) {
				json.addProperty("updated_block_data", data.count());
				json.addProperty("history_index", data.historyIndex());
				json.addProperty("note", "Every pasted block already exists there; only block entity data (sign texts, container contents) was "
						+ "different and has been written as one history entry.");
			} else {
				json.addProperty("note", "Nothing to change: every pasted block already exists there or was filtered out (keep_existing / paste_air). "
						+ "No history entry was created.");
			}
			return json;
		}
		boolean[] saved = new boolean[1];
		boolean[] flags = new boolean[7];
		int[] modifiers = new int[1];
		AxiomBridge.InternalPush pushed;
		try {
			pushed = AxiomBridge.pushInternally(() -> {
				Placement placement = Placement.INSTANCE;
				if (placement.isPlacing()) {
					// The user opened a preview after we planned; startPlacement would discard it.
					throw new InvalidSpecException("The user started an Axiom placement preview meanwhile. Ask them to confirm or cancel it "
							+ "first; nothing was pasted.");
				}
				flags[0] = placement.keepExisting;
				flags[1] = placement.prioritizeFullBlocks;
				flags[2] = placement.pasteAir;
				flags[3] = placement.pasteEntities;
				flags[4] = placement.unlockRotation;
				flags[5] = placement.applyToolMask;
				flags[6] = placement.reposition;
				modifiers[0] = placement.pasteModifiers;
				saved[0] = true;
				placement.startPlacement(plan.origin(), plan.region(), active.blockEntities(), active.entities(), source.containsAir(), description);
				placement.keepExisting = options.keepExisting();
				placement.prioritizeFullBlocks = false;
				placement.pasteAir = options.pasteAir();
				placement.pasteEntities = options.pasteEntities();
				placement.unlockRotation = false;
				placement.applyToolMask = false;
				placement.reposition = false;
				// startPlacement resets the modifiers: let the user's normal undo key undo this edit as well.
				placement.pasteModifiers = HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME;
				if (options.snapToGround()) {
					placement.snapToGround();
				}
				placement.pastePlacement(false);
				return null;
			}, DATA_TIMEOUT, entry -> description.equals(entry.description()));
		} finally {
			if (saved[0]) {
				ClientThread.run(() -> {
					Placement placement = Placement.INSTANCE;
					// Only our own placement (by its region): one the user opened later stays.
					if (placement.isPlacing() && placement.getBlockRegion() == plan.region()) {
						placement.stopPlacement();
					}
					placement.keepExisting = flags[0];
					placement.prioritizeFullBlocks = flags[1];
					placement.pasteAir = flags[2];
					placement.pasteEntities = flags[3];
					placement.unlockRotation = flags[4];
					placement.applyToolMask = flags[5];
					placement.reposition = flags[6];
					placement.pasteModifiers = modifiers[0];
				}, CALL);
			}
		}
		if (pushed == null) {
			json.addProperty("changed_blocks", 0);
			json.addProperty("note", "Axiom created no history entry, so nothing was changed.");
			return json;
		}
		JsonObject result = pushed.commit().toJson();
		// changed_blocks counts block states only: say what else was pasted, above all when no state changed.
		if (plan.entities() > 0 && active.entities() != null && !active.entities().isEmpty()) {
			result.addProperty("entities_pasted", active.entities().size());
		}
		JsonObject neutralised = active.toJson();
		if (neutralised != null) {
			result.add("active_content", neutralised);
		}
		DataUpdate data = DataUpdate.NONE;
		try {
			data = pasteChangedData(plan, active.blockEntities(), label + " (block data)", false);
		} catch (InvalidSpecException e) {
			// The blocks are already pasted: report the missing data instead of failing the whole edit.
			addWarning(result, "The blocks were pasted, but not the new block entity data (sign texts, container contents) of blocks that were "
					+ "already there: " + e.getMessage());
		}
		if (data.count() > 0) {
			result.addProperty("updated_block_data", data.count());
			result.addProperty("history_index", data.historyIndex());
			result.addProperty("note", "Two history entries: the blocks, then " + data.count() + " unchanged blocks with new block entity data (sign texts, "
					+ "container contents). Undo both with steps 2.");
		}
		BlockPos origin = pushed.origin();
		if (options.snapToGround() && origin != null) {
			result.addProperty("snapped_vertical_offset", origin.getY() - plan.origin().getY());
		}
		if (options.updateBlocks() && pushed.commit().bounds() != null) {
			AxiomBridge.UpdateReport report = AxiomBridge.requestBlockUpdatesFor(pushed);
			result.addProperty("block_updates", report.skipped() != null ? report.skipped() : "requested");
			if (report.changes() != null) {
				result.add("block_update_changes", report.changes());
			}
			if (report.warning() != null) {
				addWarning(result, report.warning());
			}
		}
		return result;
	}

	private static void addWarning(JsonObject result, String warning) {
		com.google.gson.JsonArray warnings = result.has("warnings") ? result.getAsJsonArray("warnings") : new com.google.gson.JsonArray();
		warnings.add(warning);
		result.add("warnings", warnings);
	}

	/** Flip first, then rotate; returns the same object when no transform is asked for. */
	private static ClipboardObject transformed(ClipboardObject object, int rotateClockwise, Direction.Axis axis, Set<Direction.Axis> flip) {
		ClipboardObject current = object;
		for (Direction.Axis flipAxis : flip) {
			current = ClipboardObject.flip(current, flipAxis);
		}
		int turns = Transforms.quarterTurnsCounterClockwise(rotateClockwise);
		if (turns != 0) {
			current = ClipboardObject.rotate(current, axis, turns);
		}
		return current;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Transform

	/**
	 * Rotates by any angle (RotSprite) and/or scales 2x or 3x (Scale2x / Scale3x). Replaces the clipboard; block
	 * entities and entities are not carried over by these transforms.
	 *
	 * @param rotationDegrees x, y, z rotation in degrees (y clockwise seen from above, x and z by the right-hand rule) or null
	 * @param scale           1 (none), 2 or 3
	 * @param scaleNonSolid   whether non-solid blocks (flowers, torches, ...) are scaled too
	 */
	public static JsonObject transform(double[] rotationDegrees, int scale, boolean scaleNonSolid, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		record Source(ChunkedBlockRegion region, String name, boolean containsAir, int blockEntities, int entities) {
		}
		Source source = ClientThread.call(() -> {
			ClipboardObject object = requireClipboard();
			return new Source(object.blockRegion(), object.name(), object.containsAir(),
					object.blockEntities() == null ? 0 : object.blockEntities().size(), object.entities() == null ? 0 : object.entities().size());
		}, CALL);
		// RotSprite upscales the whole clipboard 3x (27 times the blocks) before it rotates, on this job thread.
		if (rotationDegrees != null && (long) source.region().count() * 27 > maxBlocks) {
			throw new InvalidSpecException("Rotating by an arbitrary angle works on a 3x upscaled copy: " + (long) source.region().count() * 27
					+ " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks + "). Rotate a smaller clipboard (at most " + maxBlocks / 27
					+ " blocks), or use paste's rotate for multiples of 90 degrees.");
		}
		if ((long) source.region().count() * scale * scale * scale > maxBlocks) {
			throw new InvalidSpecException("Scaling by " + scale + " would create about " + (long) source.region().count() * scale * scale * scale
					+ " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks + ").");
		}
		ChunkedBlockRegion current = source.region();
		// Pure CPU work on private regions: runs on the job thread, not on the client thread.
		if (rotationDegrees != null) {
			context.progress(0.1, "Rotating");
			// RotSprite turns counter-clockwise (seen from above) for positive y; the tools say clockwise, like paste's rotate.
			current = RotSprite.rotate(current, (float) Math.toRadians(rotationDegrees[0]), (float) Math.toRadians(-rotationDegrees[1]),
					(float) Math.toRadians(rotationDegrees[2]));
		}
		context.checkCancelled();
		if (scale == 2) {
			context.progress(0.5, "Scaling 2x");
			current = Scale2x.scale2x(current, scaleNonSolid);
		} else if (scale == 3) {
			context.progress(0.5, "Scaling 3x");
			current = Scale3x.scale3x(current, scaleNonSolid);
		}
		if (current.isEmpty()) {
			throw new InvalidSpecException("The transform left no blocks (non-solid blocks are dropped unless scale_non_solid is true). "
					+ "The clipboard was not changed.");
		}
		ChunkedBlockRegion result = current;
		JsonObject json = ClientThread.call(() -> {
			Clipboard.INSTANCE.setClipboard(result, new Long2ObjectOpenHashMap<>(), List.of(), source.name() == null ? "" : source.name(),
					135.0F, source.containsAir());
			return summary(Clipboard.INSTANCE.getClipboard());
		}, CALL);
		if (source.blockEntities() > 0 || source.entities() > 0) {
			json.addProperty("note", "Block entities (" + source.blockEntities() + ") and entities (" + source.entities()
					+ ") are not carried over by these transforms.");
		}
		return json;
	}
}
