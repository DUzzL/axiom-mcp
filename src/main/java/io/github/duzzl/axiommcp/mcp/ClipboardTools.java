package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.ActiveContentFilter;
import io.github.duzzl.axiommcp.integration.ClipboardAdapter;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.axiommcp.world.Transforms;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import net.minecraft.core.Direction;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Axiom's clipboard: copy, paste and transform_clipboard. Blueprint and schematic tools live in
 * {@link BlueprintTools} and {@link SchematicTools}.
 */
public final class ClipboardTools {
	private static final Set<TargetSpec.Kind> KINDS = TargetSpec.BASIC;
	private static final String CLIPBOARD = " The clipboard is Axiom's own (the user can paste it too); coordinates inside it are relative to "
			+ "the centre of what was copied. Singleplayer only.";

	private ClipboardTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerCopy(registry, jobs, config);
		registerPaste(registry, jobs, config);
		registerTransform(registry, jobs, config);
	}

	private static void registerCopy(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = Schema.object()
				.property("target", EditSchemas.target(KINDS, null))
				.property("cut", Schema.bool().defaultValue(false)
						.description("Also remove the copied blocks from the world (one undoable history entry \"AI: cut ...\"). Entities are never removed."))
				.property("include_air", Schema.bool().defaultValue(false)
						.description("Copy air too, so pasting later clears the destination (useful for moving a build or carving a room shape). "
								+ "Default false: only solid blocks, air stays untouched when pasting."))
				.property("include_entities", Schema.bool().defaultValue(false)
						.description("Also copy entities inside the target (item frames, armor stands, paintings, displays; not players or mobs "
								+ "that cannot be saved). Default false."))
				.property("name", Schema.string().maxLength(100).description("Optional name for the clipboard (shown in Axiom, used as default when saving a blueprint)."))
				.property("description", EditSchemas.descriptionProperty().description("With cut: your own label for the cut's history entry "
						+ "(Axiom's history shows \"AI: <description>\"). Default: \"cut <n> blocks\"."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30).description(EditSchemas.WAIT_TEXT + " Default 30."))
				.required("target");
		registry.tool(new Tool("copy", "Copy",
				"Copies the blocks of a target (box, sphere, cylinder or the selection) into Axiom's clipboard, replacing what was there. "
						+ "Returns the clipboard size, block count and a block census, plus source_bounds (where it came from). Use paste to place "
						+ "it, save_blueprint to keep it, export_schematic to share it. With cut:true the area is cleared in the same call. Uses Axiom's own copy; refused while the user has an Axiom placement "
						+ "preview open. "
						+ "Example: {\"target\":{\"box\":{\"min\":[0,64,0],\"max\":[9,70,9]}},\"include_entities\":true}." + CLIPBOARD,
				schema.build(), false,
				args -> {
					TargetSpec target = EditSchemas.readTarget(args, "target", KINDS);
					Shape shape = EditTools.shape(target, config);
					boolean cut = EditSchemas.bool(args, "cut", false);
					boolean air = EditSchemas.bool(args, "include_air", false);
					boolean entities = EditSchemas.bool(args, "include_entities", false);
					String name = args.has("name") ? args.get("name").getAsString() : null;
					return EditTools.submit(jobs, "copy", (cut ? "cut " : "copy ") + shape.describe(), args,
							context -> ClipboardAdapter.copy(shape, cut, air, entities, name, EditSchemas.label(args),
									config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerPaste(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = Schema.object()
				.property("position", EditSchemas.point("Where to put the clipboard; which point of it lands here is set by anchor."))
				.property("anchor", Schema.string().enumValues("min", "center", "bottom_center").defaultValue("min")
						.description("Which point of the pasted blocks sits at position: min = the lowest x/y/z corner of their bounding box "
								+ "(default), center = the middle of the box, bottom_center = the middle of the footprint at the lowest layer "
								+ "(good for trees and buildings: position is the ground block they stand on). Applies after rotate and flip."))
				.property("rotate", Schema.integer().minimum(-360).maximum(360).defaultValue(0)
						.description("Rotation in degrees, a multiple of 90, clockwise seen from above for the y axis (90 turns a north-facing "
								+ "stair to face east). Blocks keep working: stairs, logs and doors are rotated properly. Default 0."))
				.property("axis", Schema.string().enumValues("y", "x", "z").defaultValue("y")
						.description("Axis to rotate about. y (default) = turn horizontally; x or z tip the build over."))
				.property("flip", Schema.array(Schema.string().enumValues("x", "y", "z")).maxItems(3)
						.description("Axes to mirror, applied before the rotation: [\"x\"] swaps east and west, [\"z\"] north and south, "
								+ "[\"y\"] turns it upside down."))
				.property("snap_to_ground", Schema.bool().defaultValue(false)
						.description("Move the paste vertically (up to 64 blocks) so its bottom rests on the terrain, like Axiom's snap to ground."))
				.property("paste_air", Schema.bool().defaultValue(true)
						.description("Whether air in the clipboard overwrites existing blocks. Only matters when the clipboard was copied with "
								+ "include_air (or came from a schematic, which contains air). Default true; false pastes only the solid blocks."))
				.property("keep_existing", Schema.bool().defaultValue(false)
						.description("Do not overwrite existing blocks (air and replaceable blocks such as grass are still replaced). Default false."))
				.property("paste_entities", Schema.bool().defaultValue(true)
						.description("Also spawn the clipboard's entities (item frames, armor stands, ...). Default true. Command block and "
								+ "spawner minecarts and primed or summoned explosives, lightning and bosses are removed unless allow_active_block_entities is true."))
				.property(ActiveContentFilter.ALLOW_ARG, Schema.bool().defaultValue(false).description(ActiveContentFilter.ALLOW_DESCRIPTION))
				.property("dry_run", Schema.bool().defaultValue(false)
						.description("Report how many blocks would change and their bounds without changing the world."))
				.property("update_blocks", Schema.bool().defaultValue(true)
						.description("After the paste, let the server recompute block shapes from their neighbours and tick fluids in the bounds "
								+ "(fences/walls/panes/stairs connect, water flows). Default true; these follow-up changes are not in the history."))
				.property("description", EditSchemas.descriptionProperty())
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30)
						.description(EditSchemas.WAIT_TEXT + " Default 30."))
				.required("position");
		registry.tool(new Tool("paste", "Paste",
				"Pastes Axiom's clipboard (from copy, load_blueprint, import_schematic or the user) into the world as one undoable history "
						+ "entry, with block entities (chests, signs) and entities; active content (command blocks, structure blocks, spawners, click "
						+ "events, primed explosives, command block minecarts) is neutralised unless allow_active_block_entities is true (result field active_content). Rotation, flip and anchor are applied first (the anchor decides "
						+ "which point of the pasted blocks sits at position); the result's bounds cover the blocks that actually changed. Blocks that are "
						+ "already there but have other data (a sign text, chest contents) get the clipboard's data as a separate history entry (updated_block_data). Examples: a copy of a tower 20 blocks east {\"position\":[20,64,0]}; the same "
						+ "turned a quarter turn and mirrored {\"position\":[20,64,0],\"rotate\":90,\"flip\":[\"x\"]}; a tree standing on the "
						+ "ground at a spot {\"position\":[5,70,5],\"anchor\":\"bottom_center\",\"snap_to_ground\":true}. Refused while the user "
						+ "has an Axiom placement preview open and deselects the user's active Axiom tool. update_blocks (default true) reconnects fences, walls and stairs afterwards."
						+ CLIPBOARD,
				schema.build(), false,
				args -> {
					int[] position = TargetSpec.point(args.get("position"), "position");
					Transforms.Anchor anchor = Transforms.Anchor.parse(args.has("anchor") ? args.get("anchor").getAsString() : "min");
					int rotate = EditSchemas.integer(args, "rotate", 0);
					Transforms.quarterTurnsCounterClockwise(rotate);
					Direction.Axis axis = Direction.Axis.valueOf((args.has("axis") ? args.get("axis").getAsString() : "y").toUpperCase(Locale.ROOT));
					Set<Direction.Axis> flip = EnumSet.noneOf(Direction.Axis.class);
					if (args.has("flip")) {
						for (JsonElement element : args.getAsJsonArray("flip")) {
							flip.add(Direction.Axis.valueOf(element.getAsString().toUpperCase(Locale.ROOT)));
						}
					}
					ClipboardAdapter.PasteOptions options = new ClipboardAdapter.PasteOptions(position, anchor, rotate, axis, flip,
							EditSchemas.bool(args, "snap_to_ground", false), EditSchemas.bool(args, "paste_air", true),
							EditSchemas.bool(args, "keep_existing", false), EditSchemas.bool(args, "paste_entities", true),
							EditSchemas.bool(args, "dry_run", false), EditSchemas.bool(args, "update_blocks", true),
							EditSchemas.bool(args, ActiveContentFilter.ALLOW_ARG, false), EditSchemas.label(args));
					return EditTools.submit(jobs, "paste", "paste at " + position[0] + "," + position[1] + "," + position[2], args,
							context -> ClipboardAdapter.paste(options, config.limits.maxBlocksPerEdit, context));
				}));
	}

	private static void registerTransform(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = Schema.object()
				.property("rotate", Schema.object()
						.property("x", Schema.number().minimum(-360).maximum(360).defaultValue(0).description("Degrees about the x axis (right-hand rule)."))
						.property("y", Schema.number().minimum(-360).maximum(360).defaultValue(0)
								.description("Degrees about the vertical y axis, clockwise seen from above (like paste's rotate)."))
						.property("z", Schema.number().minimum(-360).maximum(360).defaultValue(0).description("Degrees about the z axis (right-hand rule)."))
						.description("Rotation by any angle (Axiom's RotSprite: the build is upscaled 3x, rotated and sampled back, so edges stay "
								+ "clean). Example: {\"y\":45}. Block states (stair facing) are not rotated; for multiples of 90 use paste rotate. Because of the "
								+ "3x upscale the clipboard may have at most limits.maxBlocksPerEdit / 27 blocks (" + config.limits.maxBlocksPerEdit / 27 + ")."))
				.property("scale", Schema.integer().minimum(1).maximum(3).defaultValue(1)
						.description("2 or 3 = smooth upscaling by that factor (Scale2x/Scale3x corner smoothing); the clipboard gets 8x or 27x as "
								+ "many blocks. Default 1 (none). Applied after the rotation."))
				.property("scale_non_solid", Schema.bool().defaultValue(false)
						.description("Whether non-solid blocks (flowers, torches, ladders) are scaled too. Default false."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30).description(EditSchemas.WAIT_TEXT + " Default 30."));
		registry.tool(new Tool("transform_clipboard", "Transform clipboard",
				"Rotates the clipboard by an arbitrary angle and/or scales it 2x or 3x with Axiom's voxel algorithms, replacing the "
						+ "clipboard. Use it for a tilted tower or a bigger copy of a small model, then paste. Lossy: block entities and entities are "
						+ "dropped and the result may differ in detail (undo = copy again). Examples: {\"rotate\":{\"y\":30}}; {\"scale\":2}." + CLIPBOARD,
				schema.build(), false,
				args -> {
					double[] rotation = null;
					if (args.has("rotate")) {
						JsonObject rotate = args.getAsJsonObject("rotate");
						rotation = new double[]{rotate.has("x") ? rotate.get("x").getAsDouble() : 0, rotate.has("y") ? rotate.get("y").getAsDouble() : 0,
								rotate.has("z") ? rotate.get("z").getAsDouble() : 0};
					}
					int scale = EditSchemas.integer(args, "scale", 1);
					if (rotation == null && scale == 1) {
						throw new InvalidSpecException("Nothing to do: give rotate and/or scale 2 or 3.");
					}
					double[] angles = rotation;
					boolean nonSolid = EditSchemas.bool(args, "scale_non_solid", false);
					return EditTools.submit(jobs, "transform_clipboard", "transform clipboard", args,
							context -> ClipboardAdapter.transform(angles, scale, nonSolid, config.limits.maxBlocksPerEdit, context));
				}));
	}
}
