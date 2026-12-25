package io.github.duzzl.axiommcp.world;

/**
 * The warning added to an edit's result when the edit left the player inside blocks (pure text, so it can be tested).
 */
public final class BuriedPlayer {
	private BuriedPlayer() {
	}

	/**
	 * @param feet    the player's feet block position
	 * @param block   the first solid block found inside the player's body, as a block string
	 * @param at      its position
	 * @param groundY the y to stand on at the player's column (surface + 1), or null when unknown
	 */
	public static String warning(int[] feet, String block, int[] at, Integer groundY) {
		String target = groundY == null ? "a free spot" : "[" + feet[0] + ", " + groundY + ", " + feet[2] + "] (on the surface above)";
		return "The player is now inside blocks: " + block + " at " + at[0] + "," + at[1] + "," + at[2] + " overlaps the player "
				+ "(feet at " + feet[0] + "," + feet[1] + "," + feet[2] + "). They may be stuck or suffocate. Move them out with "
				+ "teleport to " + target + ", or undo the edit.";
	}
}
