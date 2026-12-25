package io.github.duzzl.axiommcp.paint;

import com.moulberry.axiom.noise.WhiteNoise;
import com.moulberry.axiom.utils.BezierOperator;
import org.junit.jupiter.api.Test;

import java.util.function.DoubleUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GradientMathTest {
	@Test
	void planarPositionProjectsOntoTheLine() {
		GradientMath math = new GradientMath(new double[]{0.5, 64.5, 0.5}, new double[]{10.5, 64.5, 0.5}, false, true);
		assertEquals(0.0, math.position(0, 64, 0), 1e-9);
		assertEquals(0.5, math.position(5, 70, -3), 1e-9);
		assertEquals(1.0, math.position(10, 64, 0), 1e-9);
		assertEquals(1.0, math.position(20, 64, 0), 1e-9); // clamped
		assertEquals(0.0, math.position(-5, 64, 0), 1e-9);
	}

	@Test
	void withoutClampPositionsBeyondTheEndsAreSkipped() {
		GradientMath math = new GradientMath(new double[]{0, 0, 0}, new double[]{0, 10, 0}, false, false);
		assertTrue(Double.isNaN(math.position(0, 11, 0)));
		assertTrue(Double.isNaN(math.position(0, -2, 0)));
		assertEquals(0.45, math.position(0, 4, 0), 1e-9);
	}

	@Test
	void sphericalUsesDistance() {
		GradientMath math = new GradientMath(new double[]{0.5, 0.5, 0.5}, new double[]{0.5, 0.5, 8.5}, true, true);
		assertEquals(0.5, math.position(4, 0, 0), 1e-9);
		assertEquals(0.5, math.position(0, -4, 0), 1e-9);
	}

	@Test
	void identicalEndsAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> new GradientMath(new double[]{1, 2, 3}, new double[]{1, 2, 3}, false, true));
	}

	@Test
	void nearestUsesWeightedBands() {
		double[] weights = {1, 2, 1};
		assertEquals(0, GradientMath.pick(0.1, GradientMath.Blend.NEAREST, weights, 0, null));
		assertEquals(1, GradientMath.pick(0.3, GradientMath.Blend.NEAREST, weights, 0, null));
		assertEquals(1, GradientMath.pick(0.7, GradientMath.Blend.NEAREST, weights, 0, null));
		assertEquals(2, GradientMath.pick(0.8, GradientMath.Blend.NEAREST, weights, 0, null));
		assertEquals(2, GradientMath.pick(1.0, GradientMath.Blend.NEAREST, weights, 0, null));
	}

	@Test
	void bezierWithAxiomBasisIsOrderedOnAverage() {
		int n = 4;
		DoubleUnaryOperator[] basis = new DoubleUnaryOperator[n];
		for (int i = 0; i < n; i++) {
			basis[i] = new BezierOperator(i, n);
		}
		WhiteNoise noise = new WhiteNoise(42);
		double[] weights = {1, 1, 1, 1};
		double previousMean = -1;
		for (int step = 0; step <= 10; step++) {
			double t = step / 10.0;
			double sum = 0;
			int samples = 2000;
			for (int i = 0; i < samples; i++) {
				double random = noise.evaluate(i + 0.5, step + 0.5, 0.5);
				sum += GradientMath.pick(t, GradientMath.Blend.BEZIER, weights, random, basis);
			}
			double mean = sum / samples;
			assertTrue(mean >= previousMean - 0.05, "mean index must grow along the gradient: " + mean + " after " + previousMean);
			previousMean = mean;
		}
		assertEquals(0, GradientMath.pick(0.0, GradientMath.Blend.BEZIER, weights, 0.99, basis));
		assertEquals(3, GradientMath.pick(1.0, GradientMath.Blend.BEZIER, weights, 0.0, basis));
	}

	@Test
	void parseBlend() {
		assertEquals(GradientMath.Blend.BEZIER, GradientMath.Blend.parse("Bezier"));
		assertThrows(IllegalArgumentException.class, () -> GradientMath.Blend.parse("cubic"));
	}

	// Linear dither: anchors at i / (n - 1).

	@Test
	void linearEndpointsAndSingleEntry() {
		for (double random : new double[]{0, 0.3, 0.999999}) {
			assertEquals(0, GradientMath.linear(0, 4, random));
			assertEquals(3, GradientMath.linear(1, 4, random));
			assertEquals(0, GradientMath.linear(0.7, 1, random));
			// Every anchor returns its entry for every random value.
			assertEquals(1, GradientMath.linear(1.0 / 3, 4, random));
			assertEquals(2, GradientMath.linear(2.0 / 3, 4, random));
		}
		assertEquals(0, GradientMath.pick(0.5, GradientMath.Blend.LINEAR, new double[]{1}, 0.9, null));
	}

	@Test
	void linearOnlyMixesNeighboursAndAverageGrows() {
		int n = 5;
		double previousMean = -1;
		for (int step = 0; step <= 100; step++) {
			double t = step / 100.0;
			double scaled = t * (n - 1);
			int low = (int) Math.floor(scaled);
			int high = (int) Math.ceil(scaled);
			double sum = 0;
			int samples = 1000;
			for (int i = 0; i < samples; i++) {
				double random = (i + 0.5) / samples;
				int index = GradientMath.linear(t, n, random);
				assertTrue(index == low || index == high, "t=" + t + " gave " + index + ", expected " + low + " or " + high);
				sum += index;
			}
			double mean = sum / samples;
			assertTrue(mean >= previousMean, "mean index must not fall along the gradient: " + mean + " after " + previousMean);
			assertEquals(scaled, mean, 0.01, "mean index follows the linear ramp at t=" + t);
			previousMean = mean;
		}
	}

	@Test
	void linearMidpointMixesAboutHalfAndHalf() {
		WhiteNoise noise = new WhiteNoise(7);
		int later = 0;
		int samples = 20_000;
		double midpoint = 1.5 / 3; // halfway between the anchors of entries 1 and 2 of 4
		for (int i = 0; i < samples; i++) {
			double random = noise.evaluate(i + 0.5, 3.5, 0.5);
			int index = GradientMath.linear(midpoint, 4, random);
			assertTrue(index == 1 || index == 2);
			if (index == 2) {
				later++;
			}
		}
		double share = later / (double) samples;
		assertTrue(Math.abs(share - 0.5) < 0.03, "share of the later entry at the midpoint: " + share);
	}

	@Test
	void preparedPickerMatchesStaticPick() {
		double[] weights = {1, 3, 2};
		GradientMath.Picker nearest = new GradientMath.Picker(GradientMath.Blend.NEAREST, weights, null);
		for (int step = 0; step <= 20; step++) {
			double t = step / 20.0;
			assertEquals(GradientMath.nearest(t, weights), nearest.pick(t, 0));
		}
	}
}
