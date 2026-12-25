package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.AxiomFamilies;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.LevelPin;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.FillMode;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.JobReply;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.Job;
import io.github.duzzl.mcpcore.jobs.JobLimitException;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.jobs.JobTask;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import io.github.duzzl.mcpcore.tools.ToolResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Basic block edits: set_blocks, fill, replace, clear. Every edit becomes one entry in Axiom's history.
 */
public final class EditTools {
	static final int MAX_SET_BLOCKS = 100_000;
	static final int MAX_NBT_LENGTH = 65_536;
	private static final String COMMON = " Every edit is one entry in Axiom's undo history (description starts with \"AI: \"); the "
			+ "result has changed_blocks, bounds and history_index (use undo/revert_to). Only positions whose block actually "
			+ "changes are written. Positions in chunks the client has not loaded are refused, so stay near the area. Axiom "
			+ "writes blocks without block updates; update_blocks (default true) fixes shapes and starts fluids afterwards. "
			+ "A warning says when the edit left the player inside blocks. Singleplayer only.";

	private EditTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerSetBlocks(registry, jobs, config);
		registerFill(registry, jobs, config);
		registerReplace(registry, jobs, config);
		registerClear(registry, jobs, config);
	}

	private static void registerSetBlocks(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema entry = Schema.object()
				.property("pos", EditSchemas.point("Block position [x, y, z]."))
				.property("block", Schema.string().maxLength(BlockSpec.MAX_LENGTH).description("Block state, e.g. \"oak_door[half=lower,facing=north]\"."))
				.property("nbt", Schema.string().maxLength(MAX_NBT_LENGTH)
						.description("Optional block entity data as SNBT, in the form read_blocks returns with include_block_entities. "
								+ "Only for blocks with a block entity. Examples: sign text {front_text:{messages:['Mill','','','']}} (plain strings are the text); "
								+ "chest/barrel contents {Items:[{Slot:0b,id:\"minecraft:bread\",count:3}]}; banner {patterns:[{color:\"red\","
								+ "pattern:\"minecraft:stripe_middle\"}]}. With nbt the block is written even if its state is already there, so "
								+ "this also changes existing signs and containers in place (the old data is replaced, not merged)."))
				.required("pos", "block");
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("blocks", Schema.array(entry).minItems(1).maxItems(MAX_SET_BLOCKS)
						.description("Blocks to place, up to " + MAX_SET_BLOCKS + ". A later entry for the same position wins. The whole "
								+ "request may be at most " + config.server.maxRequestBytes + " bytes (server.maxRequestBytes, max_request_bytes "
								+ "in server_info; the default fits " + MAX_SET_BLOCKS + " entries of about 160 bytes each); split larger lists "
								+ "into several calls."))
				.property(io.github.duzzl.axiommcp.integration.ActiveContentFilter.ALLOW_ARG, Schema.bool().defaultValue(false)
						.description(io.github.duzzl.axiommcp.integration.ActiveContentFilter.ALLOW_DESCRIPTION)))
				.required("blocks");
		registry.tool(new Tool("set_blocks", "Set blocks",
				"Places an explicit list of blocks, each with its own position and full block state (for details: doors, stairs with "
						+ "facing, lanterns), optionally with block entity data (sign text, chest contents, banner patterns). Give double "
						+ "blocks (doors, beds, tall plants) both halves. Blocks that need support (lanterns, torches, plants, doors) drop "
						+ "when it is missing: block_update_changes in the result lists what the block updates removed. One unknown or invalid "
						+ "block refuses the whole request (nothing is written); the error lists every unknown id of the request with "
						+ "close matches, so fix them all before resending (block_info checks a list)." + COMMON,
				schema.build(), false,
				args -> {
					JsonArray list = args.getAsJsonArray("blocks");
					Map<Long, BlockState> placed = new LinkedHashMap<>();
					it.unimi.dsi.fastutil.longs.Long2ObjectMap<net.minecraft.nbt.CompoundTag> entities = null;
					// Resolve every distinct block string first, so all unknown ids are reported in one refusal.
					java.util.Set<String> texts = new java.util.LinkedHashSet<>();
					for (int i = 0; i < list.size(); i++) {
						texts.add(list.get(i).getAsJsonObject().get("block").getAsString());
					}
					Map<String, BlockState> resolved = Blocks.resolveAll(texts);
					int[] height = buildHeight();
					for (int i = 0; i < list.size(); i++) {
						JsonObject item = list.get(i).getAsJsonObject();
						int[] pos = TargetSpec.point(item.get("pos"), "blocks[" + i + "].pos");
						if (height != null && (pos[1] < height[0] || pos[1] > height[1])) {
							throw new InvalidSpecException("blocks[" + i + "].pos has y = " + pos[1] + ", outside this dimension's build height "
									+ height[0] + ".." + height[1] + ". Nothing was changed.");
						}
						String text = item.get("block").getAsString();
						BlockState state = resolved.get(text);
						long key = BlockPos.asLong(pos[0], pos[1], pos[2]);
						placed.put(key, state);
						if (entities != null) {
							// A later entry for the same position wins, also for its data.
							entities.remove(key);
						}
						if (item.has("nbt") && !item.get("nbt").isJsonNull()) {
							if (entities == null) {
								entities = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
							}
							entities.put(key, parseBlockEntity(item.get("nbt").getAsString(), state, i));
						}
					}
					int[] positions = new int[placed.size() * 3];
					int index = 0;
					for (long key : placed.keySet()) {
						positions[index++] = BlockPos.getX(key);
						positions[index++] = BlockPos.getY(key);
						positions[index++] = BlockPos.getZ(key);
					}
					String note = EditSchemas.label(args) != null ? EditSchemas.label(args) : "set " + placed.size() + " blocks";
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					var blockEntities = entities;
					boolean allowActive = EditSchemas.bool(args, io.github.duzzl.axiommcp.integration.ActiveContentFilter.ALLOW_ARG, false);
					return submit(jobs, "set_blocks", note, args, context -> EditEngine.run(EditEngine.listSource(positions),
							(x, y, z, existing, reader) -> placed.get(BlockPos.asLong(x, y, z)), options, note,
							config.limits.maxBlocksPerEdit, context, blockEntities, allowActive));
				}));
	}

	private static void registerFill(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("palette", EditSchemas.palette("Block(s) to fill with."))
				.property("mode", Schema.string().enumValues("all", "walls", "outline", "top", "bottom", "inside").defaultValue("all")
						.description("Which part of the target: all (default), walls (vertical sides, all heights), outline (hollow shell: "
								+ "walls + top + bottom), top (top layer), bottom (floor layer), inside (interior without the shell). "
								+ "Works for every target shape: a sphere with outline is a hollow ball, a cylinder with walls a tube."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target", "palette");
		registry.tool(new Tool("fill", "Fill",
				"Fills a target (box, sphere, cylinder or the Axiom selection) with one block or a weighted palette. Examples: "
						+ "solid stone box {\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,68,9]}},\"palette\":\"stone\"}; hollow "
						+ "room: same with \"mode\":\"outline\"; textured wall: palette [{\"block\":\"stone_bricks\",\"weight\":6},"
						+ "{\"block\":\"cracked_stone_bricks\",\"weight\":2},{\"block\":\"mossy_stone_bricks\",\"weight\":1}]; only fill air: "
						+ "keep_existing true." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Palette<BlockState> palette = Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args));
					FillMode mode = FillMode.parse(args.has("mode") ? args.get("mode").getAsString() : "all");
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = shape(target, config);
					String note = "fill " + shape.describe() + (mode == FillMode.ALL ? "" : " " + mode.id()) + " " + palette.describe(Blocks::id);
					return submit(jobs, "fill", note, args, context -> EditEngine.run(EditEngine.shapeSource(shape, mode),
							(x, y, z, existing, reader) -> palette.pick(x, y, z), options, note, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerReplace(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("from", Schema.array(Schema.string().maxLength(BlockSpec.MAX_LENGTH)).minItems(1).maxItems(64)
						.description("Which existing blocks to replace: block ids (\"stone\" = any state), block states with properties "
								+ "(\"oak_stairs[half=top]\" = only those values) or tags (\"#minecraft:logs\", \"#leaves\"). Omit to "
								+ "replace every non-air block; combine with mask for conditions like \"above=air\"."))
				.property("palette", EditSchemas.palette("Replacement block(s)."))
				.property("copy_properties", Schema.bool().defaultValue(false)
						.description("Copy the properties the new block shares with the old one (stair facing/half, slab type, log axis, "
								+ "waterlogged ...). Default false."))
				.property("type_replace", Schema.bool().defaultValue(false)
						.description("Swap the material family instead: each palette block must be a family base block (e.g. "
								+ "\"spruce_planks\", \"stone_bricks\"); old stairs become spruce stairs, slabs spruce slabs, fences spruce "
								+ "fences, full blocks the base block, keeping shape properties (Axiom's type replace). Blocks that belong "
								+ "to no material family (glass, torches, chests, dirt, water) are left unchanged. Use from to limit it further, e.g. [\"#minecraft:planks\",\"#minecraft:wooden_stairs\",\"#minecraft:wooden_slabs\"]."))
				.property("seed", EditSchemas.seedProperty()))
				.required("target", "palette");
		registry.tool(new Tool("replace", "Replace",
				"Replaces existing blocks in a target with a palette. Examples: weather a wall {\"from\":[\"stone_bricks\"],\"palette\":"
						+ "[{\"block\":\"stone_bricks\",\"weight\":3},{\"block\":\"mossy_stone_bricks\",\"weight\":1}]}; grass on top "
						+ "of dirt {\"from\":[\"dirt\"],\"mask\":\"above=air\",\"palette\":\"grass_block\"}; oak house to spruce "
						+ "{\"palette\":\"spruce_planks\",\"type_replace\":true,\"from\":[\"#minecraft:planks\",\"#minecraft:wooden_stairs\"]}."
						+ COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					// palette and from are checked together, so every unknown block of the call is reported at once.
					io.github.duzzl.axiommcp.world.BlockProblems problems = new io.github.duzzl.axiommcp.world.BlockProblems();
					Palette<BlockState> palette = problems.part(() -> Blocks.resolvePalette(args.get("palette"), EditSchemas.seed(args)));
					Predicate<BlockState> from;
					String fromText;
					if (args.has("from")) {
						List<String> conditions = new ArrayList<>();
						args.getAsJsonArray("from").forEach(e -> conditions.add(e.getAsString()));
						from = problems.part(() -> Blocks.matcher(conditions));
						fromText = String.join(",", conditions);
					} else {
						from = state -> !state.isAir();
						fromText = "all";
					}
					problems.throwIfAny();
					boolean copy = EditSchemas.bool(args, "copy_properties", false);
					boolean typeReplace = EditSchemas.bool(args, "type_replace", false);
					Palette<AxiomFamilies.Family> families = null;
					if (typeReplace) {
						families = palette.map(state -> {
							AxiomFamilies.Family family = AxiomFamilies.forBase(state.getBlock());
							if (family == null) {
								throw new InvalidSpecException("'" + Blocks.id(state) + "' is not the base block of a family, so it cannot be a "
										+ "type_replace target. Use a base block such as spruce_planks, stone_bricks, cut_copper; block_info "
										+ "shows whether a block works.");
							}
							return family;
						});
					}
					Palette<AxiomFamilies.Family> familyPalette = families;
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = shape(target, config);
					String note = (typeReplace ? "type replace " : "replace ") + fromText + " -> " + palette.describe(Blocks::id)
							+ " in " + shape.describe();
					BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
					return submit(jobs, "replace", note, args, context -> EditEngine.run(EditEngine.shapeSource(shape, FillMode.ALL),
							(x, y, z, existing, reader) -> {
								if (!from.test(existing)) {
									return null;
								}
								if (familyPalette != null) {
									// Only blocks of some material family are converted; glass, torches, chests, dirt ... stay.
									// Axiom's typeReplace would turn any other block into the target family's base block.
									if (!AxiomFamilies.inFamily(existing.getBlock())) {
										return null;
									}
									return AxiomFamilies.typeReplace(existing, familyPalette.pick(x, y, z), mutable.set(x, y, z), reader.level());
								}
								BlockState next = palette.pick(x, y, z);
								return copy ? Blocks.copyProperties(existing, next) : next;
							}, options, note, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerClear(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("target", EditSchemas.target(TargetSpec.BASIC, null))
				.property("only", Schema.array(Schema.string().maxLength(BlockSpec.MAX_LENGTH)).minItems(1).maxItems(64)
						.description("Only clear these blocks or tags, e.g. [\"#minecraft:leaves\",\"#minecraft:flowers\",\"short_grass\"]. "
								+ "Omit to clear everything.")))
				.required("target");
		registry.tool(new Tool("clear", "Clear",
				"Sets a target to air, optionally only some blocks (clear foliage, carve a room, remove a test build). Example: "
						+ "remove trees in an area {\"target\":{\"box\":{...}},\"only\":[\"#minecraft:logs\",\"#minecraft:leaves\"]}." + COMMON,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", TargetSpec.BASIC);
					Predicate<BlockState> only = null;
					String onlyText = "";
					if (args.has("only")) {
						List<String> conditions = new ArrayList<>();
						args.getAsJsonArray("only").forEach(e -> conditions.add(e.getAsString()));
						only = Blocks.matcher(conditions);
						onlyText = " " + String.join(",", conditions);
					}
					Predicate<BlockState> filter = only;
					BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
					EditEngine.Options options = EditSchemas.readOptions(args, true);
					Shape shape = shape(target, config);
					String note = "clear" + onlyText + " in " + shape.describe();
					return submit(jobs, "clear", note, args, context -> EditEngine.run(EditEngine.shapeSource(shape, FillMode.ALL),
							(x, y, z, existing, reader) -> filter == null || filter.test(existing) ? air : null,
							options, note, config.limits.maxBlocksPerEdit, context));
				}));
	}

	/**
	 * Parses one entry's block entity SNBT. Position and type keys are dropped: the entry's position and block decide.
	 */
	static net.minecraft.nbt.CompoundTag parseBlockEntity(String snbt, BlockState state, int index) {
		if (!state.hasBlockEntity()) {
			throw new InvalidSpecException("blocks[" + index + "] has nbt, but " + Blocks.id(state) + " has no block entity data. "
					+ "nbt works for blocks like signs, chests, barrels, banners, decorated pots, lecterns and player heads.");
		}
		net.minecraft.nbt.CompoundTag tag;
		try {
			tag = net.minecraft.nbt.TagParser.parseCompoundFully(snbt);
		} catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
			throw new InvalidSpecException("blocks[" + index + "].nbt is not valid SNBT: " + e.getMessage());
		}
		for (String key : new String[]{"x", "y", "z", "id"}) {
			tag.remove(key);
		}
		return tag;
	}

	/** The current level's build height {min_y, max_y}, or null when no level is loaded (the edit then refuses later). */
	private static int[] buildHeight() throws ToolException {
		try {
			return io.github.duzzl.axiommcp.integration.ClientThread.call(() -> {
				var level = net.minecraft.client.Minecraft.getInstance().level;
				return level == null ? null : new int[]{level.getMinY(), level.getMaxY()};
			}, java.time.Duration.ofSeconds(5));
		} catch (Exception e) {
			throw new ToolException(io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
	}

	/** Resolves the target and checks its volume against the limits before anything is enumerated. */
	static Shape shape(TargetSpec target, AxiomMcpConfig config) throws ToolException {
		Shape shape;
		try {
			shape = EditEngine.resolve(target);
		} catch (InvalidSpecException e) {
			throw e;
		} catch (Exception e) {
			throw new ToolException(io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
		long volume = shape.bounds().volume();
		long limit = Math.max((long) config.limits.maxBlocksPerEdit, config.limits.maxReadVolume) * 4L;
		if (volume > limit) {
			throw new ToolException("The target's bounding box has " + volume + " positions; at most " + limit
					+ " are allowed per call (limits.maxBlocksPerEdit = " + config.limits.maxBlocksPerEdit + " changed blocks). Split it.");
		}
		return shape;
	}

	static ToolResult submit(JobManager jobs, String type, String description, JsonObject args, JobTask task) throws ToolException {
		Job job;
		try {
			job = jobs.submit(type, description, LevelPin.pinned(task));
		} catch (JobLimitException e) {
			throw new ToolException(e.getMessage());
		}
		return JobReply.direct(jobs, job, args, 30);
	}
}
