package io.github.duzzl.axiommcp.geometry;

import io.github.duzzl.axiommcp.world.InvalidSpecException;

import java.util.Arrays;
import java.util.Locale;

/**
 * Axiom's 18 built-in geometric shapes: 13 3D solids (category 0) and 5 2D planes/curves (category 1).
 * Provides name lookup and conservative pre-rasterization volume estimation to protect against oversized edits.
 */
public enum ShapeKind {
	// 13 solids (ShapeCalculation.shapeCategory == 0)
	SPHERE("sphere", 0, 0),
	CUBOID("cuboid", 0, 1),
	OCTAHEDRON("octahedron", 0, 2),
	CYLINDER("cylinder", 0, 3),
	SUPERSPHERE("supersphere", 0, 4),
	SUPERCYLINDER("supercylinder", 0, 5),
	CAPSULE("capsule", 0, 6),
	TUBE("tube", 0, 7),
	CONE("cone", 0, 8),
	PYRAMID("pyramid", 0, 9),
	TORUS("torus", 0, 10),
	DODECAHEDRON("dodecahedron", 0, 11),
	ICOSAHEDRON("icosahedron", 0, 12),

	// 5 planes (ShapeCalculation.shapeCategory == 1)
	DISK("disk", 1, 0),
	PLANE("plane", 1, 1),
	POLYGON("polygon", 1, 2),
	SUPERELLIPSE("superellipse", 1, 3),
	SPIRAL("spiral", 1, 4);

	public static final double MAX_DIMENSION = 512.0;

	public final String id;
	public final int category;
	public final int type;

	ShapeKind(String id, int category, int type) {
		this.id = id;
		this.category = category;
		this.type = type;
	}

	public boolean isPlane() {
		return category == 1;
	}

	public boolean isSolid() {
		return category == 0;
	}

	public static String[] allIds() {
		return Arrays.stream(values()).map(s -> s.id).toArray(String[]::new);
	}

	public static ShapeKind parse(String raw) {
		if (raw == null || raw.isBlank()) {
			throw new InvalidSpecException("shape is required");
		}
		String key = raw.trim().toLowerCase(Locale.ROOT);
		for (ShapeKind kind : values()) {
			if (kind.id.equals(key)) {
				return kind;
			}
		}
		throw new InvalidSpecException("Unknown shape '" + raw + "'. Valid shapes: " + String.join(", ", allIds()) + ".");
	}

	/**
	 * Estimates both the output block count and the bounding-box rasterization work before invoking Axiom's
	 * rasterizer, so excessively large shapes can be refused immediately with a helpful hint.
	 */
	/** Metaball shapes read the level while rasterizing, on the client thread: keep that work bounded. */
	public static final long METABALL_MAX_WORK = 1_000_000L;

	public record VolumeEstimate(long estimatedBlocks, long rasterWorkVolume) {
	}

	public VolumeEstimate estimate(double sizeX, double sizeY, double sizeZ, double ringH, double ringV,
								   double thickness, boolean hollow, int metaballRange) {
		if (isPlane()) {
			double area = Math.ceil(sizeX) * Math.ceil(sizeZ);
			long blocks = hollow ? (long) Math.ceil(2.0 * (sizeX + sizeZ) + 4.0)
					: (this == SPIRAL ? (long) Math.ceil(area * 0.5) : (long) Math.ceil(area));
			return new VolumeEstimate(Math.max(1L, blocks), Math.max(1L, (long) Math.ceil(area)));
		}

		double bx = sizeX;
		double by = (this == TORUS) ? Math.max(1.0, ringV) : sizeY;
		double bz = sizeZ;
		if (this == TORUS) {
			bx = sizeX + ringH;
			bz = sizeZ + ringH;
		}
		double pad = metaballRange > 0 ? metaballRange * 2.0 : 0.0;
		double workX = Math.ceil(bx + pad * 2.0);
		double workY = Math.ceil(by + pad * 2.0);
		double workZ = Math.ceil(bz + pad * 2.0);
		long workVolume = safeMul(safeMul((long) workX, (long) workY), (long) workZ);

		double boxVol = bx * by * bz;
		double fillFactor = switch (this) {
			case CUBOID -> 1.0;
			case SPHERE, CAPSULE, DODECAHEDRON, ICOSAHEDRON -> Math.PI / 6.0;
			case SUPERSPHERE -> 0.85;
			case CYLINDER -> Math.PI / 4.0;
			case SUPERCYLINDER -> 0.9;
			case OCTAHEDRON -> 1.0 / 6.0;
			case CONE -> Math.PI / 12.0;
			case PYRAMID -> 1.0 / 3.0;
			case TUBE -> {
				double outer = Math.PI / 4.0 * sizeX * sizeZ;
				double innerX = Math.max(0.0, sizeX - 2.0 * thickness);
				double innerZ = Math.max(0.0, sizeZ - 2.0 * thickness);
				double inner = Math.PI / 4.0 * innerX * innerZ;
				yield boxVol > 0 ? Math.max(0.05, (outer - inner) * sizeY / boxVol) : 0.5;
			}
			case TORUS -> {
				double major = 0.5 * (sizeX + sizeZ);
				double ringArea = Math.PI * 0.25 * ringH * ringV;
				double vol = Math.PI * major * ringArea;
				yield boxVol > 0 ? Math.min(1.0, vol / boxVol) : 0.3;
			}
			default -> 1.0;
		};

		long estimated;
		if (hollow) {
			// Approximate surface area of the bounding ellipsoid/box (times ~1.5 for voxel thickness)
			double surface = 2.0 * (bx * by + by * bz + bx * bz);
			estimated = (long) Math.ceil(surface * 1.2);
		} else {
			estimated = (long) Math.ceil(boxVol * fillFactor);
		}
		if (metaballRange > 0) {
			// Metaball adds a blending skirt around the shape up to metaballRange*2
			estimated = safeAdd(estimated, (long) Math.ceil(2.0 * (bx * by + by * bz + bx * bz) * metaballRange));
		}
		return new VolumeEstimate(Math.max(1L, estimated), Math.max(1L, workVolume));
	}

	/** Checks the estimate against the configured edit limit and throws a clear error when too large. */
	public void checkLimits(double sizeX, double sizeY, double sizeZ, double ringH, double ringV,
							double thickness, boolean hollow, int metaballRange, int maxBlocksPerEdit) {
		VolumeEstimate est = estimate(sizeX, sizeY, sizeZ, ringH, ringV, thickness, hollow, metaballRange);
		// Allow a 20% slack on the rough estimate since exact voxel counts vary; EditEngine enforces the exact limit.
		long estimateCap = (long) (maxBlocksPerEdit * 1.25);
		if (est.estimatedBlocks() > estimateCap) {
			throw new InvalidSpecException("Estimated size of " + id + " (~" + est.estimatedBlocks() + " blocks) exceeds limits.maxBlocksPerEdit ("
					+ maxBlocksPerEdit + "). Make the shape smaller, enable hollow, or build it in parts.");
		}
		if (metaballRange > 0 && est.rasterWorkVolume() > METABALL_MAX_WORK) {
			throw new InvalidSpecException("With metaball_range the shape is computed on the game thread, so its padded bounding "
					+ "volume may hold at most " + METABALL_MAX_WORK + " voxels; this one has " + est.rasterWorkVolume()
					+ ". Reduce size or metaball_range.");
		}
		long maxWork = Math.max((long) maxBlocksPerEdit * 8L, 16_000_000L);
		if (est.rasterWorkVolume() > maxWork) {
			throw new InvalidSpecException("The bounding volume of " + id + " (" + est.rasterWorkVolume() + " voxels to scan) is too large "
					+ "for a single call (max " + maxWork + "). Reduce size or metaball_range, or split into smaller shapes.");
		}
	}

	private static long safeMul(long a, long b) {
		if (a <= 0 || b <= 0) {
			return 0;
		}
		if (a > Long.MAX_VALUE / b) {
			return Long.MAX_VALUE;
		}
		return a * b;
	}

	private static long safeAdd(long a, long b) {
		if (a > Long.MAX_VALUE - b) {
			return Long.MAX_VALUE;
		}
		return a + b;
	}
}
