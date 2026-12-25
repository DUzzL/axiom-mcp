package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A block-state string as the model writes it, parsed but not yet checked against the block registry:
 * {@code stone}, {@code minecraft:oak_stairs[facing=east,half=top]}. A missing namespace means {@code minecraft}.
 * Properties that are not given keep the block's default value.
 *
 * @param id         namespaced block id, lower case
 * @param properties property name to value, in the order written
 */
public record BlockSpec(String id, Map<String, String> properties) {
	private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+(:[a-z0-9_./-]+)?");
	private static final Pattern NAME = Pattern.compile("[a-z0-9_]+");
	public static final int MAX_LENGTH = 256;

	public BlockSpec {
		properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
	}

	/** @throws InvalidSpecException if the text is not a block-state string */
	public static BlockSpec parse(String text) {
		if (text == null || text.isBlank()) {
			throw new InvalidSpecException("Block must not be empty; write e.g. \"stone\" or \"oak_stairs[facing=east]\"");
		}
		String trimmed = text.trim().toLowerCase(Locale.ROOT);
		if (trimmed.length() > MAX_LENGTH) {
			throw new InvalidSpecException("Block '" + text.substring(0, 40) + "...' is too long");
		}
		if (trimmed.startsWith("#")) {
			throw new InvalidSpecException("'" + text + "' is a block tag; a single block is needed here");
		}
		String idPart = trimmed;
		Map<String, String> properties = new LinkedHashMap<>();
		int bracket = trimmed.indexOf('[');
		if (bracket >= 0) {
			if (!trimmed.endsWith("]")) {
				throw new InvalidSpecException("Block '" + text + "': properties must end with ']'");
			}
			idPart = trimmed.substring(0, bracket);
			String inner = trimmed.substring(bracket + 1, trimmed.length() - 1).trim();
			if (!inner.isEmpty()) {
				for (String pair : inner.split(",")) {
					int eq = pair.indexOf('=');
					if (eq <= 0) {
						throw new InvalidSpecException("Block '" + text + "': property '" + pair.trim() + "' must be name=value");
					}
					String name = pair.substring(0, eq).trim();
					String value = pair.substring(eq + 1).trim();
					if (!NAME.matcher(name).matches() || !NAME.matcher(value).matches()) {
						throw new InvalidSpecException("Block '" + text + "': invalid property '" + pair.trim() + "'");
					}
					if (properties.put(name, value) != null) {
						throw new InvalidSpecException("Block '" + text + "': property '" + name + "' is given twice");
					}
				}
			}
		}
		idPart = idPart.trim();
		if (!ID.matcher(idPart).matches()) {
			throw new InvalidSpecException("Block '" + text + "' is not a valid block id");
		}
		if (!idPart.contains(":")) {
			idPart = "minecraft:" + idPart;
		}
		return new BlockSpec(idPart, properties);
	}

	/** The id without the "minecraft:" namespace, as models usually write it. */
	public String shortId() {
		return shortId(id);
	}

	public static String shortId(String id) {
		return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
	}

	@Override
	public String toString() {
		if (properties.isEmpty()) {
			return shortId();
		}
		StringBuilder builder = new StringBuilder(shortId()).append('[');
		properties.forEach((name, value) -> {
			if (builder.charAt(builder.length() - 1) != '[') {
				builder.append(',');
			}
			builder.append(name).append('=').append(value);
		});
		return builder.append(']').toString();
	}

	/**
	 * Parses a palette argument: a block string, or an array of block strings and/or {@code {"block", "weight"}}
	 * objects (weight default 1).
	 */
	public static Palette<BlockSpec> parsePalette(JsonElement element, long seed) {
		BlockProblems problems = new BlockProblems();
		List<Palette.Entry<BlockSpec>> entries = parsePaletteEntries(element, problems);
		problems.throwIfAny();
		return new Palette<>(entries, seed);
	}

	/**
	 * Parses the entries of a palette argument; malformed block strings are recorded in {@code problems} and left out
	 * (a wrong structure still throws).
	 */
	public static List<Palette.Entry<BlockSpec>> parsePaletteEntries(JsonElement element, BlockProblems problems) {
		List<Palette.Entry<BlockSpec>> entries = new ArrayList<>();
		if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
			entries.add(new Palette.Entry<>(parse(element.getAsString()), 1));
		} else if (element != null && element.isJsonArray()) {
			JsonArray array = element.getAsJsonArray();
			for (JsonElement item : array) {
				if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
					BlockSpec spec = problems.attempt(item.getAsString(), BlockSpec::parse);
					if (spec != null) {
						entries.add(new Palette.Entry<>(spec, 1));
					}
				} else if (item.isJsonObject()) {
					JsonObject object = item.getAsJsonObject();
					JsonElement block = object.get("block");
					if (block == null || !block.isJsonPrimitive() || !block.getAsJsonPrimitive().isString()) {
						throw new InvalidSpecException("Every palette entry needs \"block\", e.g. {\"block\":\"stone\",\"weight\":3}");
					}
					double weight = 1;
					if (object.has("weight")) {
						JsonElement w = object.get("weight");
						if (!w.isJsonPrimitive() || !w.getAsJsonPrimitive().isNumber()) {
							throw new InvalidSpecException("Palette weight must be a number");
						}
						weight = w.getAsDouble();
					}
					BlockSpec spec = problems.attempt(block.getAsString(), BlockSpec::parse);
					if (spec != null) {
						entries.add(new Palette.Entry<>(spec, weight));
					}
				} else {
					throw new InvalidSpecException("Palette entries must be block strings or {\"block\",\"weight\"} objects");
				}
			}
		} else {
			throw new InvalidSpecException("palette must be a block string or a list of {\"block\",\"weight\"}");
		}
		return entries;
	}
}
