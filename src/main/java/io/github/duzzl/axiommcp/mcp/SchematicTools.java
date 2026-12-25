package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.config.AxiomMcpConfig;
import io.github.duzzl.axiommcp.integration.ActiveContentFilter;
import io.github.duzzl.axiommcp.integration.SchematicAdapter;
import io.github.duzzl.axiommcp.world.SafePaths;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.jobs.JobManager;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolResult;

/**
 * Schematic files: import_schematic (from the game dir's schematics folder) and export_schematic (to
 * axiommcp/exports). Only relative names inside those folders are accepted.
 */
public final class SchematicTools {
	private SchematicTools() {
	}

	public static void register(McpRegistry registry, JobManager jobs, AxiomMcpConfig config) {
		Schema importSchema = Schema.object()
				.property("file", Schema.string().maxLength(SafePaths.MAX_NAME_LENGTH).description("File inside <game dir>/schematics (subfolders "
						+ "allowed), ending in .schem, .litematic or .schematic, e.g. \"castle.schem\". Omit to list the importable files."))
				.property(ActiveContentFilter.ALLOW_ARG, Schema.bool().defaultValue(false).description(ActiveContentFilter.ALLOW_DESCRIPTION))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30).description("Seconds to wait before answering with a job_id instead. Default 30."));
		registry.tool(new Tool("import_schematic", "Import schematic",
				"Loads a Sponge .schem (v2/v3), Litematica .litematic or legacy .schematic file from the game directory's schematics folder "
						+ "into Axiom's clipboard (replacing it), converting old block ids to the current version. Returns size and a block census; "
						+ "then paste it. Without file it lists the files that can be imported. Schematics contain their air: paste with paste_air:false "
						+ "to keep the surroundings. Active content (command blocks, structure blocks, spawners, click events, primed explosives, command block minecarts) "
						+ "is neutralised on import unless allow_active_block_entities is true (result field active_content). Example: {\"file\":\"castle.schem\"}. Only relative names inside that folder are accepted. "
						+ "Singleplayer only.",
				importSchema.build(), false,
				args -> {
					if (!args.has("file")) {
						JsonObject json = new JsonObject();
						JsonArray files = HistoryTools.call(() -> SchematicAdapter.listImportable(200));
						json.add("files", files);
						if (!files.isEmpty()) {
							Conventions.markUntrusted(json);
						}
						json.addProperty("folder", "<game dir>/schematics");
						if (files.isEmpty()) {
							json.addProperty("note", "No schematic files found. Put .schem, .litematic or .schematic files into the schematics folder "
									+ "of the Minecraft directory.");
						}
						return ToolResult.json(json);
					}
					String file = args.get("file").getAsString();
					SafePaths.checkName(file, SchematicAdapter.IMPORT_EXTENSIONS);
					return EditTools.submit(jobs, "import_schematic", file, args,
							context -> SchematicAdapter.importSchematic(file, config.limits.maxBlocksPerEdit,
									EditSchemas.bool(args, ActiveContentFilter.ALLOW_ARG, false), context));
				}));

		Schema exportSchema = Schema.object()
				.property("file", Schema.string().minLength(1).maxLength(SafePaths.MAX_NAME_LENGTH).description("File name inside "
						+ "<game dir>/axiommcp/exports (subfolders allowed), ending in .schem (Sponge v2, works in WorldEdit, Litematica and Axiom) or "
						+ ".nbt (vanilla structure file, also keeps entities), e.g. \"tower.schem\"."))
				.property("name", Schema.string().maxLength(100).description("Schematic name stored in the file (.schem only)."))
				.property("author", Schema.string().maxLength(100).description("Author stored in the file (.schem only). Omitted when not given."))
				.property("overwrite", Schema.bool().defaultValue(false).description("Replace an existing file. Default false."))
				.property("wait_seconds", Schema.number().minimum(0).defaultValue(30).description("Seconds to wait before answering with a job_id instead. Default 30."))
				.required("file");
		registry.tool(new Tool("export_schematic", "Export schematic",
				"Writes Axiom's clipboard (see copy) to a file in <game dir>/axiommcp/exports as a Sponge .schem or a vanilla structure .nbt. "
						+ "Existing files are only replaced with overwrite:true. Example: {\"file\":\"tower.schem\",\"name\":\"Tower\"}. Only relative "
						+ "names inside that folder are accepted. To use the file with import_schematic, copy it into the schematics folder. "
						+ "The clipboard's bounding box may have at most " + Math.max((long) config.limits.maxBlocksPerEdit, config.limits.maxReadVolume) * 4L
						+ " positions (the file stores all of them, also empty ones). Singleplayer only.",
				exportSchema.build(), false,
				args -> {
					String file = args.get("file").getAsString();
					SafePaths.checkName(file, SchematicAdapter.EXPORT_EXTENSIONS);
					String name = args.has("name") ? args.get("name").getAsString() : null;
					String author = args.has("author") ? args.get("author").getAsString() : null;
					boolean overwrite = EditSchemas.bool(args, "overwrite", false);
					return EditTools.submit(jobs, "export_schematic", file, args,
							context -> SchematicAdapter.export(file, author, name, overwrite, config.limits.maxBlocksPerEdit,
							Math.max((long) config.limits.maxBlocksPerEdit, config.limits.maxReadVolume) * 4L, context));
				}));
	}
}
