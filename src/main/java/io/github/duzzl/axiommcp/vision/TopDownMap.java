package io.github.duzzl.axiommcp.vision;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Renders a {@link MapGrid} as a top-down map image with directional hillshading, water depth tinting,
 * optional coordinate grid with labels, optional N/E/S/W compass rose, and optional markers.
 * Pure Java2D without system fonts; safe to run on any worker thread.
 */
public final class TopDownMap {
	public static final int MAX_IMAGE_PIXELS = 1024;
	public static final int MAX_GRID_SIDE = 512;

	private TopDownMap() {
	}

	/** A point marker drawn on the map with an optional short label. */
	public record Marker(double x, double z, int rgb, String label) {
	}

	/** Integer pixel scale per column so the rendered image stays within {@code targetPixels}. */
	public static int scaleFor(MapGrid grid, int targetPixels) {
		int clamped = Math.max(1, Math.min(MAX_IMAGE_PIXELS, targetPixels));
		return Math.max(1, clamped / Math.max(grid.width(), grid.height()));
	}

	/**
	 * Renders terrain, optional coordinate grid (every {@code gridStep} blocks with labels), markers,
	 * and optional N/E/S/W compass overlay. Scales down if {@code grid} is wider than {@code maxImagePixels}.
	 */
	public static BufferedImage render(MapGrid grid, int maxImagePixels, List<Marker> markers,
									   Integer gridStep, boolean compass) {
		int limit = Math.max(64, Math.min(MAX_IMAGE_PIXELS, maxImagePixels));
		int scale = scaleFor(grid, limit);
		BufferedImage image = new BufferedImage(grid.width() * scale, grid.height() * scale, BufferedImage.TYPE_INT_RGB);
		for (int iz = 0; iz < grid.height(); iz++) {
			for (int ix = 0; ix < grid.width(); ix++) {
				int index = grid.index(ix, iz);
				int rgb;
				if (!grid.loaded()[index]) {
					rgb = ((ix + iz) & 1) == 0 ? 0x1E1E1E : 0x2A2A2A;
				} else {
					int base = grid.colors()[index] == 0 ? 0x7F7F7F : (grid.colors()[index] & 0xFFFFFF);
					int depth = grid.waterDepth()[index];
					if (depth > 0) {
						rgb = tintWater(base, depth, ix, iz);
					} else {
						double shade = hillshade(grid, ix, iz, index);
						rgb = shade(base, shade);
					}
				}
				for (int py = 0; py < scale; py++) {
					for (int px = 0; px < scale; px++) {
						image.setRGB(ix * scale + px, iz * scale + py, rgb);
					}
				}
			}
		}

		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		boolean drawCompass = compass && image.getWidth() >= 56 && image.getHeight() >= 56;
		int compassBoxSize = Math.max(44, Math.min(64, Math.min(image.getWidth(), image.getHeight()) / 7));
		int compassRightReserved = drawCompass ? compassBoxSize + 12 : 0;

		if (gridStep != null && gridStep > 0) {
			drawGrid(image, g, grid, scale, gridStep, compassRightReserved);
		}

		if (markers != null && !markers.isEmpty()) {
			drawMarkers(image, g, grid, scale, markers);
		}

		if (drawCompass) {
			drawCompass(image, g, compassBoxSize);
		}
		g.dispose();

		if (image.getWidth() > limit || image.getHeight() > limit) {
			return Images.fit(image, limit, limit);
		}
		return image;
	}

	/** Directional NW hillshade: higher than north/west neighbours is brighter, lower is darker. */
	static double hillshade(MapGrid grid, int ix, int iz, int index) {
		int h = grid.heights()[index];
		int north = iz > 0 && grid.loaded()[grid.index(ix, iz - 1)] ? grid.heights()[grid.index(ix, iz - 1)] : h;
		int west = ix > 0 && grid.loaded()[grid.index(ix - 1, iz)] ? grid.heights()[grid.index(ix - 1, iz)] : h;
		double slope = (h - north) * 0.75 + (h - west) * 0.25;
		if (slope > 0.0) {
			return Math.min(1.06, 0.86 + Math.min(slope, 4.0) * 0.05);
		}
		if (slope < 0.0) {
			return Math.max(0.64, 0.86 + Math.max(slope, -4.0) * 0.055);
		}
		return 0.86;
	}

	/** Tints water columns by depth: shallow water is lighter turquoise, deep water is darker blue. */
	static int tintWater(int baseRgb, int depth, int ix, int iz) {
		// Depth 1 -> bright (~1.05), depth >= 16 -> deep (~0.56), subtle dither at band edges.
		double t = Math.min(1.0, (depth - 1) / 14.0);
		double dither = ((ix + iz) & 1) == 0 ? 0.02 : -0.02;
		double factor = Math.max(0.50, Math.min(1.08, 1.04 - 0.46 * t + dither));
		int r = (baseRgb >> 16) & 0xFF;
		int g = (baseRgb >> 8) & 0xFF;
		int b = baseRgb & 0xFF;
		// Slightly boost cyan-green on very shallow water and deepen blue at depth.
		int nr = clampByte((int) Math.round(r * factor * (1.0 - 0.12 * t)));
		int ng = clampByte((int) Math.round(g * factor * (1.04 - 0.14 * t)));
		int nb = clampByte((int) Math.round(b * Math.min(1.08, factor + 0.06)));
		return (nr << 16) | (ng << 8) | nb;
	}

	/** Whether a marker lies on the map: inside [minX, maxX + step) x [minZ, maxZ + step) of the sampled grid. */
	public static boolean onMap(MapGrid grid, Marker marker) {
		return marker.x() >= grid.minX() && marker.x() < grid.maxXExclusive()
				&& marker.z() >= grid.minZ() && marker.z() < grid.maxZExclusive();
	}

	private static void drawMarkers(BufferedImage image, Graphics2D g, MapGrid grid, int scale, List<Marker> markers) {
		int radius = Math.max(4, Math.min(8, scale * 2));
		int textScale = Math.max(1, Math.min(2, Math.min(image.getWidth(), image.getHeight()) / 260));
		for (Marker marker : markers) {
			int px = edgePixelX(grid, scale, marker.x());
			int py = edgePixelY(grid, scale, marker.z());
			g.setColor(Color.BLACK);
			g.fillOval(px - radius - 1, py - radius - 1, 2 * radius + 2, 2 * radius + 2);
			g.setColor(new Color(marker.rgb() & 0xFFFFFF));
			g.fillOval(px - radius, py - radius, 2 * radius, 2 * radius);
			if (marker.label() != null && !marker.label().isBlank()) {
				String text = marker.label().length() > 16 ? marker.label().substring(0, 16) : marker.label();
				int lw = Images.textWidth(text, textScale);
				int lh = Images.textHeight(textScale);
				int lx = Math.max(2, Math.min(image.getWidth() - lw - 2, px + radius + 3));
				int ly = Math.max(2, Math.min(image.getHeight() - lh - 2, py - lh / 2));
				Images.drawText(image, text, lx, ly, textScale, marker.rgb() & 0xFFFFFF);
			}
		}
	}

	private static void drawGrid(BufferedImage image, Graphics2D g, MapGrid grid, int scale, int gridStep, int compassRightReserved) {
		int imgW = image.getWidth();
		int imgH = image.getHeight();
		int minX = grid.minX();
		int maxXExcl = grid.maxXExclusive();
		int minZ = grid.minZ();
		int maxZExcl = grid.maxZExclusive();

		int textScale = Math.max(1, Math.min(2, Math.min(imgW, imgH) / 240));
		int labelH = Images.textHeight(textScale);

		g.setStroke(new BasicStroke(1.0f));
		int firstX = Math.floorDiv(minX + gridStep - 1, gridStep) * gridStep;
		int firstZ = Math.floorDiv(minZ + gridStep - 1, gridStep) * gridStep;

		for (int gx = firstX; gx < maxXExcl; gx += gridStep) {
			int px = edgePixelX(grid, scale, gx);
			if (px >= 0 && px < imgW) {
				g.setColor(new Color(0, 0, 0, 80));
				if (px + 1 < imgW) {
					g.drawLine(px + 1, 0, px + 1, imgH - 1);
				}
				g.setColor(new Color(255, 255, 255, 130));
				g.drawLine(px, 0, px, imgH - 1);
			}
		}
		for (int gz = firstZ; gz < maxZExcl; gz += gridStep) {
			int py = edgePixelY(grid, scale, gz);
			if (py >= 0 && py < imgH) {
				g.setColor(new Color(0, 0, 0, 80));
				if (py + 1 < imgH) {
					g.drawLine(0, py + 1, imgW - 1, py + 1);
				}
				g.setColor(new Color(255, 255, 255, 130));
				g.drawLine(0, py, imgW - 1, py);
			}
		}

		// X labels along the top edge.
		boolean hasLastX = false;
		int lastXRight = 0;
		for (int gx = firstX; gx < maxXExcl; gx += gridStep) {
			int px = edgePixelX(grid, scale, gx);
			String label = Integer.toString(gx);
			int lw = Images.textWidth(label, textScale);
			int lx = px + 2;
			if (lx >= 2 && lx + lw < imgW - compassRightReserved && (!hasLastX || lx > lastXRight + 4)) {
				Images.drawText(image, label, lx, 2, textScale, 0xE8F4FF);
				hasLastX = true;
				lastXRight = lx + lw;
			}
		}
		// Z labels along the left edge (below top X labels).
		int lastZBottom = labelH + 4;
		for (int gz = firstZ; gz < maxZExcl; gz += gridStep) {
			int py = edgePixelY(grid, scale, gz);
			String label = Integer.toString(gz);
			int ly = py + 2;
			if (ly > lastZBottom + 4 && ly + labelH < imgH - 2) {
				Images.drawText(image, label, 2, ly, textScale, 0xE8F4FF);
				lastZBottom = ly + labelH;
			}
		}
	}

	private static void drawCompass(BufferedImage image, Graphics2D g, int size) {
		int margin = 6;
		int bx = image.getWidth() - size - margin;
		int by = margin;
		g.setColor(new Color(18, 18, 22, 190));
		g.fillRoundRect(bx, by, size, size, 8, 8);
		g.setColor(new Color(255, 255, 255, 160));
		g.setStroke(new BasicStroke(1.0f));
		g.drawRoundRect(bx, by, size - 1, size - 1, 8, 8);

		int cx = bx + size / 2;
		int cy = by + size / 2;
		int arm = size / 2 - 14;
		if (arm >= 4) {
			g.setStroke(new BasicStroke(1.5f));
			g.setColor(new Color(220, 220, 220, 220));
			g.drawLine(cx - arm, cy, cx + arm, cy);
			g.drawLine(cx, cy, cx, cy + arm);
			// North arrow (-Z, up) highlighted in red.
			g.setColor(new Color(255, 75, 65, 245));
			g.drawLine(cx, cy, cx, cy - arm);
			g.drawLine(cx, cy - arm, cx - 3, cy - arm + 4);
			g.drawLine(cx, cy - arm, cx + 3, cy - arm + 4);
		}
		int ts = 1;
		int charW = Images.textWidth("N", ts);
		int charH = Images.textHeight(ts);
		Images.drawText(image, "N", cx - charW / 2, by + 2, ts, 0xFF4B41);
		Images.drawText(image, "S", cx - charW / 2, by + size - charH - 2, ts, 0xFFFFFF);
		Images.drawText(image, "W", bx + 2, cy - charH / 2, ts, 0xFFFFFF);
		Images.drawText(image, "E", bx + size - charW - 2, cy - charH / 2, ts, 0xFFFFFF);
	}

	public static int edgePixelX(MapGrid grid, int scale, double worldX) {
		return (int) Math.round((worldX - grid.minX()) / grid.step() * scale);
	}

	public static int edgePixelY(MapGrid grid, int scale, double worldZ) {
		return (int) Math.round((worldZ - grid.minZ()) / grid.step() * scale);
	}

	static int shade(int rgb, double factor) {
		int r = clampByte((int) Math.round(((rgb >> 16) & 0xFF) * factor));
		int g = clampByte((int) Math.round(((rgb >> 8) & 0xFF) * factor));
		int b = clampByte((int) Math.round((rgb & 0xFF) * factor));
		return (r << 16) | (g << 8) | b;
	}

	private static int clampByte(int v) {
		return Math.max(0, Math.min(255, v));
	}
}
