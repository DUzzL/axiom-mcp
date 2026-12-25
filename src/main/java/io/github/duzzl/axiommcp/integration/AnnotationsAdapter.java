package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.axiom.AxiomClient;
import com.moulberry.axiom.annotations.AnnotationHistoryElement;
import com.moulberry.axiom.annotations.AnnotationUpdateAction;
import com.moulberry.axiom.annotations.data.AnnotationData;
import com.moulberry.axiom.annotations.data.BoxOutlineAnnotationData;
import com.moulberry.axiom.annotations.data.LinesOutlineAnnotationData;
import com.moulberry.axiom.annotations.data.TextAnnotationData;
import com.moulberry.axiom.render.annotations.Annotation;
import com.moulberry.axiom.render.annotations.Annotations;
import com.moulberry.axiom.restrictions.AxiomPermission;
import io.github.duzzl.axiommcp.geometry.RotationSpec;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.ColourMath;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Headless bridge to Axiom's public 3D {@link Annotations} API (called directly, with a
 * polyline rasterization helper) for {@code annotate} and {@code clear_annotations}.
 */
public final class AnnotationsAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(15);
	private static final Duration SYNC_TIMEOUT = Duration.ofSeconds(5);
	public static final int MAX_LINE_BLOCKS = 100_000;

	private AnnotationsAdapter() {
	}

	public record CreateResult(UUID uuid, String kind, int totalAnnotations, boolean synced, List<String> warnings) {
		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("uuid", uuid.toString());
			json.addProperty("kind", kind);
			json.addProperty("total_annotations", totalAnnotations);
			if (!synced) {
				json.addProperty("synced", false);
			}
			if (!warnings.isEmpty()) {
				JsonArray w = new JsonArray();
				warnings.forEach(w::add);
				json.add("warnings", w);
			}
			return json;
		}
	}

	public record ClearResult(int removedCount, int remainingCount, List<UUID> notFound, List<String> warnings) {
		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("removed_count", removedCount);
			json.addProperty("remaining_annotations", remainingCount);
			if (!notFound.isEmpty()) {
				JsonArray nf = new JsonArray();
				notFound.forEach(u -> nf.add(u.toString()));
				json.add("not_found", nf);
			}
			if (!warnings.isEmpty()) {
				JsonArray w = new JsonArray();
				warnings.forEach(w::add);
				json.add("warnings", w);
			}
			return json;
		}
	}

	public static CreateResult createText(String text, float x, float y, float z, RotationSpec rotation,
										  Direction direction, float fallbackYaw, float scale,
										  int billboardMode, int rgb, boolean shadow) throws Exception {
		Quaternionf quat = rotation == null || rotation.isIdentity()
				? new Quaternionf()
				: new Quaternionf(rotation.x(), rotation.y(), rotation.z(), rotation.w());
		TextAnnotationData data = new TextAnnotationData(
				text,
				new Vector3f(x, y, z),
				quat,
				direction,
				fallbackYaw,
				scale,
				billboardMode,
				0xFF000000 | (rgb & 0xFFFFFF),
				shadow);
		return create("text", data);
	}

	public static CreateResult createBox(Box box, int rgb) throws Exception {
		// A box annotation is only two corners of data (an outline), so its volume needs no limit; the coordinates are
		// bounded by the point parser.
		BoxOutlineAnnotationData data = new BoxOutlineAnnotationData(
				box.minX(), box.minY(), box.minZ(),
				box.maxX(), box.maxY(), box.maxZ(),
				0xFF000000 | (rgb & 0xFFFFFF));
		return create("box", data);
	}

	public static CreateResult createLine(List<int[]> vertices, int rgb) throws Exception {
		if (vertices.size() < 2) {
			throw new InvalidSpecException("Line annotation needs at least 2 points.");
		}
		long[] positions = rasterizePolyline(vertices);
		LinesOutlineAnnotationData data = new LinesOutlineAnnotationData(positions, 0xFF000000 | (rgb & 0xFFFFFF));
		return create("line", data);
	}

	private static CreateResult create(String kind, AnnotationData data) throws Exception {
		UUID uuid = ClientThread.call(() -> {
			AxiomBridge.requireReadyNow();
			if (!AxiomClient.hasPermission(AxiomPermission.ANNOTATION_CREATE)) {
				throw new InvalidSpecException("Axiom has not granted annotation permission (axiom.annotation.create) in this world.");
			}
			return Annotations.pushCreateAnnotation(data);
		}, CLIENT_TIMEOUT);

		boolean synced = awaitPresence(uuid, true);
		int total = ClientThread.call(Annotations::totalCount, CLIENT_TIMEOUT);
		List<String> warnings = new ArrayList<>();
		if (!synced) {
			warnings.add("Annotation was sent to the server, but did not appear in the client cache within "
					+ SYNC_TIMEOUT.toSeconds() + " s.");
		}
		return new CreateResult(uuid, kind, total, synced, warnings);
	}

	/**
	 * Clears either specific annotation UUIDs (when {@code uuids} is non-empty) or all annotations (when null/empty).
	 */
	public static ClearResult clear(List<UUID> uuids) throws Exception {
		record Plan(int requestedRemoved, List<UUID> deletedUuids, List<UUID> notFound, boolean clearedAll) {
		}
		Plan plan = ClientThread.call(() -> {
			AxiomBridge.requireReadyNow();
			if (uuids == null || uuids.isEmpty()) {
				int existing = Annotations.totalCount();
				if (existing == 0) {
					return new Plan(0, List.of(), List.of(), true);
				}
				List<AnnotationUpdateAction> undo = new ArrayList<>(existing);
				List<UUID> allIds = new ArrayList<>(existing);
				for (Map.Entry<UUID, Annotation> entry : Annotations.allAnnotations()) {
					undo.add(new AnnotationUpdateAction.CreateAnnotation(entry.getKey(), entry.getValue().getData()));
					allIds.add(entry.getKey());
				}
				if (AxiomClient.hasPermission(AxiomPermission.ANNOTATION_CLEARALL)) {
					Annotations.push(new AnnotationHistoryElement(
							undo, List.of(new AnnotationUpdateAction.ClearAllAnnotations())));
				} else if (AxiomClient.hasPermission(AxiomPermission.ANNOTATION_CREATE)) {
					List<AnnotationUpdateAction> redo = new ArrayList<>(allIds.size());
					for (UUID id : allIds) {
						redo.add(new AnnotationUpdateAction.DeleteAnnotation(id));
					}
					Annotations.push(new AnnotationHistoryElement(undo, redo));
				} else {
					throw new InvalidSpecException("Axiom has not granted annotation clear permission in this world.");
				}
				return new Plan(existing, allIds, List.of(), true);
			}

			if (!AxiomClient.hasPermission(AxiomPermission.ANNOTATION_CREATE)) {
				throw new InvalidSpecException("Axiom has not granted annotation permission (axiom.annotation.create) in this world.");
			}
			List<AnnotationUpdateAction> undo = new ArrayList<>();
			List<AnnotationUpdateAction> redo = new ArrayList<>();
			List<UUID> deleted = new ArrayList<>();
			List<UUID> missing = new ArrayList<>();
			for (UUID id : uuids) {
				AnnotationData existing = Annotations.getData(id);
				if (existing == null) {
					missing.add(id);
				} else {
					undo.add(new AnnotationUpdateAction.CreateAnnotation(id, existing));
					redo.add(new AnnotationUpdateAction.DeleteAnnotation(id));
					deleted.add(id);
				}
			}
			if (!redo.isEmpty()) {
				Annotations.push(new AnnotationHistoryElement(undo, redo));
			}
			return new Plan(deleted.size(), deleted, missing, false);
		}, CLIENT_TIMEOUT);

		List<String> warnings = new ArrayList<>();
		if (plan.clearedAll() && plan.requestedRemoved() > 0) {
			if (!awaitTotalZero()) {
				warnings.add("Clear-all annotation request did not empty the client cache within "
						+ SYNC_TIMEOUT.toSeconds() + " s.");
			}
		} else {
			for (UUID id : plan.deletedUuids()) {
				if (!awaitPresence(id, false)) {
					warnings.add("Annotation " + id + " was still present in the client cache after "
							+ SYNC_TIMEOUT.toSeconds() + " s.");
				}
			}
		}
		int remaining = ClientThread.call(Annotations::totalCount, CLIENT_TIMEOUT);
		return new ClearResult(plan.requestedRemoved(), remaining, plan.notFound(), warnings);
	}

	private static boolean awaitPresence(UUID uuid, boolean shouldExist) throws Exception {
		long deadline = System.nanoTime() + SYNC_TIMEOUT.toNanos();
		while (true) {
			boolean exists = ClientThread.call(() -> Annotations.getData(uuid) != null, CLIENT_TIMEOUT);
			if (exists == shouldExist) {
				return true;
			}
			if (System.nanoTime() >= deadline) {
				return false;
			}
			Thread.sleep(25);
		}
	}

	private static boolean awaitTotalZero() throws Exception {
		long deadline = System.nanoTime() + SYNC_TIMEOUT.toNanos();
		while (true) {
			int count = ClientThread.call(Annotations::totalCount, CLIENT_TIMEOUT);
			if (count == 0) {
				return true;
			}
			if (System.nanoTime() >= deadline) {
				return false;
			}
			Thread.sleep(25);
		}
	}

	/** Rasterizes block-step segments along {@code vertices} into deduplicated packed {@link BlockPos} longs. */
	public static long[] rasterizePolyline(List<int[]> vertices) {
		LongOpenHashSet seen = new LongOpenHashSet();
		LongArrayList ordered = new LongArrayList();
		for (int i = 0; i < vertices.size() - 1; i++) {
			int[] a = vertices.get(i);
			int[] b = vertices.get(i + 1);
			int dx = b[0] - a[0];
			int dy = b[1] - a[1];
			int dz = b[2] - a[2];
			int steps = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
			if (steps == 0) {
				addBlock(seen, ordered, a[0], a[1], a[2]);
				continue;
			}
			for (int s = 0; s <= steps; s++) {
				int x = (int) Math.round(a[0] + (double) dx * s / steps);
				int y = (int) Math.round(a[1] + (double) dy * s / steps);
				int z = (int) Math.round(a[2] + (double) dz * s / steps);
				addBlock(seen, ordered, x, y, z);
			}
		}
		return ordered.toLongArray();
	}

	private static void addBlock(LongOpenHashSet seen, LongArrayList ordered, int x, int y, int z) {
		long packed = BlockPos.asLong(x, y, z);
		if (seen.add(packed)) {
			if (ordered.size() >= MAX_LINE_BLOCKS) {
				throw new InvalidSpecException("Line annotation exceeds maximum of " + MAX_LINE_BLOCKS + " blocks.");
			}
			ordered.add(packed);
		}
	}

	public static int parseBillboardMode(String raw) {
		if (raw == null || raw.isBlank()) {
			return 3; // center
		}
		return switch (raw.trim().toLowerCase(Locale.ROOT)) {
			case "fixed" -> 0;
			case "horizontal" -> 1;
			case "vertical" -> 2;
			case "center" -> 3;
			default -> throw new InvalidSpecException("Unknown billboard '" + raw + "'; expected fixed, horizontal, vertical, or center.");
		};
	}

	public static Direction parseDirection(String raw) {
		if (raw == null || raw.isBlank()) {
			return Direction.UP;
		}
		return switch (raw.trim().toLowerCase(Locale.ROOT)) {
			case "north" -> Direction.NORTH;
			case "south" -> Direction.SOUTH;
			case "east" -> Direction.EAST;
			case "west" -> Direction.WEST;
			case "up" -> Direction.UP;
			case "down" -> Direction.DOWN;
			default -> throw new InvalidSpecException("Unknown facing '" + raw + "'; expected north, south, east, west, up, or down.");
		};
	}

	public static int parseColor(String raw, int fallbackRgb) {
		if (raw == null || raw.isBlank()) {
			return fallbackRgb;
		}
		return ColourMath.parseHex(raw);
	}
}
