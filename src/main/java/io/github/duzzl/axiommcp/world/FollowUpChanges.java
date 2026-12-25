package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Summarises what the server's block updates changed after an edit (the follow-up changes of {@code update_blocks}):
 * shapes that reconnected, blocks that could not survive and dropped, fluids that started to flow. These changes are
 * made by the game, not by Axiom, so they are not part of the history entry and undo does not restore them.
 *
 * <p>Pure: callers feed one {@link Change} per position whose state differs before and after the updates.
 */
public final class FollowUpChanges {
	/** Shape changes kept as examples for the result. */
	public static final int MAX_EXAMPLES = 8;
	/** Replaced blocks listed in full (with their old state, so a caller can write them back) up to this many. */
	public static final int MAX_REPLACED = 256;

	/**
	 * @param written      the edit wrote this position (else it is a neighbour the updates reached)
	 * @param blockChanged the block itself changed (not only its properties), e.g. lantern to air, dirt_path to dirt
	 * @param fluidSpread  air (or a replaceable plant) became a fluid: water or lava started to flow
	 * @param leafDistance only the {@code distance} of a leaves block changed (the game recomputes it from nearby logs
	 *                     after trees are placed); counted separately so it does not hide real shape changes
	 */
	public record Change(int x, int y, int z, String before, String after, boolean written, boolean blockChanged, boolean fluidSpread,
						 boolean leafDistance) {
		public Change(int x, int y, int z, String before, String after, boolean written, boolean blockChanged, boolean fluidSpread) {
			this(x, y, z, before, after, written, blockChanged, fluidSpread, false);
		}
	}

	private int total;
	private int reshaped;
	private int replacedWritten;
	private int replacedNeighbours;
	private int fluid;
	private int leafDistance;
	private final List<Change> examples = new ArrayList<>();
	private final List<Change> replacedBlocks = new ArrayList<>();

	public void add(Change change) {
		total++;
		if (change.fluidSpread()) {
			fluid++;
			return;
		}
		if (!change.blockChanged() && change.leafDistance()) {
			leafDistance++;
			return;
		}
		if (!change.blockChanged()) {
			reshaped++;
			if (examples.size() < MAX_EXAMPLES) {
				examples.add(change);
			}
			return;
		}
		if (change.written()) {
			replacedWritten++;
		} else {
			replacedNeighbours++;
		}
		if (replacedBlocks.size() < MAX_REPLACED) {
			replacedBlocks.add(change);
		}
	}

	public boolean isEmpty() {
		return total == 0;
	}

	public int replaced() {
		return replacedWritten + replacedNeighbours;
	}

	/** The result object, or null when the updates changed nothing. */
	public JsonObject toJson() {
		if (total == 0) {
			return null;
		}
		JsonObject json = new JsonObject();
		json.addProperty("changed", total);
		json.addProperty("reshaped", reshaped);
		json.addProperty("replaced", replaced());
		if (replacedWritten > 0) {
			json.addProperty("replaced_written", replacedWritten);
		}
		if (fluid > 0) {
			json.addProperty("fluid_spread", fluid);
		}
		if (leafDistance > 0) {
			json.addProperty("leaf_distance_updates", leafDistance);
		}
		if (!replacedBlocks.isEmpty()) {
			json.add("replaced_blocks", list(replacedBlocks));
			if (replaced() > replacedBlocks.size()) {
				json.addProperty("replaced_blocks_truncated", true);
			}
		}
		json.add("examples", list(examples));
		json.addProperty("note", "Changes made by the block updates after the edit (update_blocks). They are not part of the history "
				+ "entry: undo does not restore them. replaced_blocks lists every replaced block (up to " + MAX_REPLACED + ") with its "
				+ "state before the updates; examples shows shape changes."
				+ (leafDistance > 0 ? " leaf_distance_updates counts leaves whose distance to the nearest log was recomputed "
				+ "(normal after placing trees, harmless); they are not in reshaped or examples." : ""));
		return json;
	}

	private static JsonArray list(List<Change> changes) {
		JsonArray list = new JsonArray();
		for (Change change : changes) {
			JsonObject item = new JsonObject();
			item.add("pos", Box.point(change.x(), change.y(), change.z()));
			item.addProperty("before", change.before());
			item.addProperty("after", change.after());
			if (change.written()) {
				item.addProperty("written_by_edit", true);
			}
			list.add(item);
		}
		return list;
	}

	/** A warning for the result when blocks were replaced (dropped or converted), else null. */
	public String warning() {
		if (replaced() == 0) {
			return null;
		}
		Change first = replacedBlocks.isEmpty() ? null : replacedBlocks.get(0);
		String example = first == null ? "" : " (e.g. " + first.x() + "," + first.y() + "," + first.z() + ": " + first.before() + " -> "
				+ first.after() + ")";
		return "The block updates after the edit replaced " + replaced() + " block(s)" + example + ": blocks without support drop "
				+ "(lanterns, torches, plants, doors), dirt_path and farmland under a new solid block turn to dirt. "
				+ (replacedWritten > 0 ? replacedWritten + " of them were written by this edit. " : "")
				+ "Undo does not restore these follow-up changes. block_update_changes.replaced_blocks lists their old states: write "
				+ "them back with set_blocks and update_blocks:false (after an undo as well), and next time protect them with a "
				+ "mask (e.g. !below=dirt_path) or give such blocks support.";
	}
}
