package io.github.duzzl.axiommcp.paint;

import io.github.duzzl.axiommcp.world.Box;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a box into tiles of whole x/z columns for work that runs in bounded client-thread tasks (set_biome,
 * paint_biome). Every column of the box lies in exactly one tile, and each tile keeps the box's full y range, so work
 * that fills whole columns (full height) never touches a column from two tiles.
 */
public final class ColumnTiles {
	private ColumnTiles() {
	}

	/**
	 * @param bounds           the box to cover
	 * @param positionsPerColumn work per column (the box height, or the world height for full-height work)
	 * @param budget           work per tile; a tile is at least one column even if that column alone exceeds it
	 * @return square-ish tiles in x-then-z order
	 */
	public static List<Box> of(Box bounds, long positionsPerColumn, long budget) {
		long perColumn = Math.max(1, positionsPerColumn);
		long columns = Math.max(1, budget / perColumn);
		int side = (int) Math.max(1, Math.min(Integer.MAX_VALUE, (long) Math.floor(Math.sqrt((double) columns))));
		// Use the spare budget of a square tile for a longer z side.
		int sideZ = (int) Math.max(1, Math.min(Integer.MAX_VALUE, columns / side));
		List<Box> tiles = new ArrayList<>();
		for (long x = bounds.minX(); x <= bounds.maxX(); x += side) {
			for (long z = bounds.minZ(); z <= bounds.maxZ(); z += sideZ) {
				tiles.add(new Box((int) x, bounds.minY(), (int) z, (int) Math.min(bounds.maxX(), x + side - 1), bounds.maxY(),
						(int) Math.min(bounds.maxZ(), z + sideZ - 1)));
			}
		}
		return tiles;
	}
}
