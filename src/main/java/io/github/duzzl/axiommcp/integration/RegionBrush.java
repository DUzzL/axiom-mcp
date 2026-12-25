package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.utils.Box;

/**
 * An Axiom {@link BrushShape} whose footprint is a model's region target (box, sphere, cylinder or selection), placed
 * relative to an anchor point. A tool given this brush and a single dab at the anchor works on exactly the target's
 * positions. The distance reported to Axiom is the target's normalised distance field (0 at the centre, 1 at the
 * boundary), which is the scale Axiom's own brush shapes use.
 */
public final class RegionBrush implements BrushShape {
	private final TerrainCommon.TargetVoxels voxels;
	private final int anchorX;
	private final int anchorY;
	private final int anchorZ;
	private final Box bounds;

	private RegionBrush(TerrainCommon.TargetVoxels voxels, int[] anchor) {
		this.voxels = voxels;
		this.anchorX = anchor[0];
		this.anchorY = anchor[1];
		this.anchorZ = anchor[2];
		io.github.duzzl.axiommcp.world.Box b = voxels.bounds();
		this.bounds = new Box(b.minX() - anchorX, b.minY() - anchorY, b.minZ() - anchorZ,
				b.maxX() - anchorX, b.maxY() - anchorY, b.maxZ() - anchorZ);
	}

	/** A brush covering exactly {@code voxels}, anchored at the centre of their bounds. */
	public static RegionBrush of(TerrainCommon.TargetVoxels voxels) {
		return new RegionBrush(voxels, anchor(voxels));
	}

	/** The dab position at which this brush covers the target. */
	public static int[] anchor(TerrainCommon.TargetVoxels voxels) {
		io.github.duzzl.axiommcp.world.Box b = voxels.bounds();
		return new int[]{Math.floorDiv(b.minX() + b.maxX(), 2), Math.floorDiv(b.minY() + b.maxY(), 2),
				Math.floorDiv(b.minZ() + b.maxZ(), 2)};
	}

	/**
	 * A box brush around the target, grown by {@code extra} blocks on every side and anchored like {@link #of}. Tools
	 * use the grown brush only to gather context around the edited positions (a superset is always correct there).
	 */
	public static BrushShape grown(TerrainCommon.TargetVoxels voxels, int extra) {
		int[] a = anchor(voxels);
		io.github.duzzl.axiommcp.world.Box b = voxels.bounds();
		Box box = new Box(b.minX() - extra - a[0], b.minY() - extra - a[1], b.minZ() - extra - a[2],
				b.maxX() + extra - a[0], b.maxY() + extra - a[1], b.maxZ() + extra - a[2]);
		return new BrushShape() {
			@Override
			public boolean isInsideShape(int x, int y, int z) {
				return x >= box.pos1().getX() && x <= box.pos2().getX() && y >= box.pos1().getY()
						&& y <= box.pos2().getY() && z >= box.pos1().getZ() && z <= box.pos2().getZ();
			}

			@Override
			public float sdfSq(int x, int y, int z) {
				return 0.0f;
			}

			@Override
			public Box boundingBox() {
				return box;
			}
		};
	}

	@Override
	public boolean isInsideShape(int x, int y, int z) {
		return voxels.positions().contains(x + anchorX, y + anchorY, z + anchorZ);
	}

	@Override
	public float sdfSq(int x, int y, int z) {
		float d = voxels.sdf(x + anchorX, y + anchorY, z + anchorZ);
		return d * d;
	}

	@Override
	public Box boundingBox() {
		return bounds;
	}
}
