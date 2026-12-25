package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeometryTest {
	@Test
	void boxNormalisesCornersAndCountsVolume() {
		Box box = Box.of(5, 70, -2, 1, 64, 3);
		assertEquals(new Box(1, 64, -2, 5, 70, 3), box);
		assertEquals(5L * 7 * 6, box.volume());
		assertTrue(box.contains(1, 64, -2));
		assertFalse(box.contains(0, 64, -2));
	}

	@Test
	void boxIntersection() {
		Box a = new Box(0, 0, 0, 10, 10, 10);
		assertEquals(new Box(5, 5, 5, 10, 10, 10), a.intersect(new Box(5, 5, 5, 20, 20, 20)));
		assertNull(a.intersect(new Box(11, 0, 0, 12, 1, 1)));
	}

	@Test
	void splitCoversEveryPositionOnce() {
		Box box = new Box(-3, 60, 4, 9, 75, 20);
		for (long max : new long[]{1, 7, 100, 16 * 17, 5000, 1_000_000}) {
			List<Box> parts = box.split(max);
			Set<Long> seen = new HashSet<>();
			for (Box part : parts) {
				assertTrue(part.volume() <= max, "part too large for " + max);
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int y = part.minY(); y <= part.maxY(); y++) {
						for (int z = part.minZ(); z <= part.maxZ(); z++) {
							assertTrue(box.contains(x, y, z));
							assertTrue(seen.add(((long) x << 40) ^ ((long) y << 20) ^ z), "duplicate position");
						}
					}
				}
			}
			assertEquals(box.volume(), seen.size());
		}
	}

	private static int count(Shape shape, FillMode mode) {
		int n = 0;
		Box b = shape.bounds();
		for (int x = b.minX(); x <= b.maxX(); x++) {
			for (int y = b.minY(); y <= b.maxY(); y++) {
				for (int z = b.minZ(); z <= b.maxZ(); z++) {
					if (shape.contains(x, y, z) && mode.covers(shape, x, y, z)) {
						n++;
					}
				}
			}
		}
		return n;
	}

	@Test
	void sphereAndCylinder() {
		assertEquals(1, count(Shape.sphere(0, 0, 0, 0), FillMode.ALL));
		assertEquals(7, count(Shape.sphere(0, 0, 0, 1), FillMode.ALL));
		// Radius 2 ball: 33 positions within distance 2 of the center.
		assertEquals(33, count(Shape.sphere(5, 5, 5, 2), FillMode.ALL));
		Shape cylinder = Shape.cylinder(0, 64, 0, 1, 4);
		assertEquals(5 * 4, count(cylinder, FillMode.ALL));
		assertEquals(64, cylinder.bounds().minY());
		assertEquals(67, cylinder.bounds().maxY());
	}

	@Test
	void fillModesOnABox() {
		Shape box = Shape.box(new Box(0, 0, 0, 4, 3, 4)); // 5 x 4 x 5
		assertEquals(100, count(box, FillMode.ALL));
		assertEquals(25, count(box, FillMode.TOP));
		assertEquals(25, count(box, FillMode.BOTTOM));
		assertEquals(16 * 4, count(box, FillMode.WALLS));
		assertEquals(3 * 2 * 3, count(box, FillMode.INSIDE));
		assertEquals(100 - 18, count(box, FillMode.OUTLINE));
		assertEquals(FillMode.OUTLINE, FillMode.parse("Outline"));
		assertThrows(InvalidSpecException.class, () -> FillMode.parse("hollow"));
	}

	@Test
	void hollowSphereHasNoInterior() {
		Shape sphere = Shape.sphere(0, 0, 0, 5);
		assertEquals(count(sphere, FillMode.ALL), count(sphere, FillMode.OUTLINE) + count(sphere, FillMode.INSIDE));
		assertFalse(FillMode.OUTLINE.covers(sphere, 0, 0, 0));
	}

	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	@Test
	void targetParsing() {
		TargetSpec box = TargetSpec.parse(json("{\"box\":{\"min\":[0,64,0],\"max\":{\"x\":3,\"y\":60,\"z\":2}}}"), TargetSpec.BASIC);
		assertEquals(new Box(0, 60, 0, 3, 64, 2), ((TargetSpec.BoxTarget) box).box());
		TargetSpec sphere = TargetSpec.parse(json("{\"sphere\":{\"center\":[1,2,3],\"radius\":4.5}}"), TargetSpec.BASIC);
		assertEquals("sphere r=4.5", sphere.resolve(null).describe());
		TargetSpec cylinder = TargetSpec.parse(json("{\"cylinder\":{\"center\":[1,2,3],\"radius\":2,\"height\":5}}"), TargetSpec.BASIC);
		assertEquals(5, cylinder.resolve(null).bounds().sizeY());
		assertInstanceOf(TargetSpec.SelectionTarget.class, TargetSpec.parse(json("{\"selection\":true}"), TargetSpec.BASIC));
	}

	@Test
	void targetErrorsAreHelpful() {
		InvalidSpecException none = assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(json("{}"), TargetSpec.BASIC));
		assertTrue(none.getMessage().contains("exactly one"));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(json(
				"{\"box\":{\"min\":[0,0,0],\"max\":[1,1,1]},\"selection\":true}"), TargetSpec.BASIC));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(json("{\"box\":{\"min\":[0.5,0,0],\"max\":[1,1,1]}}"), TargetSpec.BASIC));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(json("{\"selection\":false}"), TargetSpec.BASIC));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(json("{\"sphere\":{\"center\":[0,0,0],\"radius\":-1}}"), TargetSpec.BASIC));
		InvalidSpecException stroke = assertThrows(InvalidSpecException.class,
				() -> TargetSpec.parse(json("{\"stroke\":{}}"), TargetSpec.BASIC));
		assertTrue(stroke.getMessage().contains("does not accept"));
	}
}
