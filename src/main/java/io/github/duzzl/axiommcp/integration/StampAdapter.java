package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.blueprint.Blueprint;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.mask.elements.ConstantMaskElement;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.stamp.StampPlacement;
import com.moulberry.axiom.tools.stamp.TransformedBlockRegions;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.PositionHash;
import io.github.duzzl.axiommcp.world.StampPlanner;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Places blueprints at many points with Axiom's stamp placement (cached 90 degree and mirrored variants, foundation
 * extension, gravity), all collected into one region and committed as one history entry.
 */
public final class StampAdapter {
	private static final Duration CALL = Duration.ofSeconds(30);
	/** Placements handled per client-thread call, bounded by the number of blocks placed. */
	private static final int BLOCKS_PER_CALL = 200_000;
	/** Marks a point without a given height. */
	public static final int SURFACE = Integer.MIN_VALUE;

	private StampAdapter() {
	}

	/**
	 * @param points       each [x, y, z]; y is {@link #SURFACE} to put the stamp on the terrain surface of that column
	 * @param fixedRotations quarter turns (counter-clockwise, Axiom's count) used when randomYaw is off
	 * @param foundation   0 none, 1 extend foundation down to the ground, 2 apply gravity per column
	 */
	public record Options(List<String> files, double[] weights, int[][] points, double minSpacing, boolean randomYaw, int fixedRotations,
						  boolean randomFlip, int foundation, boolean keepExisting, String mask, long seed, boolean dryRun,
						  boolean updateBlocks, boolean allowActiveContent, String label) {
	}

	public static JsonObject stamp(Options options, int maxBlocks, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		List<Blueprint> blueprints = new ArrayList<>();
		ActiveContentFilter.Result active = ActiveContentFilter.none(null, null);
		try {
			for (String file : options.files()) {
				BlueprintAdapter.Loaded loaded = BlueprintAdapter.read(file, maxBlocks, options.allowActiveContent());
				Blueprint blueprint = loaded.blueprint();
				blueprints.add(blueprint);
				active = active.plus(loaded.active());
				if (blueprint.blockRegion() == null || blueprint.blockRegion().isEmpty()) {
					throw new InvalidSpecException("The blueprint '" + file + "' contains no blocks.");
				}
				// Checked before anything is rotated or pasted on the client thread.
				if (blueprint.blockRegion().count() > maxBlocks) {
					throw new InvalidSpecException("The blueprint '" + file + "' has " + blueprint.blockRegion().count()
							+ " blocks, more than limits.maxBlocksPerEdit (" + maxBlocks + ").");
				}
			}
			JsonObject json = stampLoaded(options, blueprints, maxBlocks, context);
			JsonObject neutralised = active.toJson();
			if (neutralised != null) {
				json.add("active_content", neutralised);
			}
			return json;
		} finally {
			blueprints.forEach(Blueprint::close);
		}
	}

	private static JsonObject stampLoaded(Options options, List<Blueprint> blueprints, int maxBlocks, JobContext context) throws Exception {
		int[][] xz = new int[options.points().length][];
		for (int i = 0; i < xz.length; i++) {
			xz[i] = new int[]{options.points()[i][0], options.points()[i][2]};
		}
		List<StampPlanner.Choice> plan = StampPlanner.plan(xz, options.weights(), options.minSpacing(), options.randomYaw(),
				options.fixedRotations(), options.randomFlip(), options.seed());
		List<TransformedBlockRegions> variants = new ArrayList<>();
		for (Blueprint blueprint : blueprints) {
			variants.add(new TransformedBlockRegions(blueprint.blockRegion(), blueprint.blockEntities()));
		}
		ChunkedBlockRegion into = new ChunkedBlockRegion();
		Long2ObjectMap<CompressedBlockEntity> blockEntities = new Long2ObjectOpenHashMap<>();
		List<AxiomBridge.Sample> samples = new ArrayList<>();
		int[] perBlueprint = new int[blueprints.size()];
		int[] skippedHeight = {0};
		int[] next = {0};
		long[] seen = {0};
		while (next[0] < plan.size()) {
			context.checkCancelled();
			context.progress(0.9 * next[0] / plan.size(), "Stamped " + next[0] + "/" + plan.size());
			ClientThread.call(() -> {
				AxiomBridge.requireReadyNow();
				WorldReader reader = WorldReader.current();
				Level level = reader.level();
				MaskElement mask = options.mask() == null ? new ConstantMaskElement(true) : AxiomMasks.compile(options.mask(), level).element();
				MaskContext maskContext = new MaskContext(level);
				int budget = BLOCKS_PER_CALL;
				while (next[0] < plan.size() && budget > 0) {
					StampPlanner.Choice choice = plan.get(next[0]++);
					int[] point = options.points()[choice.point()];
					TransformedBlockRegions variant = variants.get(choice.blueprint());
					ChunkedBlockRegion blocks = variant.getBlocks(Direction.Axis.Y, choice.rotations(), choice.flipX(), choice.flipZ());
					Long2ObjectMap<CompressedBlockEntity> entities = variant.getBlockEntities(Direction.Axis.Y, choice.rotations(), choice.flipX(),
							choice.flipZ());
					BlockPos min = blocks.min();
					BlockPos max = blocks.max();
					int baseX = point[0];
					int baseZ = point[2];
					int baseY = point[1];
					if (baseY == SURFACE) {
						baseY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, baseX, baseZ);
					}
					// Region coordinates land at x + (base - centre); the bottom layer goes on baseY.
					int offsetX = baseX - (max.getX() + min.getX()) / 2;
					int offsetZ = baseZ - (max.getZ() + min.getZ()) / 2;
					int top = baseY + (max.getY() - min.getY());
					if (baseY < reader.minY() || top > reader.maxY()) {
						skippedHeight[0]++;
						continue;
					}
					SelectionAdapter.requireLoaded(new Box(min.getX() + offsetX, baseY, min.getZ() + offsetZ, max.getX() + offsetX, top,
							max.getZ() + offsetZ));
					StampPlacement placement = new StampPlacement(blocks, entities, variant, choice.rotations(), choice.flipX(), choice.flipZ(),
							baseX, baseY + (min.getY() + max.getY()) / 2 - min.getY(), baseZ, baseX, baseY, baseZ);
					int before = into.count();
					switch (options.foundation()) {
						case 1 -> placement.pasteIntoExtendToGround(into, blockEntities, maskContext, mask, options.keepExisting());
						case 2 -> placement.pasteIntoApplyGravity(into, blockEntities, level, maskContext, mask, options.keepExisting());
						default -> placement.pasteInto(into, blockEntities, maskContext, mask, options.keepExisting());
					}
					if (into.count() > maxBlocks) {
						throw new InvalidSpecException("The stamps add up to more than " + maxBlocks + " blocks (limits.maxBlocksPerEdit). Use fewer points.");
					}
					budget -= Math.max(1, into.count() - before);
					perBlueprint[choice.blueprint()]++;
				}
				return null;
			}, CALL);
		}
		JsonObject json = new JsonObject();
		json.addProperty("points_requested", options.points().length);
		json.addProperty("stamps_placed", plan.size() - skippedHeight[0]);
		if (plan.size() < options.points().length) {
			json.addProperty("skipped_for_spacing", options.points().length - plan.size());
		}
		if (skippedHeight[0] > 0) {
			json.addProperty("skipped_outside_build_height", skippedHeight[0]);
		}
		JsonArray counts = new JsonArray();
		for (int i = 0; i < perBlueprint.length; i++) {
			JsonObject row = new JsonObject();
			row.addProperty("file", options.files().get(i));
			row.addProperty("placed", perBlueprint[i]);
			counts.add(row);
		}
		json.add("blueprints", counts);
		// What is really written: the accumulated region minus positions that already hold that block, and, with
		// keep_existing, minus positions over existing blocks (Axiom only writes there where the client has air; the
		// samples for the completion check must not expect blocks that stay as they are).
		ChunkedBlockRegion write = new ChunkedBlockRegion();
		Long2ObjectMap<CompressedBlockEntity> writeEntities = new Long2ObjectOpenHashMap<>();
		ClientThread.run(() -> {
			WorldReader reader = WorldReader.current();
			into.forEachEntry((x, y, z, state) -> {
				if (y < reader.minY() || y > reader.maxY()) {
					return;
				}
				BlockState existing = reader.get(x, y, z);
				CompressedBlockEntity entity = blockEntities.get(BlockPos.asLong(x, y, z));
				if (existing == null || (existing == state && entity == null)) {
					return;
				}
				if (options.keepExisting() && !existing.isAir()) {
					return;
				}
				write.addBlock(x, y, z, state);
				if (entity != null) {
					writeEntities.put(BlockPos.asLong(x, y, z), entity);
				}
				seen[0]++;
				AxiomBridge.Sample sample = new AxiomBridge.Sample(x, y, z, existing, state);
				if (samples.size() < 16) {
					samples.add(sample);
				} else {
					long slot = Math.floorMod(PositionHash.hash(x, y, z, seen[0]), seen[0]);
					if (slot < 16) {
						samples.set((int) slot, sample);
					}
				}
			});
		}, CALL);
		if (write.isEmpty()) {
			json.addProperty("changed_blocks", 0);
			json.addProperty("note", "Nothing to change: all points were skipped, or every stamped block already exists there or was filtered "
					+ "out by the mask or keep_existing.");
			return json;
		}
		if (options.dryRun()) {
			json.addProperty("dry_run", true);
			json.addProperty("would_write_blocks", write.count());
			json.add("bounds", new Box(write.min().getX(), write.min().getY(), write.min().getZ(), write.max().getX(), write.max().getY(), write.max().getZ()).toJson());
			return json;
		}
		context.progress(0.95, "Committing " + write.count() + " blocks to Axiom");
		String description = options.label() != null ? options.label() : "stamp " + plan.size() + " x " + (blueprints.size() == 1 ? options.files().getFirst() : blueprints.size() + " blueprints");
		JsonObject commit = AxiomBridge.commit(write, writeEntities.isEmpty() ? null : writeEntities, description, options.keepExisting(), samples,
				options.updateBlocks()).toJson();
		commit.entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
		if (options.updateBlocks()) {
			json.addProperty("block_updates", "requested");
		}
		return json;
	}
}
