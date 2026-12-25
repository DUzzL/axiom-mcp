package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.EditEngine;
import io.github.duzzl.axiommcp.integration.LuaAdapter;
import io.github.duzzl.axiommcp.lua.LuaMacros;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.axiommcp.world.TargetSpec;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import io.github.duzzl.mcpcore.tools.ToolResult;

import java.util.Locale;
import java.util.Map;

/**
 * Lua tools: run_lua and list_lua_presets.
 */
public final class LuaTools {
	static final int MAX_SCRIPT_LENGTH = 100_000;

	private LuaTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		registerRunLua(registry, jobs, config);
		registerListPresets(registry);
	}

	private static void registerRunLua(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema schema = EditSchemas.editOptions(Schema.object()
				.property("script", Schema.string().maxLength(MAX_SCRIPT_LENGTH)
						.description("Lua source (Lua 5.2, Axiom's script API). See the guide/lua resource for the API and examples."))
				.property("preset", Schema.string().maxLength(64)
						.description("Run one of Axiom's built-in scripts instead of script (names from list_lua_presets)."))
				.property("mode", Schema.string().enumValues("per_block", "once")
						.description("per_block: the script runs for every position of target with x, y, z set; its return value "
								+ "(a block id, or nil to keep) is placed there. once: runs a single time with x, y, z = anchor and "
								+ "places blocks with setBlock. Default: once if the source contains $once$, else per_block."))
				.property("target", EditSchemas.target(TargetSpec.BASIC, "Required in per_block mode. At most limits.maxReadVolume ("
						+ config.limits.maxReadVolume + ") positions after the mask."))
				.property("anchor", EditSchemas.point("Position [x, y, z] for once mode (the script's x, y, z)."))
				.property("args", Schema.object().allowAdditional()
						.description("Values for the script, readable as the Lua table args (args.radius ...)."))
				.property("macros", Schema.object().allowAdditional()
						.description("Values for the script's $int(Name,...)$-style macros by name, e.g. {\"Radius\": 8}; others keep "
								+ "their defaults."))
				.property("max_seconds", Schema.integer().minimum(1).maximum(600)
						.description("Time limit for this run (at most limits.maxLuaSeconds = " + config.limits.maxLuaSeconds + ")."))
				.property("max_instructions", Schema.integer().minimum(1_000).maximum(1.0E11)
						.description("Lua instruction budget for this run (at most limits.maxLuaInstructions = "
								+ config.limits.maxLuaInstructions + ")).")));
		registry.tool(new Tool("run_lua", "Run Lua",
				"Runs a Lua script with Axiom's script API for edits no single tool expresses: terrain layering by depth, scattering "
						+ "plants, trees, parametric structures. Reads never see the script's own writes (they are "
						+ "collected and applied at the end); each chunk section is copied when the script first reads it. All writes "
						+ "become one history entry (undo removes them). Endless loops are stopped by the time and instruction limits; then "
						+ "nothing changes. print output is returned. Read the guide/lua resource first. Example (per_block): "
						+ "{\"target\":{\"box\":{...}},\"script\":\"if getBlock(x,y,z) == blocks.stone and getBlock(x,y+1,z) == "
						+ "blocks.air then return blocks.grass_block end\"}." + GeometryTools.COMMON,
				schema.build(), false,
				args -> {
					String source = source(args);
					boolean once = args.has("mode") ? args.get("mode").getAsString().equalsIgnoreCase("once") : LuaMacros.hasOnce(source);
					String expanded;
					try {
						expanded = LuaAdapter.expandMacros(source, args.has("macros") ? args.getAsJsonObject("macros") : null);
					} catch (IllegalArgumentException e) {
						throw new ToolException(e.getMessage());
					}
					Shape shape = null;
					int[] anchor = null;
					if (once) {
						if (!args.has("anchor")) {
							throw new ToolException("once mode needs anchor [x, y, z].");
						}
						anchor = TargetSpec.point(args.get("anchor"), "anchor");
					} else {
						if (!args.has("target")) {
							throw new ToolException("per_block mode needs a target (or use mode=once with an anchor).");
						}
						shape = EditTools.shape(EditSchemas.readTarget(args, "target", TargetSpec.BASIC), config);
					}
					int seconds = Math.min(config.limits.maxLuaSeconds, EditSchemas.integer(args, "max_seconds", config.limits.maxLuaSeconds));
					long instructions = Math.min(config.limits.maxLuaInstructions,
							args.has("max_instructions") ? args.get("max_instructions").getAsLong() : config.limits.maxLuaInstructions);
					String given = EditSchemas.label(args);
					String label = given != null ? given
							: args.has("preset") ? "preset " + args.get("preset").getAsString() : "script";
					String note = "lua " + (once ? "once" : "per_block") + ": " + label;
					EditEngine.Options read = EditSchemas.readOptions(args, true);
					// The history entry is "lua <mode>: <description>", so the label is already part of the note.
					EditEngine.Options options = new EditEngine.Options(read.mask(), read.keepExisting(), read.replaceOnly(),
							read.dryRun(), read.updateBlocks());
					var run = new LuaAdapter.Run(expanded, shape, anchor, args.has("args") ? args.getAsJsonObject("args") : null, options,
							instructions, seconds, config.limits.maxBlocksPerEdit, config.limits.maxReadVolume, note);
					return EditTools.submit(jobs, "run_lua", note, args, context -> LuaAdapter.run(run, context));
				}));
	}

	private static String source(JsonObject args) throws ToolException {
		boolean hasScript = args.has("script");
		boolean hasPreset = args.has("preset");
		if (hasScript == hasPreset) {
			throw new ToolException("Pass exactly one of script or preset.");
		}
		if (hasScript) {
			return args.get("script").getAsString();
		}
		String wanted = key(args.get("preset").getAsString());
		for (Map.Entry<String, String> preset : LuaAdapter.presets().entrySet()) {
			if (key(preset.getKey()).equals(wanted)) {
				return preset.getValue();
			}
		}
		throw new ToolException("Unknown preset '" + args.get("preset").getAsString() + "'. Presets: "
				+ String.join(", ", LuaAdapter.presets().keySet()) + ".");
	}

	/** Preset names compare without case, spaces or punctuation ("Terrain Plains" = "terrain_plains"). */
	static String key(String name) {
		return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	private static void registerListPresets(McpRegistry registry) {
		registry.tool(new Tool("list_lua_presets", "List Lua presets",
				"Lists Axiom's built-in Lua script presets (terrain, grass, kelp, bushes, flowers, vines, clear foliage, heart) with "
						+ "their source, mode and macros, as starting points for run_lua (run one with {\"preset\":name}).",
				Schema.object().build(), true,
				args -> {
					JsonArray list = new JsonArray();
					try {
						for (Map.Entry<String, String> preset : LuaAdapter.presets().entrySet()) {
							JsonObject json = new JsonObject();
							json.addProperty("name", preset.getKey());
							json.addProperty("mode", LuaMacros.hasOnce(preset.getValue()) ? "once" : "per_block");
							json.add("macros", LuaAdapter.describeMacros(preset.getValue()));
							json.addProperty("source", preset.getValue());
							list.add(json);
						}
					} catch (InvalidSpecException e) {
						throw new ToolException(e.getMessage());
					}
					JsonObject result = new JsonObject();
					result.addProperty("source", "Axiom's script brush presets (ScriptBrushPresets)");
					result.add("presets", list);
					return ToolResult.json(result);
				}));
	}
}
