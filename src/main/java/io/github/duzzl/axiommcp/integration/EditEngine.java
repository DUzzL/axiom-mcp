package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.FillMode;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.PositionHash;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a tool's intent into one Axiom history entry: visits the target positions in client-thread batches, reads the
 * existing block, applies the shared edit options (mask, keep_existing, replace_only), asks the tool for the new
 * state, drops positions that would not change, then commits through {@link AxiomBridge} (or only reports for a dry
 * run).
 */
public final class EditEngine {
	private static final long BATCH = 65_536;
	private static final Duration BATCH_TIMEOUT = Duration.ofSeconds(30);
	private static final int SAMPLES = 16;

	private EditEngine() {
	}

	/** Computes the new state for one position; null leaves the position unchanged. Client thread. */
	@FunctionalInterface
	public interface BlockFunction {
		BlockState apply(int x, int y, int z, BlockState existing, WorldReader reader);
	}

	/** Visits candidate positions; client thread. */
	public interface PositionConsumer {
		void accept(int x, int y, int z);
	}

	/** Where an edit may write. */
	public interface Source {
		/** Bounds of all candidates, known before the first batch. */
		Box bounds();

		int batchCount();

		/** Visits the candidates of one batch; client thread. */
		void visit(int batch, PositionConsumer consumer);
	}

	/** The positions of a shape covered by a fill mode, in slabs of the bounds. */
	public static Source shapeSource(Shape shape, FillMode mode) {
		Box bounds = shape.bounds();
		List<Box> parts = bounds.split(BATCH);
		return new Source() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public int batchCount() {
				return parts.size();
			}

			@Override
			public void visit(int batch, PositionConsumer consumer) {
				Box part = parts.get(batch);
				boolean full = shape.isFullBox() && mode == FillMode.ALL;
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int z = part.minZ(); z <= part.maxZ(); z++) {
						for (int y = part.minY(); y <= part.maxY(); y++) {
							if (full || (shape.contains(x, y, z) && mode.covers(shape, x, y, z))) {
								consumer.accept(x, y, z);
							}
						}
					}
				}
			}
		};
	}

	/** An explicit list of positions (x, y, z triples). */
	public static Source listSource(int[] positions) {
		int count = positions.length / 3;
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		for (int i = 0; i < count; i++) {
			minX = Math.min(minX, positions[i * 3]);
			minY = Math.min(minY, positions[i * 3 + 1]);
			minZ = Math.min(minZ, positions[i * 3 + 2]);
			maxX = Math.max(maxX, positions[i * 3]);
			maxY = Math.max(maxY, positions[i * 3 + 1]);
			maxZ = Math.max(maxZ, positions[i * 3 + 2]);
		}
		Box bounds = new Box(minX, minY, minZ, maxX, maxY, maxZ);
		int batches = (int) ((count + BATCH - 1) / BATCH);
		return new Source() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public int batchCount() {
				return batches;
			}

			@Override
			public void visit(int batch, PositionConsumer consumer) {
				int end = (int) Math.min(count, (batch + 1) * BATCH);
				for (int i = (int) (batch * BATCH); i < end; i++) {
					consumer.accept(positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2]);
				}
			}
		};
	}

	/**
	 * Shared edit options.
	 *
	 * @param mask         Axiom mask expression or null
	 * @param keepExisting only write where the world has air
	 * @param replaceOnly  only write where the world has a non-air block
	 * @param dryRun       compute and report, do not change the world
	 * @param updateBlocks afterwards let the server update shapes and tick fluids in the bounds (not undoable)
	 * @param label        the model's own history description (without "AI: "), or null for the generated one
	 * @param fillPalette  terrain tools: blocks for positions the edit makes solid that were air or replaceable plants
	 *                     before, instead of the material the tool copied from nearby blocks; null keeps the tool's choice
	 */
	public record Options(String mask, boolean keepExisting, boolean replaceOnly, boolean dryRun, boolean updateBlocks,
						  String label, io.github.duzzl.axiommcp.world.Palette<BlockState> fillPalette) {
		public Options(String mask, boolean keepExisting, boolean replaceOnly, boolean dryRun, boolean updateBlocks) {
			this(mask, keepExisting, replaceOnly, dryRun, updateBlocks, null, null);
		}

		public Options(String mask, boolean keepExisting, boolean replaceOnly, boolean dryRun, boolean updateBlocks, String label) {
			this(mask, keepExisting, replaceOnly, dryRun, updateBlocks, label, null);
		}

		/** The same options with blocks for filled positions (see {@code fillPalette}). */
		public Options withFillPalette(io.github.duzzl.axiommcp.world.Palette<BlockState> palette) {
			return new Options(mask, keepExisting, replaceOnly, dryRun, updateBlocks, label, palette);
		}

		/**
		 * The state to write at a position: the fill palette's block where the edit turns air or a replaceable plant
		 * into a solid (non-fluid) block, else {@code next} unchanged.
		 */
		public BlockState fill(int x, int y, int z, BlockState existing, BlockState next) {
			if (fillPalette == null || next == null || next.isAir() || !next.getFluidState().isEmpty()) {
				return next;
			}
			return existing.isAir() || existing.canBeReplaced() ? fillPalette.pick(x, y, z) : next;
		}

		/** The history description to use: the model's label when given, else {@code generated}. */
		public String describe(String generated) {
			return label != null ? label : generated;
		}
	}

	/** Resolves a target on the client thread (a selection target reads Axiom's live selection). */
	public static Shape resolve(TargetSpec target) throws Exception {
		if (target instanceof TargetSpec.StrokeTarget stroke) {
			return TerrainCommon.resolveStrokeShape(stroke);
		}
		if (target.kind() == TargetSpec.Kind.SELECTION) {
			return ClientThread.call(() -> target.resolve(AxiomState::selection), BATCH_TIMEOUT);
		}
		return target.resolve(AxiomState::selection);
	}

	/**
	 * Runs an edit. Throws {@link InvalidSpecException} for problems the model should fix (limits, unloaded chunks).
	 *
	 * @param description history description without the "AI: " prefix
	 * @param maxBlocks   the configured per-edit limit
	 */
	public static JsonObject run(Source source, BlockFunction function, Options options, String description, int maxBlocks,
								 JobContext context) throws Exception {
		return run(source, function, options, description, maxBlocks, context, null, false);
	}

	/**
	 * Like {@link #run(Source, BlockFunction, Options, String, int, JobContext)} and also writes block entity data.
	 * A position with data is written even when its block state stays the same (to change a sign's text or a chest's
	 * contents in place); the options (mask, keep_existing, replace_only) still decide whether it is written at all.
	 *
	 * @param blockEntities block entity data by absolute position ({@code BlockPos.asLong}), or null
	 * @param allowActive   keep the data of command blocks, spawners and click events (see {@link ActiveContentFilter})
	 */
	public static JsonObject run(Source source, BlockFunction function, Options options, String description, int maxBlocks,
								 JobContext context, Long2ObjectMap<CompoundTag> blockEntities, boolean allowActive) throws Exception {
		AxiomBridge.requireReady();
		Long2ObjectMap<CompoundTag> keptEntities = blockEntities == null ? null : new Long2ObjectOpenHashMap<>();
		ChunkedBlockRegion region = new ChunkedBlockRegion();
		long[] counts = new long[4]; // candidates, unloaded, outside build height, changed
		List<AxiomBridge.Sample> samples = new ArrayList<>();
		AxiomMasks.Compiled[] mask = new AxiomMasks.Compiled[1];
		// The level of the first batch; every later batch must see the same one (the commit: see LevelPin).
		net.minecraft.world.level.Level[] pinned = new net.minecraft.world.level.Level[1];
		int batches = source.batchCount();
		for (int batch = 0; batch < batches; batch++) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.9 * batch / Math.max(1, batches), "Computed " + counts[3] + " changes (" + batch + "/" + batches + " batches)");
			}
			int index = batch;
			ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				pinned[0] = WorldReader.pin(pinned[0], reader.level());
				if (options.mask() != null && mask[0] == null) {
					mask[0] = AxiomMasks.compile(options.mask(), reader.level());
				}
				int minY = reader.minY();
				int maxY = reader.maxY();
				source.visit(index, (x, y, z) -> {
					counts[0]++;
					if (y < minY || y > maxY) {
						counts[2]++;
						return;
					}
					BlockState existing = reader.get(x, y, z);
					if (existing == null) {
						counts[1]++;
						return;
					}
					if (options.keepExisting() && !existing.isAir()) {
						return;
					}
					if (options.replaceOnly() && existing.isAir()) {
						return;
					}
					if (mask[0] != null && !mask[0].test(x, y, z)) {
						return;
					}
					BlockState next = function.apply(x, y, z, existing, reader);
					CompoundTag data = blockEntities == null || next == null ? null : blockEntities.get(BlockPos.asLong(x, y, z));
					if (next == null || (next == existing && data == null)) {
						return;
					}
					if (data != null) {
						keptEntities.put(BlockPos.asLong(x, y, z), data);
					}
					counts[3]++;
					if (counts[3] > maxBlocks) {
						throw new InvalidSpecException("The edit would change more than " + maxBlocks + " blocks (limits.maxBlocksPerEdit). "
								+ "Split it into smaller parts.");
					}
					region.addBlock(x, y, z, next);
					sample(samples, counts[3], x, y, z, existing, next);
				});
				return null;
			}, BATCH_TIMEOUT);
		}
		if (counts[1] > 0) {
			throw new InvalidSpecException(counts[1] + " of the target positions are in chunks the client has not loaded (outside the "
					+ "render distance), so nothing was changed. Move the player closer (e.g. with /tp) or make the target smaller.");
		}
		JsonObject result;
		if (counts[3] == 0) {
			result = new JsonObject();
			result.addProperty("changed_blocks", 0);
			result.addProperty("note", "Nothing to change: every candidate position already has the requested block or was filtered "
					+ "out by the options. No history entry was created.");
		} else if (options.dryRun()) {
			result = new JsonObject();
			result.addProperty("dry_run", true);
			result.addProperty("would_change_blocks", counts[3]);
			if (keptEntities != null) {
				result.addProperty("would_write_block_entities", keptEntities.size());
			}
			result.add("bounds", new Box(region.min().getX(), region.min().getY(), region.min().getZ(), region.max().getX(),
					region.max().getY(), region.max().getZ()).toJson());
		} else {
			if (context != null) {
				context.progress(0.9, "Committing " + counts[3] + " blocks to Axiom");
			}
			Long2ObjectMap<CompressedBlockEntity> compressed = null;
			ActiveContentFilter.Result active = null;
			if (keptEntities != null && !keptEntities.isEmpty()) {
				compressed = new Long2ObjectOpenHashMap<>(keptEntities.size());
				ByteArrayOutputStream buffer = new ByteArrayOutputStream();
				for (Long2ObjectMap.Entry<CompoundTag> entry : keptEntities.long2ObjectEntrySet()) {
					buffer.reset();
					compressed.put(entry.getLongKey(), CompressedBlockEntity.compress(entry.getValue(), buffer));
				}
				active = allowActive ? ActiveContentFilter.none(compressed, null) : ActiveContentFilter.filter(region, compressed, null);
				compressed = active.blockEntities();
			}
			result = AxiomBridge.commit(region, compressed, options.describe(description), options.keepExisting(), samples,
					options.updateBlocks()).toJson();
			if (options.updateBlocks()) {
				result.addProperty("block_updates", "requested");
			}
			if (keptEntities != null) {
				result.addProperty("block_entities_written", compressed == null ? 0 : compressed.size());
			}
			JsonObject neutralised = active == null ? null : active.toJson();
			if (neutralised != null) {
				result.add("active_content", neutralised);
			}
		}
		result.addProperty("candidate_positions", counts[0]);
		if (counts[2] > 0) {
			result.addProperty("outside_build_height", counts[2]);
		}
		return result;
	}

	/** Keeps a small, spread-out set of changed positions: reservoir sampling with a deterministic hash. */
	private static void sample(List<AxiomBridge.Sample> samples, long seen, int x, int y, int z, BlockState before, BlockState after) {
		AxiomBridge.Sample sample = new AxiomBridge.Sample(x, y, z, before, after);
		if (samples.size() < SAMPLES) {
			samples.add(sample);
			return;
		}
		long slot = Math.floorMod(PositionHash.hash(x, y, z, seen), seen);
		if (slot < SAMPLES) {
			samples.set((int) slot, sample);
		}
	}

	/** Client thread helper for tools: the player's dimension key as a string. */
	public static String dimension() {
		return Minecraft.getInstance().level == null ? null : Minecraft.getInstance().level.dimension().identifier().toString();
	}
}
