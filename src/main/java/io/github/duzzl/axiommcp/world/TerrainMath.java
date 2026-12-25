package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Terrain tool parameters that need no game: falloff names (mapped to the index of Axiom's falloff widget, which
 * evaluates the curves), the allowlist of heightmaps bundled in the Axiom jar, and horizontal polyline stepping for
 * elevation dabs. No Axiom tool logic lives here: the curves and heightmaps are evaluated by Axiom itself, and the
 * stepping is a plain grid walk.
 */
public final class TerrainMath {
	/** All 20 default heightmaps bundled inside the Axiom jar (relative names without extension). */
	public static final List<String> BUNDLED_HEIGHTMAPS = List.of(
			"dunes/cross",
			"dunes/simple_25",
			"dunes/simple_50",
			"dunes/simple_100",
			"geometric/clover",
			"geometric/semicircle",
			"geometric/square",
			"geometric/triangle",
			"procedural/cells",
			"procedural/cloudy",
			"procedural/cubism",
			"procedural/rocky",
			"procedural/smoke",
			"procedural/swirl",
			"realworld/california_gulf",
			"realworld/cerro_nevado",
			"realworld/gunung_agung",
			"realworld/hawassa",
			"realworld/matterhorn",
			"realworld/pico_de_tancitaro"
	);

	private static final Set<String> BUNDLED_SET = Set.copyOf(BUNDLED_HEIGHTMAPS);

	private TerrainMath() {
	}

	/** Radial falloff curve names and the matching index of Axiom's falloff widget (Axiom evaluates the curve). */
	public enum Falloff {
		CONSTANT("constant", 0),
		CIRCULAR("circular", 1),
		LINEAR("linear", 2),
		PLATEAU("plateau", 3),
		SMOOTH("smooth", 4),
		SHARP("sharp", 5);

		private final String id;
		private final int axiomIndex;

		Falloff(String id, int axiomIndex) {
			this.id = id;
			this.axiomIndex = axiomIndex;
		}

		public String id() {
			return id;
		}

		public int axiomIndex() {
			return axiomIndex;
		}

		public static Falloff parse(String raw) {
			if (raw == null) {
				return CIRCULAR;
			}
			String lower = raw.trim().toLowerCase(Locale.ROOT);
			for (Falloff f : values()) {
				if (f.id.equals(lower)) {
					return f;
				}
			}
			String names = Arrays.stream(values()).map(Falloff::id).collect(Collectors.joining(", "));
			throw new InvalidSpecException("Unknown falloff '" + raw + "'; expected one of " + names + ".");
		}

		public static String[] ids() {
			return Arrays.stream(values()).map(Falloff::id).toArray(String[]::new);
		}
	}

	/**
	 * Resolves a bundled Axiom heightmap name (e.g. {@code "dunes/simple_50"} or {@code "realworld/matterhorn"}) to
	 * its classpath resource path inside Axiom's jar. Rejects unknown names and traversal.
	 */
	public static String resolveBundledHeightmap(String raw) {
		if (raw == null || raw.isBlank()) {
			throw new InvalidSpecException("heightmap name cannot be blank");
		}
		String clean = raw.trim().toLowerCase(Locale.ROOT);
		if (clean.startsWith("/")) {
			clean = clean.substring(1);
		}
		if (clean.startsWith("default_heightmaps/")) {
			clean = clean.substring("default_heightmaps/".length());
		}
		if (clean.endsWith(".png")) {
			clean = clean.substring(0, clean.length() - 4);
		}
		if (!BUNDLED_SET.contains(clean)) {
			List<String> close = Suggest.closest(clean, BUNDLED_SET, 5);
			throw new InvalidSpecException("Unknown bundled heightmap '" + raw + "'."
					+ (close.isEmpty() ? "" : " Did you mean: " + String.join(", ", close) + "?")
					+ " Available: " + String.join(", ", BUNDLED_HEIGHTMAPS) + ".");
		}
		return "/default_heightmaps/" + clean + ".png";
	}

	/**
	 * Steps along a polyline using horizontal (XZ) distance for spacing while linearly interpolating Y.
	 */
	public static List<int[]> stepHorizontalPolyline(List<int[]> points, double spacing) {
		if (points.isEmpty()) {
			return List.of();
		}
		double step = Math.max(1.0, spacing);
		List<int[]> out = new ArrayList<>();
		int[] first = points.getFirst();
		out.add(new int[]{first[0], first[1], first[2]});
		for (int i = 1; i < points.size(); i++) {
			int[] a = points.get(i - 1);
			int[] b = points.get(i);
			double dx = b[0] - a[0];
			double dy = b[1] - a[1];
			double dz = b[2] - a[2];
			double dist = Math.hypot(dx, dz);
			int steps = Math.max(1, (int) Math.ceil(dist / step));
			for (int s = 1; s <= steps; s++) {
				double t = (double) s / steps;
				int x = (int) Math.round(a[0] + dx * t);
				int y = (int) Math.round(a[1] + dy * t);
				int z = (int) Math.round(a[2] + dz * t);
				int[] prev = out.getLast();
				if (prev[0] != x || prev[1] != y || prev[2] != z) {
					out.add(new int[]{x, y, z});
				}
			}
		}
		return out;
	}
}
