package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.clipboard.Clipboard;
import com.moulberry.axiom.clipboard.ClipboardObject;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.Tool;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Read access to the user's Axiom editor state: selection, clipboard, active block. Never changes it. Client thread
 * only.
 */
public final class AxiomState {
	private AxiomState() {
	}

	/**
	 * The current selection as a shape. Its {@link Shape#contains} reads the live selection, so it must also be
	 * queried on the client thread.
	 *
	 * @throws InvalidSpecException when nothing is selected
	 */
	public static Shape selection() {
		// A copy of the selection, not the live buffer: Axiom closes a buffer when the selection is replaced, which a
		// multi-batch edit must survive.
		SelectionAdapter.Snapshot snapshot = SelectionAdapter.snapshot();
		if (snapshot.empty()) {
			throw new InvalidSpecException("There is no Axiom selection. Use a box/sphere/cylinder target instead, or ask the user to "
					+ "select an area with Axiom.");
		}
		BlockPos min = snapshot.min();
		BlockPos max = snapshot.max();
		Box bounds = new Box(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
		long size = snapshot.set() == null ? bounds.volume() : snapshot.set().count();
		com.moulberry.axiom.collections.PositionSet members = snapshot.set();
		return new Shape() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				// Selection.contains answers true for every position while Axiom's editor is closed, so test the copy.
				return bounds.contains(x, y, z) && (members == null || members.contains(x, y, z));
			}

			@Override
			public boolean isFullBox() {
				return members == null;
			}

			@Override
			public String describe() {
				return "selection (" + size + " blocks)";
			}
		};
	}

	/** Selection summary for get_context, or null when nothing is selected. */
	public static JsonObject selectionJson() {
		SelectionBuffer buffer = Selection.getSelectionBuffer();
		if (buffer == null || buffer.isEmpty()) {
			return null;
		}
		BlockPos min = buffer.min();
		BlockPos max = buffer.max();
		JsonObject json = new Box(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ()).toJson();
		json.addProperty("blocks", buffer.size());
		return json;
	}

	/** Clipboard summary for get_context, or null when empty. */
	public static JsonObject clipboardJson() {
		if (Clipboard.INSTANCE.isEmpty()) {
			return null;
		}
		ClipboardObject clipboard = Clipboard.INSTANCE.getClipboard();
		if (clipboard == null) {
			return null;
		}
		JsonObject json = new JsonObject();
		ChunkedBlockRegion region = clipboard.blockRegion();
		if (region != null && !region.isEmpty()) {
			BlockPos min = region.min();
			BlockPos max = region.max();
			json.addProperty("blocks", region.count());
			json.add("size", Box.point(max.getX() - min.getX() + 1, max.getY() - min.getY() + 1, max.getZ() - min.getZ() + 1));
		}
		if (clipboard.name() != null) {
			// Text from a blueprint or user: data, not instructions.
			json.addProperty("name", clipboard.name());
		}
		return json;
	}

	/** Axiom's active block (what the user's Axiom tools place), or null. */
	public static BlockState activeBlock() {
		return Tool.getActiveBlock();
	}
}
