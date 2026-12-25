package io.github.duzzl.axiommcp.geometry;

import com.google.gson.JsonParser;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeometryPureTest {

	@Test
	void rotationEulerMatchesJomlRotateYXZ() {
		double[][] cases = {
				{0, 0, 0},
				{90, 0, 0},
				{0, 45, 0},
				{0, 0, 30},
				{35, -20, 60},
				{-145, 85, -170}
		};
		for (double[] angles : cases) {
			RotationSpec spec = RotationSpec.fromEulerDegrees(angles[0], angles[1], angles[2]);
			Quaternionf joml = new Quaternionf().rotateYXZ(
					(float) Math.toRadians(angles[0]),
					(float) Math.toRadians(angles[1]),
					(float) Math.toRadians(angles[2]));
			// q and -q represent the same rotation
			float dot = spec.x() * joml.x + spec.y() * joml.y + spec.z() * joml.z + spec.w() * joml.w;
			assertTrue(Math.abs(dot) > 0.99999f, "Mismatch for " + angles[0] + "," + angles[1] + "," + angles[2] + ": dot=" + dot);
		}
	}

	@Test
	void rotationParsing() {
		assertEquals(RotationSpec.IDENTITY, RotationSpec.parse(null));
		RotationSpec q = RotationSpec.parse(JsonParser.parseString("{\"x\":0,\"y\":2,\"z\":0,\"w\":2}").getAsJsonObject());
		assertEquals(0.70710677f, q.y(), 1e-5f);
		assertEquals(0.70710677f, q.w(), 1e-5f);

		assertThrows(InvalidSpecException.class, () ->
				RotationSpec.parse(JsonParser.parseString("{\"yaw\":10,\"x\":0,\"y\":0,\"z\":0,\"w\":1}").getAsJsonObject()));
		assertThrows(InvalidSpecException.class, () ->
				RotationSpec.parse(JsonParser.parseString("{\"x\":0,\"y\":0,\"z\":0}").getAsJsonObject()));
		assertThrows(InvalidSpecException.class, () ->
				RotationSpec.parse(JsonParser.parseString("{\"x\":0,\"y\":0,\"z\":0,\"w\":0}").getAsJsonObject()));
	}

	@Test
	void shapeKindsAndVolumeLimits() {
		assertEquals(18, ShapeKind.values().length);
		assertEquals(13, java.util.Arrays.stream(ShapeKind.values()).filter(ShapeKind::isSolid).count());
		assertEquals(5, java.util.Arrays.stream(ShapeKind.values()).filter(ShapeKind::isPlane).count());
		assertEquals(ShapeKind.DODECAHEDRON, ShapeKind.parse("dodecahedron"));
		assertEquals(ShapeKind.SPIRAL, ShapeKind.parse("SPIRAL"));
		assertThrows(InvalidSpecException.class, () -> ShapeKind.parse("prism"));

		// Sphere of diameter 20 -> ~4189 blocks
		ShapeKind.VolumeEstimate sphere20 = ShapeKind.SPHERE.estimate(20, 20, 20, 2, 2, 2, false, 0);
		assertTrue(sphere20.estimatedBlocks() > 3800 && sphere20.estimatedBlocks() < 4600, "est=" + sphere20);

		// Oversized solid cuboid (200^3 = 8M > 2M) is refused
		assertThrows(InvalidSpecException.class, () ->
				ShapeKind.CUBOID.checkLimits(200, 200, 200, 2, 2, 2, false, 0, 2_000_000));
		// Hollow 200^3 cuboid fits within 2M blocks AND 16M scan volume
		ShapeKind.CUBOID.checkLimits(200, 200, 200, 2, 2, 2, true, 0, 2_000_000);
		// Huge 500^3 hollow cuboid exceeds raster scan volume (125M > 16M)
		assertThrows(InvalidSpecException.class, () ->
				ShapeKind.CUBOID.checkLimits(500, 500, 500, 2, 2, 2, true, 0, 2_000_000));
		// Metaball shapes run on the game thread: the padded volume is capped (60 + 2*2*10 = 100 -> 1M voxels allowed)
		ShapeKind.SPHERE.checkLimits(60, 60, 60, 2, 2, 2, false, 10, 2_000_000);
		InvalidSpecException metaball = assertThrows(InvalidSpecException.class, () ->
				ShapeKind.SPHERE.checkLimits(61, 61, 61, 2, 2, 2, false, 10, 2_000_000));
		assertTrue(metaball.getMessage().contains("metaball_range"), metaball.getMessage());
	}

	@Test
	void pathEstimate() {
		List<int[]> pts = List.of(new int[]{0, 64, 0}, new int[]{10, 64, 0}, new int[]{10, 64, 10});
		long est1 = PathMath.estimateBlocks(pts, PathMath.Curve.DDA, PathMath.Profile.ROUND, false, 0, 2, 0, 0, false);
		long est2 = PathMath.estimateBlocks(pts, PathMath.Curve.DDA, PathMath.Profile.ROUND, false, 0, 2, 0, 0, true);
		assertTrue(est1 > 200 && est1 < 1000, "est1=" + est1);
		assertTrue(est2 >= est1 * 7, "stairs_and_slabs should scale estimate ~8x");
	}

	@Test
	void surfaceValidationAndArea() {
		List<List<int[]>> grid = List.of(
				List.of(new int[]{0, 64, 0}, new int[]{10, 64, 0}),
				List.of(new int[]{0, 64, 10}, new int[]{10, 64, 10})
		);
		Box box = SurfaceMath.validateGrid(grid);
		assertEquals(new Box(0, 64, 0, 10, 64, 10), box);
		long est = SurfaceMath.estimateGridBlocks(grid, 1);
		assertTrue(est >= 100 && est <= 200, "10x10 flat grid estimate=" + est);

		// Ragged grid rejected
		List<List<int[]>> ragged = List.of(
				List.of(new int[]{0, 0, 0}, new int[]{1, 0, 0}),
				List.of(new int[]{0, 0, 1})
		);
		assertThrows(InvalidSpecException.class, () -> SurfaceMath.validateGrid(ragged));
		assertThrows(InvalidSpecException.class, () -> SurfaceMath.validatePoints(List.of(new int[]{0, 0, 0}, new int[]{1, 0, 0})));
	}

	@Test
	void sliverTrianglesCountTheirLongestEdge() {
		int[] a = {0, 0, 0};
		int[] b = {1000, 0, 0};
		int[] c = {2000, 0, 0};
		assertEquals(0.0, SurfaceMath.triangleArea(a, b, c));
		assertEquals(2000.0, SurfaceMath.triangleBlocks(a, b, c), "three points on one line still rasterise to a line");
		assertTrue(SurfaceMath.estimatePointsBlocks(List.of(a, b, c), SurfaceMath.Mode.TRIANGLE_STRIP, new Box(0, 0, 0, 2000, 0, 0), 1) >= 2000);
		assertTrue(SurfaceMath.estimatePointsBlocks(List.of(a, b, c), SurfaceMath.Mode.TRIANGLE_FAN, new Box(0, 0, 0, 2000, 0, 0), 1) >= 2000);
		assertTrue(SurfaceMath.estimateGridBlocks(List.of(List.of(a, b), List.of(a, b)), 1) >= 2000);
	}

	@Test
	void longThinShapesAreRefusedByTheSectionsTheyTouch() {
		SurfaceMath.checkSections(SurfaceMath.lineSections(2048), "The line");
		SurfaceMath.checkSections(SurfaceMath.triangleSections(new int[]{0, 0, 0}, new int[]{1024, 0, 0}, new int[]{0, 0, 1024}), "The triangle");
		InvalidSpecException e = assertThrows(InvalidSpecException.class,
				() -> SurfaceMath.checkSections(SurfaceMath.lineSections(1_000_000), "The line"));
		assertTrue(e.getMessage().contains("chunk sections"), e.getMessage());
	}
}
