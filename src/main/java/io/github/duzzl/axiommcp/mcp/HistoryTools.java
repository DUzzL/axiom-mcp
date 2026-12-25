package io.github.duzzl.axiommcp.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.integration.AxiomBridge;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.tools.Schema;
import io.github.duzzl.mcpcore.tools.Tool;
import io.github.duzzl.mcpcore.tools.ToolException;
import io.github.duzzl.mcpcore.tools.ToolResult;

/**
 * Axiom's undo history: list, undo, redo, revert_to. Covers the user's own Axiom edits too.
 */
public final class HistoryTools {
	private static final String NOTE = " Axiom keeps the history in memory only: it is cleared when the world is reopened or the "
			+ "player changes dimension (the blocks stay, only the undo ability is lost). The history is shared with the user: "
			+ "their own Axiom edits are in it too (\"by\":\"user\"). Refused while the user has an Axiom placement preview "
			+ "open (moving the history would cancel it).";

	private HistoryTools() {
	}

	public static void register(McpRegistry registry) {
		registry.tool(new Tool("list_history", "List history",
				"Lists Axiom's history, newest first: index, description, applied (false = undone, can be redone), by (\"ai\" for "
						+ "edits made through this server, else \"user\"), kind (blocks, biomes, selection, tool), origin, bytes. "
						+ "history_index is the position of the last applied entry (-1 = nothing applied). A new edit after an undo "
						+ "discards the undone entries." + NOTE,
				Schema.object()
						.property("limit", Schema.integer().minimum(1).maximum(200).defaultValue(30).description("Maximum rows. Default 30."))
						.property("offset", Schema.integer().minimum(0).maximum(1_000_000).defaultValue(0)
								.description("Skip this many of the newest rows. Default 0."))
						.build(), true,
				args -> {
					AxiomBridge.HistoryState state = call(() -> AxiomBridge.history(EditSchemas.integer(args, "offset", 0),
							EditSchemas.integer(args, "limit", 30)));
					JsonObject json = new JsonObject();
					json.addProperty("history_index", state.position());
					json.addProperty("entries", state.count());
					json.addProperty("bytes", state.bytes());
					JsonArray items = new JsonArray();
					state.items().forEach(item -> items.add(item.toJson()));
					json.add("history", items);
					if (!items.isEmpty()) {
						Conventions.markUntrusted(json);
					}
					return ToolResult.json(json);
				}));

		registry.tool(new Tool("undo", "Undo",
				"Undoes the newest applied history entries (by default 1), the AI's and the user's alike, and waits until the world "
						+ "shows the result. Returns the new history_index and the descriptions undone. Undone entries can be redone "
						+ "until a new edit is made." + NOTE,
				Schema.object()
						.property("steps", Schema.integer().minimum(1).maximum(1000).defaultValue(1).description("How many entries to undo. Default 1."))
						.build(), false,
				args -> move(-EditSchemas.integer(args, "steps", 1), true)));

		registry.tool(new Tool("redo", "Redo",
				"Redoes previously undone history entries (by default 1) and waits until the world shows the result." + NOTE,
				Schema.object()
						.property("steps", Schema.integer().minimum(1).maximum(1000).defaultValue(1).description("How many entries to redo. Default 1."))
						.build(), false,
				args -> move(EditSchemas.integer(args, "steps", 1), true)));

		registry.tool(new Tool("revert_to", "Revert to",
				"Moves the history to history_index by undoing or redoing step by step: the world then looks as it did right after "
						+ "that entry was applied. -1 undoes everything in the history. Use the history_index an edit returned, or "
						+ "list_history." + NOTE,
				Schema.object()
						.property("history_index", Schema.integer().minimum(-1).maximum(1_000_000)
								.description("Target index; -1 = before the first entry."))
						.required("history_index")
						.build(), false,
				args -> move(args.get("history_index").getAsInt(), false)));
	}

	private static ToolResult move(int target, boolean relative) throws ToolException {
		AxiomBridge.MoveResult result = call(() -> AxiomBridge.moveHistory(target, relative));
		JsonObject json = result.toJson();
		// The descriptions undone or redone may be text the user or an earlier model wrote.
		Conventions.markUntrusted(json);
		if (result.from() == result.to()) {
			json.addProperty("note", relative && target < 0 ? "Nothing to undo." : relative ? "Nothing to redo." : "Already at that index.");
		}
		return ToolResult.json(json);
	}

	interface Call<T> {
		T call() throws Exception;
	}

	/** Runs bridge code and turns its failures into tool errors. */
	static <T> T call(Call<T> call) throws ToolException {
		try {
			return call.call();
		} catch (InvalidSpecException | ToolException e) {
			throw e instanceof ToolException tool ? tool : new ToolException(e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ToolException("Interrupted");
		} catch (Exception e) {
			throw new ToolException(io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
	}
}
