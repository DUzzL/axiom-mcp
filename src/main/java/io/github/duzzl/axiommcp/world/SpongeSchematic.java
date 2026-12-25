package io.github.duzzl.axiommcp.world;

import java.util.Arrays;

/** Pure helpers for the Sponge schematic format (version 2). */
public final class SpongeSchematic {
	/** Width, height and length are stored as unsigned shorts. */
	public static final int MAX_DIMENSION = 65_535;

	private SpongeSchematic() {
	}

	public static void checkSize(int width, int height, int length) {
		if (width > MAX_DIMENSION || height > MAX_DIMENSION || length > MAX_DIMENSION) {
			throw new InvalidSpecException("A .schem file cannot be larger than " + MAX_DIMENSION + " blocks in any direction.");
		}
	}

	/** Blocks a file will decode to: the schematic's own box, or the litematic regions' volume when given (>= 0). */
	public static long estimateBlocks(int width, int height, int length, long litematicVolume) {
		if (litematicVolume >= 0) {
			return litematicVolume;
		}
		return (long) Math.max(0, width) * Math.max(0, height) * Math.max(0, length);
	}

	/**
	 * Blocks the regions of a litematic file decode to: the sum of |x| * |y| * |z| over the region sizes (Litematica
	 * stores negative sizes for regions that grow the other way), with saturating arithmetic so a crafted size cannot wrap
	 * the total to a small or negative number. A size of {@code Integer.MIN_VALUE} has no absolute
	 * value and gives {@code Long.MAX_VALUE}.
	 */
	public static long litematicVolume(Iterable<int[]> sizes) {
		long total = 0;
		for (int[] size : sizes) {
			long volume = 1;
			for (int i = 0; i < 3; i++) {
				int side = size.length > i ? size[i] : 0;
				if (side == Integer.MIN_VALUE) {
					return Long.MAX_VALUE;
				}
				volume = Box.saturatedProduct(volume, Math.abs((long) side));
			}
			total = Box.saturatedSum(total, volume);
		}
		return total;
	}

	/** Variable-length integers as used by the BlockData array: 7 bits per byte, high bit = more follows. */
	public static final class VarIntWriter {
		private byte[] bytes;
		private int size;

		public VarIntWriter(int expectedValues) {
			bytes = new byte[Math.max(16, Math.min(expectedValues, 1 << 20))];
		}

		public void write(int value) {
			int remaining = value;
			while ((remaining & ~0x7F) != 0) {
				put((byte) ((remaining & 0x7F) | 0x80));
				remaining >>>= 7;
			}
			put((byte) remaining);
		}

		private void put(byte value) {
			if (size == bytes.length) {
				bytes = Arrays.copyOf(bytes, (int) Math.min(Integer.MAX_VALUE - 8, bytes.length * 2L));
			}
			bytes[size++] = value;
		}

		public byte[] toByteArray() {
			return Arrays.copyOf(bytes, size);
		}
	}

	/** Reads the values back (for tests and validation). */
	public static int[] readVarInts(byte[] data, int count) {
		int[] values = new int[count];
		int position = 0;
		for (int i = 0; i < count; i++) {
			int value = 0;
			int shift = 0;
			while (true) {
				byte b = data[position++];
				value |= (b & 0x7F) << shift;
				if ((b & 0x80) == 0) {
					break;
				}
				shift += 7;
			}
			values[i] = value;
		}
		return values;
	}
}
