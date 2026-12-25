package io.github.duzzl.axiommcp.world;

import java.util.List;
import java.util.function.Supplier;

/**
 * A block id or block tag the registry does not know. The close matches are computed only when the message or the
 * suggestions are read, so a request with many unknown ids only pays for the ones that are reported.
 */
public final class UnknownBlockException extends InvalidSpecException {
	private final String input;
	private final boolean tag;
	private final Supplier<List<String>> finder;
	private List<String> suggestions;

	/**
	 * @param input  the id or tag as the model wrote it (short id, tags without '#')
	 * @param tag    true for a block tag
	 * @param finder computes the close matches (short names, tags without '#')
	 */
	public UnknownBlockException(String input, boolean tag, Supplier<List<String>> finder) {
		super(input);
		this.input = input;
		this.tag = tag;
		this.finder = finder;
	}

	public String input() {
		return input;
	}

	public boolean isTag() {
		return tag;
	}

	public synchronized List<String> suggestions() {
		if (suggestions == null) {
			suggestions = List.copyOf(finder.get());
		}
		return suggestions;
	}

	@Override
	public String getMessage() {
		List<String> close = suggestions();
		String prefix = tag ? "#" : "";
		return "Unknown block " + (tag ? "tag " : "") + "'" + prefix + input + "'."
				+ (close.isEmpty() ? "" : " Did you mean: " + prefix + String.join(", " + prefix, close) + "?");
	}
}
