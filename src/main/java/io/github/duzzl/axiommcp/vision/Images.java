package io.github.duzzl.axiommcp.vision;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Image helpers for MCP image content: JPEG/PNG encoding, scaling, contact sheets, and built-in pixel-font labels.
 * Pure Java2D without system fonts, so it works in headless and game environments alike. Never call on the client thread.
 */
public final class Images {
	private Images() {
	}

	public static byte[] jpeg(BufferedImage image, double quality) throws IOException {
		BufferedImage rgb = image.getType() == BufferedImage.TYPE_INT_RGB ? image : copy(image, BufferedImage.TYPE_INT_RGB);
		Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
		if (!writers.hasNext()) {
			throw new IOException("No JPEG encoder available");
		}
		ImageWriter writer = writers.next();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
			writer.setOutput(stream);
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality((float) Math.max(0.1, Math.min(1.0, quality)));
			writer.write(null, new IIOImage(rgb, null, null), param);
		} finally {
			writer.dispose();
		}
		return out.toByteArray();
	}

	public static byte[] png(BufferedImage image) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		if (!ImageIO.write(image, "png", out)) {
			throw new IOException("No PNG encoder available");
		}
		return out.toByteArray();
	}

	public static BufferedImage copy(BufferedImage image, int type) {
		BufferedImage result = new BufferedImage(image.getWidth(), image.getHeight(), type);
		Graphics2D g = result.createGraphics();
		g.drawImage(image, 0, 0, null);
		g.dispose();
		return result;
	}

	/** Scales down (never up) to fit into maxWidth x maxHeight, keeping the aspect ratio. */
	public static BufferedImage fit(BufferedImage image, int maxWidth, int maxHeight) {
		double scale = Math.min(1.0, Math.min((double) maxWidth / image.getWidth(), (double) maxHeight / image.getHeight()));
		if (scale >= 1.0) {
			return image;
		}
		int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
		BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = result.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(image, 0, 0, width, height, null);
		g.dispose();
		return result;
	}

	/**
	 * Produces an image of exact {@code targetWidth x targetHeight}. When the aspect ratio differs from the source,
	 * center-crops the source to the target aspect ratio before scaling so geometry is never stretched.
	 */
	public static BufferedImage resizeTo(BufferedImage image, int targetWidth, int targetHeight) {
		if (image.getWidth() == targetWidth && image.getHeight() == targetHeight
				&& image.getType() == BufferedImage.TYPE_INT_RGB) {
			return image;
		}
		int srcW = image.getWidth();
		int srcH = image.getHeight();
		double srcAspect = (double) srcW / srcH;
		double dstAspect = (double) targetWidth / targetHeight;
		int sx0 = 0;
		int sy0 = 0;
		int sw = srcW;
		int sh = srcH;
		if (Math.abs(srcAspect - dstAspect) > 1e-3) {
			if (srcAspect > dstAspect) {
				sw = Math.max(1, (int) Math.round(srcH * dstAspect));
				sx0 = (srcW - sw) / 2;
			} else {
				sh = Math.max(1, (int) Math.round(srcW / dstAspect));
				sy0 = (srcH - sh) / 2;
			}
		}
		BufferedImage result = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = result.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(image, 0, 0, targetWidth, targetHeight, sx0, sy0, sx0 + sw, sy0 + sh, null);
		g.dispose();
		return result;
	}

	/** Size of one tile of a contact sheet: every frame is scaled to this size, keeping its aspect ratio. */
	public record SheetLayout(int columns, int rows, int cellWidth, int cellHeight, int tileWidth, int tileHeight) {
	}

	/** Gap in pixels between contact sheet cells and around the border. */
	public static final int SHEET_GAP = 4;

	/**
	 * The grid of a {@code sheetWidth x sheetHeight} contact sheet of {@code count} frames of {@code frameWidth x
	 * frameHeight}: equal cells, each frame scaled (up or down) to fit its cell with its aspect ratio kept.
	 */
	public static SheetLayout sheetLayout(int count, int columns, int frameWidth, int frameHeight, int sheetWidth, int sheetHeight) {
		int cols = Math.max(1, Math.min(columns, count));
		int rows = (count + cols - 1) / cols;
		int cellWidth = Math.max(1, (sheetWidth - SHEET_GAP * (cols + 1)) / cols);
		int cellHeight = Math.max(1, (sheetHeight - SHEET_GAP * (rows + 1)) / rows);
		double scale = Math.min((double) cellWidth / frameWidth, (double) cellHeight / frameHeight);
		int tileWidth = Math.max(1, Math.min(cellWidth, (int) Math.floor(frameWidth * scale)));
		int tileHeight = Math.max(1, Math.min(cellHeight, (int) Math.floor(frameHeight * scale)));
		return new SheetLayout(cols, rows, cellWidth, cellHeight, tileWidth, tileHeight);
	}

	/**
	 * Tiles {@code frames} into a sheet of exactly {@code sheetWidth x sheetHeight} pixels: a grid of up to
	 * {@code columns} columns of equal cells, each frame letterboxed (centred, aspect ratio kept) in its cell, with
	 * {@code labels} (or 1-based indices when null/blank) in each tile's top-left corner.
	 */
	public static BufferedImage contactSheet(List<BufferedImage> frames, List<String> labels, int columns, int sheetWidth, int sheetHeight) {
		if (frames.isEmpty()) {
			throw new IllegalArgumentException("no frames");
		}
		BufferedImage first = frames.getFirst();
		SheetLayout layout = sheetLayout(frames.size(), columns, first.getWidth(), first.getHeight(), sheetWidth, sheetHeight);
		BufferedImage sheet = new BufferedImage(sheetWidth, sheetHeight, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = sheet.createGraphics();
		g.setColor(new Color(24, 24, 24));
		g.fillRect(0, 0, sheetWidth, sheetHeight);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		// Spread the pixels left over by the integer cell size evenly around the grid.
		int usedWidth = layout.columns() * layout.cellWidth() + SHEET_GAP * (layout.columns() + 1);
		int usedHeight = layout.rows() * layout.cellHeight() + SHEET_GAP * (layout.rows() + 1);
		int originX = Math.max(0, (sheetWidth - usedWidth) / 2);
		int originY = Math.max(0, (sheetHeight - usedHeight) / 2);
		int textScale = Math.max(2, Math.min(3, layout.tileHeight() / 70));
		for (int i = 0; i < frames.size(); i++) {
			int cellX = originX + SHEET_GAP + (i % layout.columns()) * (layout.cellWidth() + SHEET_GAP);
			int cellY = originY + SHEET_GAP + (i / layout.columns()) * (layout.cellHeight() + SHEET_GAP);
			int x = cellX + (layout.cellWidth() - layout.tileWidth()) / 2;
			int y = cellY + (layout.cellHeight() - layout.tileHeight()) / 2;
			g.drawImage(frames.get(i), x, y, layout.tileWidth(), layout.tileHeight(), null);
			String label = labels != null && i < labels.size() && labels.get(i) != null && !labels.get(i).isBlank()
					? labels.get(i) : Integer.toString(i + 1);
			drawText(sheet, label, x + 3, y + 3, textScale, 0xFFFFFF);
		}
		g.dispose();
		return sheet;
	}

	/** Default column count for a contact sheet of {@code count} tiles. */
	public static int sheetColumns(int count) {
		if (count <= 1) {
			return 1;
		}
		if (count <= 4) {
			return 2;
		}
		return 3;
	}

	// ---- tiny 3x5 bitmap pixel font (no system font dependency) ----

	private static final Map<Character, String> GLYPHS = Map.ofEntries(
			Map.entry('0', "111101101101111"),
			Map.entry('1', "010110010010111"),
			Map.entry('2', "111001111100111"),
			Map.entry('3', "111001111001111"),
			Map.entry('4', "101101111001001"),
			Map.entry('5', "111100111001111"),
			Map.entry('6', "111100111101111"),
			Map.entry('7', "111001001001001"),
			Map.entry('8', "111101111101111"),
			Map.entry('9', "111101111001111"),
			Map.entry('A', "010101111101101"),
			Map.entry('B', "110101110101110"),
			Map.entry('C', "111100100100111"),
			Map.entry('D', "110101101101110"),
			Map.entry('E', "111100110100111"),
			Map.entry('F', "111100110100100"),
			Map.entry('G', "111100101101111"),
			Map.entry('H', "101101111101101"),
			Map.entry('I', "111010010010111"),
			Map.entry('J', "001001001101111"),
			Map.entry('K', "101101110101101"),
			Map.entry('L', "100100100100111"),
			Map.entry('M', "101111111101101"),
			Map.entry('N', "101111111101101"),
			Map.entry('O', "111101101101111"),
			Map.entry('P', "111101111100100"),
			Map.entry('Q', "111101101111001"),
			Map.entry('R', "110101110101101"),
			Map.entry('S', "011100010001110"),
			Map.entry('T', "111010010010010"),
			Map.entry('U', "101101101101111"),
			Map.entry('V', "101101101101010"),
			Map.entry('W', "101101111111101"),
			Map.entry('X', "101101010101101"),
			Map.entry('Y', "101101010010010"),
			Map.entry('Z', "111001010100111"),
			Map.entry('-', "000000111000000"),
			Map.entry('+', "000010111010000"),
			Map.entry('.', "000000000000010"),
			Map.entry(':', "000010000010000"),
			Map.entry('/', "001001010100100"),
			Map.entry('#', "101111101111101"),
			Map.entry('_', "000000000000111"));

	/** Pixel width of a label rendered by {@link #drawText} (including its 1-cell border). */
	public static int textWidth(String text, int scale) {
		return text.length() * 4 * scale + scale;
	}

	/** Pixel height of a label rendered by {@link #drawText} (including its 1-cell border). */
	public static int textHeight(int scale) {
		return 7 * scale;
	}

	/** Draws supported 3x5 bitmap glyphs (A-Z, 0-9, -, +, ., :, /, #, _) with a dark backing box. */
	public static void drawText(BufferedImage image, String text, int x, int y, int scale, int rgb) {
		int width = textWidth(text, scale);
		int height = textHeight(scale);
		for (int py = Math.max(0, y); py < Math.min(image.getHeight(), y + height); py++) {
			for (int px = Math.max(0, x); px < Math.min(image.getWidth(), x + width); px++) {
				image.setRGB(px, py, 0x000000);
			}
		}
		int cursor = x + scale;
		for (char raw : text.toCharArray()) {
			String glyph = GLYPHS.get(Character.toUpperCase(raw));
			if (glyph != null) {
				for (int row = 0; row < 5; row++) {
					for (int col = 0; col < 3; col++) {
						if (glyph.charAt(row * 3 + col) == '1') {
							fill(image, cursor + col * scale, y + scale + row * scale, scale, rgb);
						}
					}
				}
			}
			cursor += 4 * scale;
		}
	}

	private static void fill(BufferedImage image, int x, int y, int size, int rgb) {
		for (int py = y; py < y + size; py++) {
			for (int px = x; px < x + size; px++) {
				if (px >= 0 && py >= 0 && px < image.getWidth() && py < image.getHeight()) {
					image.setRGB(px, py, rgb);
				}
			}
		}
	}
}
