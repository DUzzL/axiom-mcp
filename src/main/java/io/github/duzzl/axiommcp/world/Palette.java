package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * One block or a weighted list of blocks. {@link #pick} chooses per position with seeded white noise, so a fill
 * with the same seed always gives the same result.
 *
 * @param <T> the block type (a spec string in tests, a block state in the game)
 */
public final class Palette<T> {
	public record Entry<T>(T block, double weight) {
	}

	private final List<Entry<T>> entries;
	private final double[] cumulative;
	private final long seed;

	public Palette(List<Entry<T>> entries, long seed) {
		if (entries.isEmpty()) {
			throw new InvalidSpecException("palette must contain at least one block");
		}
		this.entries = List.copyOf(entries);
		this.seed = seed;
		cumulative = new double[entries.size()];
		double total = 0;
		for (int i = 0; i < entries.size(); i++) {
			double weight = entries.get(i).weight();
			if (!(weight > 0) || Double.isInfinite(weight)) {
				throw new InvalidSpecException("palette weights must be positive numbers");
			}
			total += weight;
			cumulative[i] = total;
		}
		for (int i = 0; i < cumulative.length; i++) {
			cumulative[i] /= total;
		}
	}

	public static <T> Palette<T> single(T block) {
		return new Palette<>(List.of(new Entry<>(block, 1)), 0);
	}

	public List<Entry<T>> entries() {
		return entries;
	}

	public long seed() {
		return seed;
	}

	public boolean isSingle() {
		return entries.size() == 1;
	}

	public T pick(int x, int y, int z) {
		if (entries.size() == 1) {
			return entries.getFirst().block();
		}
		double value = PositionHash.unit(x, y, z, seed);
		for (int i = 0; i < cumulative.length - 1; i++) {
			if (value < cumulative[i]) {
				return entries.get(i).block();
			}
		}
		return entries.getLast().block();
	}

	/** The same weights and seed with converted blocks. */
	public <R> Palette<R> map(Function<T, R> mapper) {
		List<Entry<R>> mapped = new ArrayList<>(entries.size());
		for (Entry<T> entry : entries) {
			mapped.add(new Entry<>(mapper.apply(entry.block()), entry.weight()));
		}
		return new Palette<>(mapped, seed);
	}

	/** "stone" or "60% stone, 40% andesite" for history descriptions. */
	public String describe(Function<T, String> name) {
		if (entries.size() == 1) {
			return name.apply(entries.getFirst().block());
		}
		double total = entries.stream().mapToDouble(Entry::weight).sum();
		StringBuilder builder = new StringBuilder();
		for (Entry<T> entry : entries) {
			if (!builder.isEmpty()) {
				builder.append(", ");
			}
			builder.append(Math.round(entry.weight() / total * 100)).append("% ").append(name.apply(entry.block()));
		}
		return builder.toString();
	}
}
