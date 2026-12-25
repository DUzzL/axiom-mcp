package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Collects the block strings of one request that cannot be resolved (unknown ids or tags, bad properties), so the
 * request can be refused once with all of them instead of one at a time. Each distinct input is reported once.
 */
public final class BlockProblems {
	/** Problems listed in the error message; further ones are only counted. */
	public static final int MAX_REPORTED = 30;

	private final Map<String, InvalidSpecException> problems = new LinkedHashMap<>();

	/** Resolves {@code input}; on failure records the problem and returns null. */
	public <T> T attempt(String input, Function<String, T> resolver) {
		InvalidSpecException known = problems.get(input);
		if (known != null) {
			return null;
		}
		try {
			return resolver.apply(input);
		} catch (InvalidSpecException e) {
			problems.put(input, e);
			return null;
		}
	}

	/**
	 * Runs one argument's resolution (a palette, a block list, a matcher) and keeps its problems instead of throwing,
	 * so all block arguments of a request are reported together by {@link #throwIfAny()}.
	 *
	 * @return the result, or null when it failed
	 */
	public <T> T part(java.util.function.Supplier<T> resolution) {
		try {
			return resolution.get();
		} catch (Combined combined) {
			combined.problems.forEach(this::add);
		} catch (UnknownBlockException unknown) {
			add((unknown.isTag() ? "#" : "") + unknown.input(), unknown);
		} catch (InvalidSpecException other) {
			add(other.getMessage(), other);
		}
		return null;
	}

	/** The refusal for more than one problem; keeps them so a caller can merge several arguments. */
	public static final class Combined extends InvalidSpecException {
		private final Map<String, InvalidSpecException> problems;

		Combined(String message, Map<String, InvalidSpecException> problems) {
			super(message);
			this.problems = new LinkedHashMap<>(problems);
		}
	}

	/** Records a problem found elsewhere (e.g. while parsing). */
	public void add(String input, InvalidSpecException problem) {
		problems.putIfAbsent(input, problem);
	}

	public boolean isEmpty() {
		return problems.isEmpty();
	}

	public int size() {
		return problems.size();
	}

	/**
	 * Throws when anything failed: the original exception for a single problem, else one exception listing every
	 * problem (each unknown id with its close matches).
	 */
	public void throwIfAny() {
		if (problems.isEmpty()) {
			return;
		}
		if (problems.size() == 1) {
			throw problems.values().iterator().next();
		}
		throw new Combined(message(), problems);
	}

	/** The combined message for more than one problem. */
	String message() {
		List<String> unknown = new ArrayList<>();
		List<String> other = new ArrayList<>();
		int listed = 0;
		for (InvalidSpecException problem : problems.values()) {
			if (listed++ >= MAX_REPORTED) {
				break;
			}
			if (problem instanceof UnknownBlockException u) {
				String prefix = u.isTag() ? "#" : "";
				List<String> close = u.suggestions();
				unknown.add("'" + prefix + u.input() + "'" + (close.isEmpty() ? " (no close match)"
						: " (did you mean: " + prefix + String.join(", " + prefix, close) + "?)"));
			} else {
				other.add(problem.getMessage());
			}
		}
		StringBuilder text = new StringBuilder();
		text.append(problems.size()).append(" block strings in this request cannot be used; nothing was changed. Fix all of them and send the request again.");
		if (!unknown.isEmpty()) {
			text.append(" Unknown: ").append(String.join("; ", unknown)).append('.');
		}
		if (!other.isEmpty()) {
			text.append(" Invalid: ").append(String.join(" ", other));
		}
		if (problems.size() > MAX_REPORTED) {
			text.append(" ... and ").append(problems.size() - MAX_REPORTED).append(" more not listed.");
		}
		text.append(" block_info checks a list of blocks in one call.");
		return text.toString();
	}
}
