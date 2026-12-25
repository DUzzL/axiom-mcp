package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compact encodings for block data sent to the model.
 */
public final class Encoders {
	private Encoders() {
	}

	/** Assigns palette indices to names in order of first appearance. */
	public static final class NamePalette {
		private final Map<String, Integer> index = new HashMap<>();
		private final List<String> names = new ArrayList<>();

		public int indexOf(String name) {
			Integer existing = index.get(name);
			if (existing != null) {
				return existing;
			}
			names.add(name);
			index.put(name, names.size() - 1);
			return names.size() - 1;
		}

		public List<String> names() {
			return names;
		}

		public JsonArray toJson() {
			JsonArray array = new JsonArray();
			names.forEach(array::add);
			return array;
		}
	}

	/**
	 * Run-length encodes one row of palette indices as a flat array {@code [index, count, index, count, ...]}.
	 * Example: {@code [0,0,0,2,2]} becomes {@code [0,3,2,2]}.
	 */
	public static JsonArray runLength(int[] row) {
		JsonArray out = new JsonArray();
		int i = 0;
		while (i < row.length) {
			int value = row[i];
			int run = 1;
			while (i + run < row.length && row[i + run] == value) {
				run++;
			}
			out.add(value);
			out.add(run);
			i += run;
		}
		return out;
	}

	/** Inverse of {@link #runLength} (for tests and clients). */
	public static int[] decodeRunLength(JsonArray encoded, int length) {
		int[] row = new int[length];
		int pos = 0;
		for (int i = 0; i + 1 < encoded.size(); i += 2) {
			int value = encoded.get(i).getAsInt();
			int run = encoded.get(i + 1).getAsInt();
			for (int k = 0; k < run; k++) {
				row[pos++] = value;
			}
		}
		if (pos != length) {
			throw new IllegalArgumentException("encoded row has " + pos + " entries, expected " + length);
		}
		return row;
	}
}
