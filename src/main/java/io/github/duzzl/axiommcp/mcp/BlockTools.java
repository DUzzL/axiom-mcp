package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.integration.AxiomColours;
import io.github.duzzl.axiommcp.integration.AxiomFamilies;
import io.github.duzzl.axiommcp.integration.Blocks;
import io.github.duzzl.axiommcp.integration.ClientThread;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.ColourMath;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.UnknownBlockException;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Knowledge about blocks: properties, tags, families and colours (Axiom's block colour map), colour search and
 * gradients.
 */
public final class BlockTools {
	/** The first colour-map call computes colours from all block textures. */
	private static final Duration COLOUR_TIMEOUT = Duration.ofSeconds(60);
	static final int MAX_BLOCK_INFO = 64;

	private BlockTools() {
	}

	public static void register(McpRegistry registry) {
		registerBlockInfo(registry);
		registerFindByColor(registry);
		registerGradient(registry);
	}

	private static void registerBlockInfo(McpRegistry registry) {
		Schema schema = Schema.object()
				.property("blocks", Schema.array(Schema.string().maxLength(BlockSpec.MAX_LENGTH)).minItems(1).maxItems(MAX_BLOCK_INFO)
						.description("Blocks to describe (up to " + MAX_BLOCK_INFO + "), e.g. [\"oak_stairs\", \"deepslate_tiles\"]. "
								+ "Unknown or invalid ones get an item with error and suggestions; the others are still described."))
				.required("blocks");
		registry.tool(new Tool("block_info", "Block info",
				"Describes blocks: full default state, properties with their allowed values, tags, flags (full_cube, opaque, "
						+ "solid_render, has_collision, liquid, block_entity, falls (gravity), light_emission), average texture colour "
						+ "(hex and Axiom OkLab), family members (stairs/slab/wall/fence... of the same material), whether the block "
						+ "can be a type_replace target (replace tool) and Axiom's full/stair/slab triple. Checks a whole material list "
						+ "in one call: an unknown id (e.g. \"chain\", which is iron_chain in 26.4) gives an item {input, error, "
						+ "suggestions} in its place and does not fail the call; unknown_count says how many failed.",
				schema.build(), true,
				args -> {
					List<String> inputs = new ArrayList<>();
					args.getAsJsonArray("blocks").forEach(e -> inputs.add(e.getAsString()));
					List<BlockState> states = new ArrayList<>();
					List<JsonObject> failures = new ArrayList<>();
					for (String input : inputs) {
						try {
							states.add(Blocks.resolve(input));
							failures.add(null);
						} catch (InvalidSpecException e) {
							states.add(null);
							failures.add(failure(input, e));
						}
					}
					JsonArray list = HistoryTools.call(() -> ClientThread.call(() -> {
						JsonArray out = new JsonArray();
						for (int i = 0; i < states.size(); i++) {
							out.add(states.get(i) == null ? failures.get(i) : info(states.get(i)));
						}
						return out;
					}, COLOUR_TIMEOUT));
					JsonObject json = new JsonObject();
					json.add("blocks", list);
					long unknown = failures.stream().filter(java.util.Objects::nonNull).count();
					if (unknown > 0) {
						json.addProperty("unknown_count", unknown);
					}
					return ToolResult.json(json);
				}));
	}

	/** The block_info item for an input that could not be resolved. */
	static JsonObject failure(String input, InvalidSpecException error) {
		JsonObject json = new JsonObject();
		json.addProperty("input", input);
		json.addProperty("error", error.getMessage());
		if (error instanceof UnknownBlockException unknown) {
			JsonArray suggestions = new JsonArray();
			unknown.suggestions().forEach(suggestions::add);
			json.add("suggestions", suggestions);
		}
		return json;
	}

	private static JsonObject info(BlockState state) {
		Block block = state.getBlock();
		JsonObject json = new JsonObject();
		json.addProperty("id", Blocks.id(state));
		json.addProperty("state", Blocks.name(state));
		JsonObject properties = new JsonObject();
		for (Property<?> property : state.getProperties()) {
			JsonObject p = new JsonObject();
			p.addProperty("value", Blocks.valueName(state, property));
			JsonArray values = new JsonArray();
			values(property, values);
			p.add("values", values);
			properties.add(property.getName(), p);
		}
		json.add("properties", properties);
		JsonArray tags = new JsonArray();
		Blocks.tagsOf(block).forEach(tags::add);
		json.add("tags", tags);
		JsonObject flags = new JsonObject();
		flags.addProperty("full_cube", state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
		flags.addProperty("opaque", state.canOcclude());
		flags.addProperty("solid_render", state.isSolidRender());
		flags.addProperty("has_collision", !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
		flags.addProperty("liquid", state.liquid());
		flags.addProperty("block_entity", state.hasBlockEntity());
		flags.addProperty("falls", block instanceof FallingBlock);
		flags.addProperty("light_emission", state.getLightEmission());
		json.add("flags", flags);
		double[] lab = AxiomColours.lab(block);
		if (lab != null) {
			JsonObject colour = new JsonObject();
			colour.addProperty("hex", ColourMath.toHex(AxiomColours.labToRgb(lab)));
			colour.add("oklab", labJson(lab));
			json.add("colour", colour);
		}
		Map<String, Block> family = AxiomFamilies.vanillaFamily(block);
		if (!family.isEmpty()) {
			JsonObject members = new JsonObject();
			family.forEach((variant, member) -> members.addProperty(variant, Blocks.id(member)));
			json.add("family", members);
		}
		json.addProperty("type_replace_target", AxiomFamilies.forBase(block) != null);
		Block[] triple = AxiomFamilies.fullStairSlab(block);
		if (triple != null) {
			JsonObject shapes = new JsonObject();
			shapes.addProperty("full", triple[0] == null ? null : Blocks.id(triple[0]));
			shapes.addProperty("stair", triple[1] == null ? null : Blocks.id(triple[1]));
			shapes.addProperty("slab", triple[2] == null ? null : Blocks.id(triple[2]));
			json.add("full_stair_slab", shapes);
		}
		return json;
	}

	private static <T extends Comparable<T>> void values(Property<T> property, JsonArray out) {
		for (T value : property.getPossibleValues()) {
			out.add(property.getName(value));
		}
	}

	// ---------------------------------------------------------------------------------------------------------------

	private static Schema filters(Schema schema) {
		return schema
				.property("solid", Schema.bool().defaultValue(true).description("Only blocks with collision. Default true."))
				.property("full_cube", Schema.bool().defaultValue(true).description("Only full cubes (no slabs, stairs, plants). Default true."))
				.property("opaque", Schema.bool().defaultValue(true).description("Only opaque blocks (no glass, leaves). Default true."))
				.property("no_ores", Schema.bool().defaultValue(true).description("Leave out ores. Default true."))
				.property("no_glazed_terracotta", Schema.bool().defaultValue(true).description("Leave out glazed terracotta (patterned). Default true."))
				.property("no_block_entities", Schema.bool().defaultValue(true).description("Leave out blocks with block entities. Default true."))
				.property("same_texture", Schema.bool().defaultValue(false)
						.description("Only blocks with the same texture on every side (no logs, no grass block). Default false."));
	}

	private static int flags(JsonObject args) {
		int flags = 0;
		if (EditSchemas.bool(args, "solid", true)) {
			flags |= AxiomColours.SOLID;
		}
		if (EditSchemas.bool(args, "full_cube", true)) {
			flags |= AxiomColours.FULL_CUBE;
		}
		if (EditSchemas.bool(args, "opaque", true)) {
			flags |= AxiomColours.OPAQUE;
		}
		if (EditSchemas.bool(args, "no_ores", true)) {
			flags |= AxiomColours.NO_ORES;
		}
		if (EditSchemas.bool(args, "no_glazed_terracotta", true)) {
			flags |= AxiomColours.NO_GLAZED_TERRACOTTA;
		}
		if (EditSchemas.bool(args, "no_block_entities", true)) {
			flags |= AxiomColours.NO_BLOCK_ENTITIES;
		}
		if (EditSchemas.bool(args, "same_texture", false)) {
			flags |= AxiomColours.SAME_TEXTURE;
		}
		return flags;
	}

	private static void registerFindByColor(McpRegistry registry) {
		Schema schema = filters(Schema.object()
				.property("color", Schema.string().pattern("^#?[0-9a-fA-F]{6}$").description("Target colour as hex, e.g. \"#8a6f4e\"."))
				.property("count", Schema.integer().minimum(1).maximum(32).defaultValue(8).description("How many blocks. Default 8.")))
				.required("color");
		registry.tool(new Tool("find_blocks_by_color", "Find blocks by colour",
				"Blocks whose average texture colour is closest to a colour, nearest first, measured in OkLab (perceptual) with "
						+ "Axiom's block colour map. delta is the OkLab distance (L 0..100 scale; below ~5 looks very similar). "
						+ "Use it to match a reference colour or to find palette candidates.",
				schema.build(), true,
				args -> {
					int rgb = ColourMath.parseHex(args.get("color").getAsString());
					int count = EditSchemas.integer(args, "count", 8);
					int flags = flags(args);
					JsonArray list = HistoryTools.call(() -> ClientThread.call(() -> {
						double[] lab = AxiomColours.rgbToLab(rgb);
						JsonArray out = new JsonArray();
						for (BlockState state : AxiomColours.nearest(lab, flags, count)) {
							out.add(colourEntry(state, lab));
						}
						return out;
					}, COLOUR_TIMEOUT));
					JsonObject json = new JsonObject();
					json.addProperty("color", ColourMath.toHex(rgb));
					json.add("blocks", list);
					return ToolResult.json(json);
				}));
	}

	private static JsonObject colourEntry(BlockState state, double[] target) {
		JsonObject entry = new JsonObject();
		entry.addProperty("block", Blocks.id(state));
		double[] lab = AxiomColours.lab(state.getBlock());
		if (lab != null) {
			entry.addProperty("hex", ColourMath.toHex(AxiomColours.labToRgb(lab)));
			if (target != null) {
				entry.addProperty("delta", Math.round(ColourMath.distance(lab, target) * 10) / 10.0);
			}
		}
		return entry;
	}

	private static void registerGradient(McpRegistry registry) {
		Schema schema = filters(Schema.object()
				.property("stops", Schema.array(Schema.string().maxLength(BlockSpec.MAX_LENGTH)).minItems(2).maxItems(16)
						.description("Two or more stops, each a block (\"deepslate\") or a hex colour (\"#d8c9a0\"), from first to last."))
				.property("steps", Schema.integer().minimum(2).maximum(64).defaultValue(8)
						.description("Number of blocks in the ramp. Default 8."))
				.property("keep_stops", Schema.bool().defaultValue(true)
						.description("Use stop blocks themselves at their positions instead of the nearest colour match. Default true.")))
				.required("stops");
		registry.tool(new Tool("make_gradient", "Make gradient",
				"Builds an ordered block ramp between blocks or colours: interpolates evenly in OkLab and picks the nearest block "
						+ "for each step (Axiom's colour map, with the filters). Returns steps (block, target hex, block hex) and "
						+ "palette, the distinct blocks in order, ready for gradients, layered terrain (e.g. grass -> dirt -> stone) or "
						+ "shading. Neighbouring steps may map to the same block when few blocks lie in between.",
				schema.build(), true,
				args -> {
					List<String> stops = new ArrayList<>();
					args.getAsJsonArray("stops").forEach(e -> stops.add(e.getAsString().trim()));
					List<BlockState> stopBlocks = new ArrayList<>();
					List<Integer> stopColours = new ArrayList<>();
					java.util.function.Predicate<String> isHex = stop -> stop.startsWith("#") && stop.length() == 7
							&& stop.substring(1).matches("[0-9a-fA-F]{6}");
					// All block stops at once, so every unknown block is reported in one refusal.
					Map<String, BlockState> resolved = Blocks.resolveAll(stops.stream().filter(isHex.negate()).toList());
					for (String stop : stops) {
						if (isHex.test(stop)) {
							stopBlocks.add(null);
							stopColours.add(ColourMath.parseHex(stop));
						} else {
							stopBlocks.add(resolved.get(stop));
							stopColours.add(null);
						}
					}
					int steps = EditSchemas.integer(args, "steps", 8);
					boolean keepStops = EditSchemas.bool(args, "keep_stops", true);
					int flags = flags(args);
					JsonObject json = HistoryTools.call(() -> ClientThread.call(() -> {
						List<double[]> labs = new ArrayList<>();
						for (int i = 0; i < stops.size(); i++) {
							if (stopBlocks.get(i) != null) {
								double[] lab = AxiomColours.lab(stopBlocks.get(i).getBlock());
								if (lab == null) {
									throw new InvalidSpecException("Block '" + stops.get(i) + "' has no colour in Axiom's colour map; use another block or a hex colour.");
								}
								labs.add(lab);
							} else {
								labs.add(AxiomColours.rgbToLab(stopColours.get(i)));
							}
						}
						List<double[]> ramp = ColourMath.interpolate(labs, steps);
						JsonArray stepList = new JsonArray();
						JsonArray palette = new JsonArray();
						String last = null;
						int segments = stops.size() - 1;
						for (int i = 0; i < ramp.size(); i++) {
							double[] target = ramp.get(i);
							BlockState chosen = null;
							double t = (double) i / (steps - 1) * segments;
							if (keepStops && Math.abs(t - Math.rint(t)) < 1e-9 && stopBlocks.get((int) Math.rint(t)) != null) {
								chosen = stopBlocks.get((int) Math.rint(t));
							}
							if (chosen == null) {
								List<BlockState> nearest = AxiomColours.nearest(target, flags, 1);
								if (nearest.isEmpty()) {
									throw new InvalidSpecException("No block passes the filters; relax them.");
								}
								chosen = nearest.getFirst();
							}
							JsonObject step = colourEntry(chosen, target);
							step.addProperty("target_hex", ColourMath.toHex(AxiomColours.labToRgb(target)));
							stepList.add(step);
							String id = Blocks.id(chosen);
							if (!id.equals(last)) {
								palette.add(id);
								last = id;
							}
						}
						JsonObject out = new JsonObject();
						out.add("steps", stepList);
						out.add("palette", palette);
						return out;
					}, COLOUR_TIMEOUT));
					return ToolResult.json(json);
				}));
	}

	private static JsonArray labJson(double[] lab) {
		JsonArray array = new JsonArray();
		for (double v : lab) {
			array.add(Math.round(v * 10) / 10.0);
		}
		return array;
	}
}
