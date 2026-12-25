package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.axiom.collections.PositionSet;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.AxiomBridge;
import io.github.duzzl.axiommcp.integration.AxiomMasks;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.ClientThread;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.SelectionAdapter;
import io.github.duzzl.axiommcp.integration.WorldReader;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.ReshapeCost;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Axiom's selection: select, modify_selection and run_operation (hollow, fill gaps, drain, ...). The selection is
 * the one the user sees in Axiom; these tools change it on purpose (run_operation with a target restores it).
 */
public final class SelectionTools {
	private static final Duration CALL = Duration.ofSeconds(30);
	private static final Set<TargetSpec.Kind> SHAPES = EnumSet.of(TargetSpec.Kind.BOX, TargetSpec.Kind.SPHERE, TargetSpec.Kind.CYLINDER);
	private static final String NOTE = " The selection is Axiom's own and visible to the user in the game; a selection change is not an "
			+ "undoable history entry (the user's selection undo steps are dropped). The result's previous_selection reports the bounds and "
			+ "block count from before; a box selection can be restored with select, any other shape cannot. Singleplayer only.";

	private SelectionTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerSelect(registry, jobs, config);
		registerModify(registry, jobs, config);
		registerOperation(registry, jobs, config);
	}

	// ---------------------------------------------------------------------------------------------------------------
	// select

	private static void registerSelect(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema magic = Schema.object()
				.property("seed", EditSchemas.point("The block the flood fill starts from."))
				.property("compare", Schema.string().enumValues("block", "state", "solid", "family", "non_air").defaultValue("block")
						.description("What counts as connected: block = same block (any state), state = exactly the same block state, "
								+ "solid = any block with collision, family = same material family (spruce planks/stairs/slabs/...), "
								+ "non_air = any non-air block. Default block."))
				.property("surface_only", Schema.bool().defaultValue(false)
						.description("Only blocks that touch air (the visible skin of a structure or terrain). Ignored when range > 1."))
				.property("range", Schema.integer().minimum(1).maximum(5).defaultValue(1)
						.description("Gap bridging: the flood may jump over gaps up to range-1 blocks wide (e.g. 3 selects a tree whose leaves "
								+ "do not quite touch). 1 = only directly connected. Default 1."))
				.property("limit", Schema.integer().minimum(100).maximum(config.limits.maxBlocksPerEdit).defaultValue(100_000)
						.description("Stop after about this many blocks (the fill ends up to 27 blocks early). Default 100000."))
				.property("propagate", Schema.array(Schema.string().enumValues("up", "down", "horizontal", "corners")).maxItems(4)
						.description("Directions the flood may spread to. Default all four: [\"up\",\"down\",\"horizontal\",\"corners\"]. "
								+ "[\"up\",\"down\"] selects a single column, [\"horizontal\"] a single layer."))
				.required("seed");
		Schema schema = Schema.object()
				.property("mode", Schema.string().enumValues("set", "add", "subtract", "intersect").defaultValue("set")
						.description("How the new area combines with the current selection: set = replace it (default), add = union, "
								+ "subtract = remove from it, intersect = keep only the overlap."))
				.property("boxes", Schema.array(EditSchemas.box("A box to select (inclusive corners).")).minItems(1).maxItems(64)
						.description("One or more boxes; several boxes form their union. Example: [{\"min\":[0,64,0],\"max\":[9,70,9]}]."))
				.property("target", EditSchemas.target(SHAPES, "A sphere or cylinder selects exactly those blocks."))
				.property("mask", Schema.string().maxLength(AxiomMasks.MAX_LENGTH).description("With boxes or target: only select positions "
						+ "inside them where this mask is true (e.g. \"block=#minecraft:logs\" or \"!block=air & above=air\"). With magic: "
						+ "an extra condition every flooded block must meet. " + AxiomMasks.SYNTAX))
				.property("magic", magic.description("Magic select: flood from a seed block over connected blocks, like Axiom's magic wand. "
						+ "Selects a whole tree, wall, building or terrain layer without knowing its bounds."))
				.property("clear", Schema.bool().description("true = empty the selection (use alone)."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30)
						.description(EditSchemas.WAIT_TEXT + " Default 30."));
		registry.tool(new Tool("select", "Select",
				"Sets, extends or trims Axiom's selection and returns its bounds and block count. Give exactly one of: boxes, target "
						+ "(sphere/cylinder/box), magic (flood select) or clear:true. mask limits boxes/target to matching blocks (\"mask-within-box\"). "
						+ "Examples: select a box {\"boxes\":[{\"min\":[0,64,0],\"max\":[9,70,9]}]}; every log in an area "
						+ "{\"target\":{\"box\":{...}},\"mask\":\"block=#minecraft:logs\"}; a whole tree {\"magic\":{\"seed\":[5,66,5],\"compare\":"
						+ "\"non_air\",\"range\":2}}; add a ball {\"mode\":\"add\",\"target\":{\"sphere\":{\"center\":[0,70,0],\"radius\":6}}}. "
						+ "Other tools take the selection as {\"target\":{\"selection\":true}}. Magic select and masks read the world, so the area "
						+ "must be loaded." + NOTE,
				schema.build(), false,
				args -> {
					int sources = (args.has("boxes") ? 1 : 0) + (args.has("target") ? 1 : 0) + (args.has("magic") ? 1 : 0)
							+ (args.has("clear") && args.get("clear").getAsBoolean() ? 1 : 0);
					if (sources != 1) {
						throw new InvalidSpecException("Give exactly one of boxes, target, magic or clear:true.");
					}
					SelectionAdapter.Mode mode = SelectionAdapter.Mode.parse(args.has("mode") ? args.get("mode").getAsString() : "set");
					String mask = args.has("mask") && !args.get("mask").getAsString().isBlank() ? args.get("mask").getAsString().trim() : null;
					if (args.has("clear") && args.get("clear").getAsBoolean() && mask != null) {
						throw new InvalidSpecException("clear takes no mask.");
					}
					SelectionPlan plan = args.has("magic") ? magicPlan(args.getAsJsonObject("magic"), mask) : shapePlan(args, mode, mask, config);
					return EditTools.submit(jobs, "select", "select " + plan.description(), args, context -> {
						SelectionAdapter.Part part = plan.resolve(context);
						JsonObject result = new JsonObject();
						JsonObject[] previous = new JsonObject[1];
						boolean changed = ClientThread.call(() -> {
							AxiomBridge.requireWorldNow();
							previous[0] = SelectionAdapter.describe();
							if (part == null) {
								SelectionAdapter.clear();
								return true;
							}
							return SelectionAdapter.apply(mode, part, config.limits.maxReadVolume);
						}, CALL);
						result.addProperty("mode", part == null ? "clear" : mode.name().toLowerCase(java.util.Locale.ROOT));
						if (!changed) {
							result.addProperty("note", "Nothing matched, so the selection was not changed.");
						}
						addSelection(result, previous[0]);
						if (plan.skippedUnloaded() > 0) {
							result.addProperty("skipped_unloaded_positions", plan.skippedUnloaded());
						}
						return result;
					});
				}));
	}

	/** What a select call computes: a part to combine, or null for clear. Resolved on the job thread. */
	private interface SelectionPlan {
		String description();

		SelectionAdapter.Part resolve(io.github.duzzl.mcpcore.jobs.JobContext context) throws Exception;

		default long skippedUnloaded() {
			return 0;
		}
	}

	private static void addSelection(JsonObject result, JsonObject previous) throws Exception {
		JsonObject now = ClientThread.call(SelectionAdapter::describe, CALL);
		result.add("selection", now == null ? emptySelection() : now);
		result.add("previous_selection", previous == null ? emptySelection() : previous);
	}

	private static JsonObject emptySelection() {
		JsonObject empty = new JsonObject();
		empty.addProperty("blocks", 0);
		return empty;
	}

	private static SelectionPlan shapePlan(JsonObject args, SelectionAdapter.Mode mode, String mask, AxiomMcpConfig config) throws ToolException {
		if (args.has("clear") && args.get("clear").getAsBoolean()) {
			return new SelectionPlan() {
				public String description() {
					return "clear";
				}

				public SelectionAdapter.Part resolve(io.github.duzzl.mcpcore.jobs.JobContext context) {
					return null;
				}
			};
		}
		List<Shape> shapes = new ArrayList<>();
		if (args.has("boxes")) {
			for (JsonElement element : args.getAsJsonArray("boxes")) {
				JsonObject box = element.getAsJsonObject();
				shapes.add(Shape.box(Box.of(TargetSpec.point(box.get("min"), "boxes.min"), TargetSpec.point(box.get("max"), "boxes.max"))));
			}
		} else {
			shapes.add(EditTools.shape(EditSchemas.readTarget(args, "target", SHAPES), config));
		}
		// Only one plain box that replaces the selection is free; everything else is built or combined position by position.
		boolean free = mode == SelectionAdapter.Mode.SET && shapes.size() == 1 && shapes.getFirst().isFullBox() && mask == null;
		long volume = shapes.stream().mapToLong(shape -> shape.bounds().volume()).reduce(0L, Box::saturatedSum);
		if (!free && volume > config.limits.maxReadVolume) {
			throw new ToolException("The areas' bounding boxes have " + volume + " positions; at most " + config.limits.maxReadVolume
					+ " can be combined with the selection, masked, or selected as a sphere/cylinder (limits.maxReadVolume). Split it, or use "
					+ "mode set with a single box."); 
		}
		String text = shapes.size() == 1 ? shapes.getFirst().describe() : shapes.size() + " boxes";
		long[] skipped = {0};
		return new SelectionPlan() {
			public String description() {
				return text + (mask == null ? "" : " where " + mask);
			}

			public SelectionAdapter.Part resolve(io.github.duzzl.mcpcore.jobs.JobContext context) throws Exception {
				if (shapes.size() == 1 && shapes.getFirst().isFullBox() && mask == null) {
					return SelectionAdapter.Part.box(shapes.getFirst().bounds());
				}
				PositionSet all = new PositionSet();
				for (Shape shape : shapes) {
					if (shape.isFullBox() && mask == null) {
						Box box = shape.bounds();
						all.addAABB(new BlockPos(box.minX(), box.minY(), box.minZ()), new BlockPos(box.maxX(), box.maxY(), box.maxZ()));
					} else {
						SelectionAdapter.Collected collected = SelectionAdapter.collect(shape, mask, context);
						skipped[0] += collected.skippedUnloaded();
						collected.set().forEach((x, y, z) -> all.add(x, y, z));
					}
				}
				return SelectionAdapter.Part.set(all);
			}

			public long skippedUnloaded() {
				return skipped[0];
			}
		};
	}

	private static SelectionPlan magicPlan(JsonObject magic, String mask) {
		int[] seed = TargetSpec.point(magic.get("seed"), "magic.seed");
		int compare = SelectionAdapter.compareMode(magic.has("compare") ? magic.get("compare").getAsString() : "block");
		boolean surface = EditSchemas.bool(magic, "surface_only", false);
		int range = EditSchemas.integer(magic, "range", 1);
		int limit = EditSchemas.integer(magic, "limit", 100_000);
		boolean up = true, down = true, horizontal = true, corners = true;
		if (magic.has("propagate")) {
			up = down = horizontal = corners = false;
			for (JsonElement element : magic.getAsJsonArray("propagate")) {
				switch (element.getAsString()) {
					case "up" -> up = true;
					case "down" -> down = true;
					case "horizontal" -> horizontal = true;
					default -> corners = true;
				}
			}
			if (range > 1) {
				corners = true;
			}
		}
		int flags = SelectionAdapter.propagationFlags(up, down, horizontal, corners);
		if (flags == 0) {
			throw new InvalidSpecException("propagate must contain at least one direction.");
		}
		return new SelectionPlan() {
			public String description() {
				return "magic from " + seed[0] + "," + seed[1] + "," + seed[2];
			}

			public SelectionAdapter.Part resolve(io.github.duzzl.mcpcore.jobs.JobContext context) throws Exception {
				SelectionAdapter.Flood flood = ClientThread.call(() -> {
					AxiomBridge.requireWorldNow();
					WorldReader reader = WorldReader.current();
					com.moulberry.axiom.mask.MaskElement element = mask == null ? new com.moulberry.axiom.mask.elements.ConstantMaskElement(true)
							: AxiomMasks.compile(mask, reader.level()).element();
					return SelectionAdapter.prepareFlood(new BlockPos(seed[0], seed[1], seed[2]), compare, surface, range, flags, element);
				}, CALL);
				context.progress(0.3, "Flooding from the seed block");
				PositionSet found = flood.run(limit);
				return SelectionAdapter.Part.set(found);
			}
		};
	}

	// ---------------------------------------------------------------------------------------------------------------
	// modify_selection

	private static void registerModify(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = Schema.object()
				.property("operation", Schema.string().enumValues("expand", "shrink", "distort", "smooth", "mask", "move")
						.description("expand/shrink = grow/erode the selection by amount blocks (spherical); distort = wobble the border with "
								+ "noise (organic edges); smooth = round off the border; mask = keep only selected blocks where the mask "
								+ "is true; move = shift the selection (not the blocks) by offset."))
				.property("amount", Schema.integer().minimum(1).maximum(64).defaultValue(2).description("expand/shrink: blocks. Default 2."))
				.property("noise_radius", Schema.number().minimum(1).maximum(64).defaultValue(5)
						.description("distort: size of the noise features in blocks (bigger = smoother wobble). Default 5."))
				.property("distance", Schema.number().minimum(1).maximum(10).defaultValue(2)
						.description("distort: how far the border may move, 1-10 (Gaussian spread). smooth: smoothing radius, 1-10. Default 2."))
				.property("threshold", Schema.number().minimum(0.01).maximum(1).defaultValue(0.5)
						.description("smooth: 0.01-1; lower keeps more of the border, higher cuts it back. Default 0.5."))
				.property("mask", Schema.string().maxLength(AxiomMasks.MAX_LENGTH).description("mask operation: mask expression. " + AxiomMasks.SYNTAX))
				.property("offset", EditSchemas.point("move: [dx, dy, dz] in blocks."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30)
						.description(EditSchemas.WAIT_TEXT + " Default 30."))
				.required("operation");
		registry.tool(new Tool("modify_selection", "Modify selection",
				"Reshapes Axiom's current selection: expand or shrink it, distort or smooth its border, keep only the blocks matching a "
						+ "mask, or move it. Needs a selection (see select). Examples: {\"operation\":\"expand\",\"amount\":3}; "
						+ "{\"operation\":\"mask\",\"mask\":\"!block=air\"} (drop empty air from a box selection); "
						+ "{\"operation\":\"move\",\"offset\":[0,10,0]}. Returns the new bounds and block count. The selection's bounding box must "
						+ "have at most " + config.limits.maxReadVolume + " positions; expand/shrink of a scattered selection (many lone "
						+ "blocks) with a large amount is refused because it would freeze the game." + NOTE,
				schema.build(), false,
				args -> {
					String operation = args.get("operation").getAsString();
					if (operation.equals("mask") && !args.has("mask")) {
						throw new InvalidSpecException("The mask operation needs the mask argument.");
					}
					if (operation.equals("move") && !args.has("offset")) {
						throw new InvalidSpecException("The move operation needs the offset argument.");
					}
					return EditTools.submit(jobs, "modify_selection", operation, args, context -> {
						JsonObject result = new JsonObject();
						JsonObject[] previous = new JsonObject[1];
						String[] note = new String[1];
						boolean grows = operation.equals("expand") || operation.equals("distort");
						int amount = EditSchemas.integer(args, "amount", 2);
						SelectionAdapter.Snapshot snapshot = ClientThread.call(() -> {
							AxiomBridge.requireWorldNow();
							previous[0] = SelectionAdapter.describe();
							if (previous[0] == null) {
								throw new InvalidSpecException("There is no selection. Use select first.");
							}
							SelectionAdapter.requireWorkable(config.limits.maxReadVolume, grows ? (operation.equals("expand") ? amount : 12) : 0);
							return SelectionAdapter.snapshot();
						}, CALL);
						if (operation.equals("mask")) {
							// Tested in batches on a copy, then the selection is replaced once.
							long removed = SelectionAdapter.applyMask(args.get("mask").getAsString().trim(), config.limits.maxReadVolume, context);
							note[0] = removed + " positions were removed from the selection.";
						} else {
							if (operation.equals("expand") || operation.equals("shrink")) {
								// Axiom's expand/shrink run in one go on the game thread; their cost grows with the border and the radius.
								long work = SelectionAdapter.reshapeWork(snapshot, amount, context);
								if (work > ReshapeCost.MAX_WORK) {
									throw new InvalidSpecException("This " + operation + " would take about " + work + " steps on the game thread (more than "
											+ ReshapeCost.MAX_WORK + "): the selection has a long or scattered border. Use a smaller amount, or select a "
											+ "solid area (e.g. a box) instead of many scattered blocks.");
								}
							}
							ClientThread.run(() -> {
								AxiomBridge.requireWorldNow();
								SelectionAdapter.requireUnchanged(snapshot);
								switch (operation) {
									case "expand" -> SelectionAdapter.expand(amount);
									case "shrink" -> SelectionAdapter.shrink(amount);
									case "distort" -> SelectionAdapter.distort(args.has("noise_radius") ? args.get("noise_radius").getAsFloat() : 5F,
											args.has("distance") ? args.get("distance").getAsFloat() : 2F);
									case "smooth" -> SelectionAdapter.smooth(args.has("distance") ? args.get("distance").getAsFloat() : 2F,
											args.has("threshold") ? args.get("threshold").getAsFloat() : 0.5F);
									default -> {
										int[] offset = TargetSpec.point(args.get("offset"), "offset");
										SelectionAdapter.move(offset[0], offset[1], offset[2]);
									}
								}
							}, CALL);
						}
						result.addProperty("operation", operation);
						if (note[0] != null) {
							result.addProperty("note", note[0]);
						}
						addSelection(result, previous[0]);
						return result;
					});
				}));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// run_operation

	private static void registerOperation(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = Schema.object()
				.property("operation", Schema.string().enumValues("hollow", "fill_gaps", "fill_unreachable", "fill_nearest", "drain", "waterlog",
								"simulate_gravity", "update_blocks")
						.description("hollow = remove the inside of solid volumes, keeping a shell that touches the outside air; fill_gaps = "
								+ "fill enclosed air pockets that cannot reach the outside with block; fill_unreachable = replace everything "
								+ "enclosed (air and blocks) that cannot be reached from the outside with block; fill_nearest = fill every air "
								+ "block of the selection with its nearest non-air block (seals holes, extends textures); drain = remove "
								+ "water, kelp, seagrass and waterlogging; waterlog = waterlog waterloggable blocks and fill air with water; "
								+ "simulate_gravity = let the blocks of the selection fall straight down until they rest on solid ground (the ground can be below the selection); "
								+ "update_blocks = recompute shapes (fences, walls, panes, stairs, redstone) from their neighbours."))
				.property("block", Schema.string().maxLength(256).description("fill_gaps and fill_unreachable: the block to fill with, e.g. \"stone\"."))
				.property("target", EditSchemas.target(EnumSet.of(TargetSpec.Kind.BOX, TargetSpec.Kind.SPHERE, TargetSpec.Kind.CYLINDER,
						TargetSpec.Kind.SELECTION), "Default: the current Axiom selection. With another target the user's selection is "
						+ "put back afterwards."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30)
						.description(EditSchemas.WAIT_TEXT + " Default 30."))
				.required("operation");
		registry.tool(new Tool("run_operation", "Run operation",
				"Runs one of Axiom's selection operations on the current selection (or on a target). The change is one Axiom history entry "
						+ "(Axiom's own description, e.g. \"Hollowed ...\"; undo it with undo/revert_to, not with the in-game undo key outside "
						+ "Axiom's editor); the result has changed_blocks, bounds and history_index. An operation that finds nothing to change "
						+ "answers with changed_blocks 0 (drain, waterlog and update_blocks at once, the others after about 8 seconds). Examples: "
						+ "hollow out a filled building {\"operation\":\"hollow\",\"target\":{\"box\":{...}}}; seal a cave ceiling "
						+ "{\"operation\":\"fill_gaps\",\"block\":\"stone\"}; remove water from a lake {\"operation\":\"drain\"}. The area must be "
						+ "loaded and have at most " + config.limits.maxReadVolume + " positions in its bounding box. fill_* operations only "
						+ "see the blocks inside the selection: include a margin of air (or the outside) around the structure. To change "
						+ "single blocks use fill/replace instead. Singleplayer only.",
				schema.build(), false,
				args -> {
					SelectionAdapter.Operation operation = SelectionAdapter.Operation.parse(args.get("operation").getAsString());
					BlockState block = null;
					if (operation.needsBlock()) {
						if (!args.has("block")) {
							throw new InvalidSpecException("The " + operation.id + " operation needs the block argument.");
						}
						block = Blocks.resolve(args.get("block").getAsString());
					}
					BlockState fill = block;
					TargetSpec target = args.has("target") ? EditSchemas.readTarget(args, "target", EnumSet.of(TargetSpec.Kind.BOX,
							TargetSpec.Kind.SPHERE, TargetSpec.Kind.CYLINDER, TargetSpec.Kind.SELECTION)) : null;
					boolean explicit = target != null && target.kind() != TargetSpec.Kind.SELECTION;
					Shape shape = explicit ? EditTools.shape(target, config) : null;
					return EditTools.submit(jobs, "run_operation", operation.id, args, context -> {
						SelectionAdapter.Part temporary = null;
						if (shape != null) {
							temporary = shape.isFullBox() ? SelectionAdapter.Part.box(shape.bounds())
									: SelectionAdapter.Part.set(SelectionAdapter.collect(shape, null, context).set());
						}
						context.progress(0.5, "Running " + operation.id);
						AxiomBridge.InternalPush pushed = SelectionAdapter.runOperation(operation, fill, temporary, config.limits.maxReadVolume);
						if (pushed == null) {
							JsonObject none = new JsonObject();
							none.addProperty("changed_blocks", 0);
							none.addProperty("note", "Axiom created no history entry: the operation found nothing to change.");
							return none;
						}
						return pushed.commit().toJson();
					});
				}));
	}
}
