package io.github.duzzl.axiommcp.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Colour helpers for gradients: parsing hex colours and interpolating in a Lab-like space. The Lab conversion itself
 * is done by the integration layer (Axiom's OkLab scaling) so block colours and targets share one space.
 */
public final class ColourMath {
	private ColourMath() {
	}

	/** Parses "#rrggbb" or "rrggbb" to 0xRRGGBB. */
	public static int parseHex(String text) {
		String hex = text.trim();
		if (hex.startsWith("#")) {
			hex = hex.substring(1);
		}
		if (!hex.matches("[0-9a-fA-F]{6}")) {
			throw new InvalidSpecException("Colour '" + text + "' must be a hex colour like \"#7a9e3b\"");
		}
		return Integer.parseInt(hex, 16);
	}

	public static String toHex(int rgb) {
		return String.format(Locale.ROOT, "#%06x", rgb & 0xFFFFFF);
	}

	/**
	 * {@code steps} points evenly spaced along the polyline through {@code stops} (each a 3-vector), first and last
	 * point equal to the first and last stop. Each segment between stops gets an equal share of the steps.
	 */
	public static List<double[]> interpolate(List<double[]> stops, int steps) {
		if (stops.size() < 2) {
			throw new InvalidSpecException("A gradient needs at least two stops");
		}
		if (steps < 2) {
			throw new InvalidSpecException("A gradient needs at least two steps");
		}
		List<double[]> out = new ArrayList<>(steps);
		int segments = stops.size() - 1;
		for (int i = 0; i < steps; i++) {
			double t = (double) i / (steps - 1) * segments;
			int segment = Math.min((int) Math.floor(t), segments - 1);
			double local = t - segment;
			double[] a = stops.get(segment);
			double[] b = stops.get(segment + 1);
			out.add(new double[]{lerp(a[0], b[0], local), lerp(a[1], b[1], local), lerp(a[2], b[2], local)});
		}
		return out;
	}

	public static double distance(double[] a, double[] b) {
		double dx = a[0] - b[0];
		double dy = a[1] - b[1];
		double dz = a[2] - b[2];
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/** Multiplies two 0xRRGGBB colours channel by channel (how Minecraft tints a grey texture). */
	public static int tint(int baseRgb, int tintRgb) {
		int r = ((baseRgb >> 16) & 0xFF) * ((tintRgb >> 16) & 0xFF) / 255;
		int g = ((baseRgb >> 8) & 0xFF) * ((tintRgb >> 8) & 0xFF) / 255;
		int b = (baseRgb & 0xFF) * (tintRgb & 0xFF) / 255;
		return (r << 16) | (g << 8) | b;
	}

	/** Below this HSV saturation a texture average counts as grey, i.e. made to be tinted. */
	static final double GREY_SATURATION = 0.25;
	/** Brightness used for a tinted block whose texture average is not grey (it mixes in untinted parts). */
	static final int TINT_SHADE = 0xC8C8C8;

	/**
	 * The colour of a biome-tinted block from its texture average: a grey average is multiplied with the tint (as
	 * Minecraft renders it); a coloured average (for example grass blocks, whose average includes the dirt sides)
	 * would turn muddy, so the tint is used at a fixed shade instead. Approximation for map colours.
	 */
	public static int tintTexture(int baseRgb, int tintRgb) {
		int r = (baseRgb >> 16) & 0xFF;
		int g = (baseRgb >> 8) & 0xFF;
		int b = baseRgb & 0xFF;
		int max = Math.max(r, Math.max(g, b));
		int min = Math.min(r, Math.min(g, b));
		double saturation = max == 0 ? 0 : (max - min) / (double) max;
		return tint(saturation < GREY_SATURATION ? baseRgb : TINT_SHADE, tintRgb);
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}
}
