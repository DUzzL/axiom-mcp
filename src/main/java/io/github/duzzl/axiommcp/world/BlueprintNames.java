package io.github.duzzl.axiommcp.world;

import java.util.Locale;

/**
 * Where blueprints saved by the AI go: always into one subfolder of Axiom's blueprint library, so
 * {@code overwrite} can only replace files in that folder and never the user's own blueprints. The folder is still
 * part of the library and shows up in Axiom's blueprint browser.
 */
public final class BlueprintNames {
	/** Subfolder of the blueprint library for everything the AI saves. */
	public static final String AI_FOLDER = "Axiom MCP";

	private BlueprintNames() {
	}

	/**
	 * The library-relative file name for a save: {@code file} (or the slug of {@code name}) inside {@link #AI_FOLDER},
	 * ending in .bp. A leading {@code "Axiom MCP/"} is accepted and not doubled, so a name from list_blueprints or an
	 * earlier save can be passed back.
	 *
	 * @throws InvalidSpecException when the result is not a valid relative name
	 */
	public static String saveName(String file, String name) {
		String base = file != null && !file.isBlank() ? file.trim() : SafePaths.slug(name == null ? "" : name);
		String prefix = AI_FOLDER + "/";
		if (base.regionMatches(true, 0, prefix, 0, prefix.length())) {
			base = base.substring(prefix.length());
		}
		if (!base.toLowerCase(Locale.ROOT).endsWith(".bp")) {
			base += ".bp";
		}
		return SafePaths.checkName(prefix + base, java.util.List.of(".bp"));
	}
}
