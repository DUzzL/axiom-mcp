package io.github.duzzl.axiommcp.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainMathTest {
	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	@Test
	void brushSpecParsesAllShapesAndDefaults() {
		BrushSpec sphere = BrushSpec.parse(json("{\"radius\":6}"));
		assertEquals(BrushSpec.ShapeKind.SPHERE, sphere.shape());
		assertEquals(6, sphere.radius());
		assertEquals(6, sphere.height());
		assertEquals(6, sphere.maxExtentXZ());
		assertEquals(6, sphere.maxExtentY());

		BrushSpec capsule = BrushSpec.parse(json("{\"shape\":\"capsule\",\"radius\":3,\"height\":5}"));
		assertEquals(BrushSpec.ShapeKind.CAPSULE, capsule.shape());
		assertEquals(3, capsule.maxExtentXZ());
		assertEquals(8, capsule.maxExtentY());

		BrushSpec cone = BrushSpec.parse(json("{\"shape\":\"bicone\",\"radius\":4,\"height\":7,\"cone_rounding\":0.5,\"cone_direction\":\"up\"}"));
		assertEquals(BrushSpec.ShapeKind.BICONE, cone.shape());
		assertEquals(0.5f, cone.coneRounding(), 1e-6f);
		assertEquals(BrushSpec.ConeDirection.UP, cone.coneDirection());
		assertEquals(1, cone.coneDirection().code());

		// "cone" alias maps to bicone
		BrushSpec alias = BrushSpec.parse(json("{\"shape\":\"cone\",\"radius\":2}"));
		assertEquals(BrushSpec.ShapeKind.BICONE, alias.shape());

		for (String id : BrushSpec.ShapeKind.ids()) {
			BrushSpec parsed = BrushSpec.parse(json("{\"shape\":\"" + id + "\",\"radius\":3,\"height\":4}"));
			assertEquals(id, parsed.shape().id());
		}
	}

	@Test
	void brushSpecRejectsInvalidInput() {
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"shape\":\"pyramid\",\"radius\":3}")));
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"radius\":-1}")));
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"radius\":51}")));
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"radius\":2.5}")));
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"radius\":3,\"cone_rounding\":1.5}")));
		assertThrows(InvalidSpecException.class, () -> BrushSpec.parse(json("{\"radius\":3,\"cone_direction\":\"sideways\"}")));
	}

	@Test
	void strokeTargetParsesDabsAndPolylines() {
		TargetSpec dab = TargetSpec.parse(
				json("{\"stroke\":{\"points\":[[10,64,20]],\"brush\":{\"shape\":\"sphere\",\"radius\":4}}}"),
				TargetSpec.ALL);
		TargetSpec.StrokeTarget stroke = assertInstanceOf(TargetSpec.StrokeTarget.class, dab);
		assertEquals(1, stroke.points().size());
		assertArrayEquals(new int[]{10, 64, 20}, stroke.points().getFirst());
		assertEquals(new Box(6, 60, 16, 14, 68, 24), stroke.approxBounds());

		TargetSpec multi = TargetSpec.parse(
				json("{\"stroke\":{\"points\":[[0,64,0],[10,70,5]],\"brush\":{\"shape\":\"cylinder\",\"radius\":3,\"height\":6}}}"),
				TargetSpec.ALL);
		TargetSpec.StrokeTarget multiStroke = assertInstanceOf(TargetSpec.StrokeTarget.class, multi);
		assertEquals(new Box(-3, 58, -3, 13, 76, 8), multiStroke.approxBounds());
		assertTrue(multiStroke.describe().contains("2 pts"));
	}

	@Test
	void strokeTargetValidation() {
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(
				json("{\"stroke\":{\"points\":[],\"brush\":{\"radius\":3}}}"), TargetSpec.ALL));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(
				json("{\"stroke\":{\"points\":[[0,0,0]]}}"), TargetSpec.ALL));
		assertThrows(InvalidSpecException.class, () -> TargetSpec.parse(
				json("{\"stroke\":{\"points\":[[0,0,0]],\"brush\":{\"radius\":3}}}"), TargetSpec.BASIC));
	}

	@Test
	void falloffNamesParse() {
		for (TerrainMath.Falloff falloff : TerrainMath.Falloff.values()) {
			assertEquals(falloff, TerrainMath.Falloff.parse(falloff.id().toUpperCase()));
		}
		assertEquals(TerrainMath.Falloff.CIRCULAR, TerrainMath.Falloff.parse(null));
		assertThrows(InvalidSpecException.class, () -> TerrainMath.Falloff.parse("gaussian"));
	}

	@Test
	void bundledHeightmapResolutionAndSuggestions() {
		assertEquals(20, TerrainMath.BUNDLED_HEIGHTMAPS.size());
		for (String name : TerrainMath.BUNDLED_HEIGHTMAPS) {
			assertEquals("/default_heightmaps/" + name + ".png", TerrainMath.resolveBundledHeightmap(name));
		}
		assertEquals("/default_heightmaps/dunes/simple_50.png",
				TerrainMath.resolveBundledHeightmap("/default_heightmaps/dunes/simple_50.png"));
		InvalidSpecException bad = assertThrows(InvalidSpecException.class,
				() -> TerrainMath.resolveBundledHeightmap("realworld/materhorn"));
		assertTrue(bad.getMessage().contains("matterhorn"));
		assertThrows(InvalidSpecException.class, () -> TerrainMath.resolveBundledHeightmap("../secret"));
	}

	@Test
	void horizontalPolylineStepping() {
		List<int[]> hSteps = TerrainMath.stepHorizontalPolyline(List.of(new int[]{0, 64, 0}, new int[]{0, 70, 6}), 2.0);
		assertArrayEquals(new int[]{0, 64, 0}, hSteps.getFirst());
		assertArrayEquals(new int[]{0, 70, 6}, hSteps.getLast());
		assertEquals(4, hSteps.size());
	}
}
