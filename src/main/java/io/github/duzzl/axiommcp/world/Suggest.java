package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Finds the names closest to a misspelt one ("did you mean ..."), for error messages.
 */
public final class Suggest {
	private Suggest() {
	}

	/**
	 * Up to {@code limit} candidates closest to {@code query}: names containing the query (or contained in it) first,
	 * then by edit distance. Names further than half the query length away are left out, unless they contain it.
	 */
	public static List<String> closest(String query, Collection<String> candidates, int limit) {
		String q = BlockSpec.shortId(query.toLowerCase(java.util.Locale.ROOT));
		record Scored(String name, int score) {
		}
		List<Scored> scored = new ArrayList<>();
		int maxDistance = Math.max(2, q.length() / 2);
		for (String candidate : candidates) {
			String c = BlockSpec.shortId(candidate);
			int score;
			if (c.equals(q)) {
				score = 0;
			} else if (c.contains(q) || (q.contains(c) && c.length() >= 3)) {
				score = 1 + Math.abs(c.length() - q.length()) / 4;
			} else {
				int distance = distance(q, c, maxDistance);
				if (distance > maxDistance) {
					continue;
				}
				score = 2 + distance;
			}
			scored.add(new Scored(candidate, score));
		}
		scored.sort(Comparator.comparingInt(Scored::score).thenComparingInt(s -> s.name().length()).thenComparing(Scored::name));
		return scored.stream().limit(limit).map(Scored::name).map(BlockSpec::shortId).toList();
	}

	/** Levenshtein distance, giving up (returning a large value) once it exceeds {@code max}. */
	static int distance(String a, String b, int max) {
		if (Math.abs(a.length() - b.length()) > max) {
			return max + 1;
		}
		int[] previous = new int[b.length() + 1];
		int[] current = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++) {
			previous[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			current[0] = i;
			int rowMin = current[0];
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
				rowMin = Math.min(rowMin, current[j]);
			}
			if (rowMin > max) {
				return max + 1;
			}
			int[] swap = previous;
			previous = current;
			current = swap;
		}
		return previous[b.length()];
	}
}
