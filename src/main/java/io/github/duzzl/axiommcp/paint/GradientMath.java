package io.github.duzzl.axiommcp.paint;

import java.util.Locale;
import java.util.function.DoubleUnaryOperator;

/**
 * Where a block lies along a gradient and which palette entry it gets.
 *
 * <p>The gradient runs from {@code from} to {@code to}. Planar: the position is projected onto that line (planes
 * perpendicular to it share one value). Spherical: the distance from {@code from}, with {@code |to - from|} as 1.
 * Positions are block centres.
 * <p>For Bezier blending, callers supply Axiom's {@code BezierOperator} instances as the basis functions.
 */
public final class GradientMath {
	/** How neighbouring palette entries meet. */
	public enum Blend {
		/** Hard bands, sized by the entry weights. */
		NEAREST,
		/**
		 * Entry i sits at gradient value i/(n-1); between two neighbouring entries the later one's share rises linearly
		 * from 0 to 1 (randomly per block); weights are ignored.
		 */
		LINEAR,
		/** Every entry is mixed in with Bernstein (Bezier) weights, giving soft, wide transitions; weights are ignored. */
		BEZIER;

		public static Blend parse(String text) {
			return switch (text.toLowerCase(Locale.ROOT)) {
				case "nearest", "none" -> NEAREST;
				case "linear" -> LINEAR;
				case "bezier" -> BEZIER;
				default -> throw new IllegalArgumentException("Unknown dither mode '" + text + "'. Use nearest, linear or bezier.");
			};
		}
	}

	private final double fromX, fromY, fromZ;
	private final double dirX, dirY, dirZ;
	private final double lengthSquared;
	private final double length;
	private final boolean spherical;
	private final boolean clamp;

	/**
	 * @param from      start point (world coordinates; use block centre + 0.5 for a block)
	 * @param to        end point
	 * @param spherical distance from {@code from} instead of the projection onto the line
	 * @param clamp     positions beyond the ends get the first/last entry; false leaves them unchanged
	 */
	public GradientMath(double[] from, double[] to, boolean spherical, boolean clamp) {
		this.fromX = from[0];
		this.fromY = from[1];
		this.fromZ = from[2];
		this.dirX = to[0] - from[0];
		this.dirY = to[1] - from[1];
		this.dirZ = to[2] - from[2];
		this.lengthSquared = dirX * dirX + dirY * dirY + dirZ * dirZ;
		this.length = Math.sqrt(lengthSquared);
		if (length < 1e-6) {
			throw new IllegalArgumentException("from and to must be different points");
		}
		this.spherical = spherical;
		this.clamp = clamp;
	}

	/** The gradient value of a block in [0, 1], or NaN when it lies beyond the ends and clamping is off. */
	public double position(int x, int y, int z) {
		double px = x + 0.5 - fromX;
		double py = y + 0.5 - fromY;
		double pz = z + 0.5 - fromZ;
		double t = spherical
				? Math.sqrt(px * px + py * py + pz * pz) / length
				: (px * dirX + py * dirY + pz * dirZ) / lengthSquared;
		if (t < 0 || t > 1) {
			if (!clamp) {
				return Double.NaN;
			}
			t = Math.max(0, Math.min(1, t));
		}
		return t;
	}

	/**
	 * Index of the palette entry for gradient value {@code t}.
	 *
	 * @param weights relative band widths (NEAREST only)
	 * @param random  a value in [0, 1) that is stable per block (LINEAR and BEZIER)
	 * @param basis   one weight function per entry (BEZIER only), e.g. Bernstein polynomials
	 */
	public static int pick(double t, Blend blend, double[] weights, double random, DoubleUnaryOperator[] basis) {
		return new Picker(blend, weights, basis).pick(t, random);
	}

	/**
	 * A palette prepared for picking: the band table is built once, so a pick allocates nothing (it runs for every
	 * block of an edit). Immutable, safe to use from several threads.
	 */
	public static final class Picker {
		private final Blend blend;
		private final int size;
		private final double[] cumulativeWeights;
		private final DoubleUnaryOperator[] basis;

		/**
		 * @param weights relative band widths (NEAREST only); their count is the palette size
		 * @param basis   one weight function per entry (BEZIER only), e.g. Bernstein polynomials
		 */
		public Picker(Blend blend, double[] weights, DoubleUnaryOperator[] basis) {
			this.blend = blend;
			this.size = weights.length;
			this.cumulativeWeights = cumulative(weights);
			this.basis = basis == null ? null : basis.clone();
		}

		/**
		 * @param t      gradient value in [0, 1]
		 * @param random a value in [0, 1) that is stable per block (LINEAR and BEZIER)
		 */
		public int pick(double t, double random) {
			if (size == 1) {
				return 0;
			}
			return switch (blend) {
				case NEAREST -> firstAbove(cumulativeWeights, t * cumulativeWeights[size - 1]);
				case LINEAR -> linear(t, size, random);
				case BEZIER -> weighted(t, basis, random);
			};
		}
	}

	/** Bands with widths proportional to the weights. */
	static int nearest(double t, double[] weights) {
		double[] cumulative = cumulative(weights);
		return firstAbove(cumulative, t * cumulative[cumulative.length - 1]);
	}

	/**
	 * Linear dither of an ordered palette.
	 *
	 * <p>The n entries are anchored at evenly spaced gradient values: entry {@code i} at {@code i / (n - 1)}, so the
	 * first entry sits at {@code t = 0} and the last at {@code t = 1}. Between the anchors of entries {@code i} and
	 * {@code i + 1} the value {@code f = t * (n - 1) - i} (0 at the earlier anchor, 1 at the later one) is the
	 * probability of the later entry: it is chosen exactly when {@code random < f}. So at an anchor the entry is
	 * returned for every {@code random}, only the two neighbours ever mix, and halfway between them each gets about
	 * half of the blocks. Values outside [0, 1] return the first/last entry. Pure and allocation free.
	 *
	 * @param t      gradient value in [0, 1]
	 * @param n      palette size, at least 1
	 * @param random a value in [0, 1) that is stable per block
	 */
	static int linear(double t, int n, double random) {
		if (n <= 1 || t <= 0) {
			return 0;
		}
		int last = n - 1;
		if (t >= 1) {
			return last;
		}
		double scaled = t * last;
		int earlier = Math.min(last, (int) scaled);
		double share = scaled - earlier;
		return random < share ? Math.min(last, earlier + 1) : earlier;
	}

	/**
	 * Picks an entry with probability proportional to its basis weight at {@code t}. Two passes over the basis (total
	 * first, then the walk to the chosen entry) instead of a table, so nothing is allocated per block.
	 */
	static int weighted(double t, DoubleUnaryOperator[] basis, double random) {
		double total = 0;
		for (DoubleUnaryOperator function : basis) {
			total += Math.max(0, function.applyAsDouble(t));
		}
		if (!(total > 0)) {
			return (int) Math.max(0, Math.min(basis.length - 1, Math.floor(t * basis.length)));
		}
		double target = random * total;
		double running = 0;
		for (int i = 0; i < basis.length; i++) {
			running += Math.max(0, basis[i].applyAsDouble(t));
			if (running > target) {
				return i;
			}
		}
		return basis.length - 1;
	}

	/** Running totals: {@code result[i]} is the sum of {@code values[0..i]}. */
	private static double[] cumulative(double[] values) {
		double[] result = new double[values.length];
		double sum = 0;
		for (int i = 0; i < values.length; i++) {
			sum += values[i];
			result[i] = sum;
		}
		return result;
	}

	/** Smallest index whose running total is strictly greater than {@code target}; the last index if none is. */
	private static int firstAbove(double[] cumulative, double target) {
		int low = 0;
		int high = cumulative.length - 1;
		while (low < high) {
			int mid = (low + high) >>> 1;
			if (cumulative[mid] > target) {
				high = mid;
			} else {
				low = mid + 1;
			}
		}
		return low;
	}
}
