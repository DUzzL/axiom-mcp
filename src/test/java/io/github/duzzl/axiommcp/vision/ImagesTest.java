package io.github.duzzl.axiommcp.vision;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImagesTest {
	private static BufferedImage solid(int width, int height, int argb, int type) {
		BufferedImage image = new BufferedImage(width, height, type);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				image.setRGB(x, y, argb);
			}
		}
		return image;
	}

	@Test
	void jpegFromArgbKeepsColors() throws Exception {
		byte[] jpeg = Images.jpeg(solid(64, 32, 0xFF3366CC, BufferedImage.TYPE_INT_ARGB), 0.9);
		assertEquals((byte) 0xFF, jpeg[0]);
		assertEquals((byte) 0xD8, jpeg[1]);
		BufferedImage back = ImageIO.read(new ByteArrayInputStream(jpeg));
		int rgb = back.getRGB(32, 16);
		assertTrue(Math.abs(((rgb >> 16) & 0xFF) - 0x33) < 8 && Math.abs((rgb & 0xFF) - 0xCC) < 8, Integer.toHexString(rgb));
	}

	@Test
	void pngRoundTrip() throws Exception {
		byte[] png = Images.png(solid(10, 10, 0xFF00FF00, BufferedImage.TYPE_INT_RGB));
		assertEquals(0xFF00FF00, ImageIO.read(new ByteArrayInputStream(png)).getRGB(5, 5));
	}

	@Test
	void fitScalesDownOnly() {
		BufferedImage big = solid(1920, 1080, 0xFF000000, BufferedImage.TYPE_INT_RGB);
		BufferedImage fitted = Images.fit(big, 480, 270);
		assertEquals(480, fitted.getWidth());
		assertEquals(270, fitted.getHeight());
		BufferedImage small = solid(100, 50, 0xFF000000, BufferedImage.TYPE_INT_RGB);
		assertTrue(Images.fit(small, 480, 270) == small);
	}
}
