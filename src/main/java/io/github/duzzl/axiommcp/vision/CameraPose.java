package io.github.duzzl.axiommcp.vision;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.world.InvalidSpecException;

/**
 * Pure camera pose specification for {@code screenshot}: world position, Minecraft yaw/pitch in degrees
 * (yaw 0 = south/+Z, 90 = west/-X, 180/-180 = north/-Z, -90 = east/+X; pitch -90 = up, 90 = down),
 * optional vertical FOV override (30..110), and optional short label for contact sheets.
 */
public record CameraPose(double x, double y, double z, float yaw, float pitch, Integer fov, String label) {
	public static final int MIN_FOV = 30;
	public static final int MAX_FOV = 110;

	/** Computes Minecraft camera yaw/pitch looking from {@code (fromX, fromY, fromZ)} to {@code (toX, toY, toZ)}. */
	public static float[] lookAngles(double fromX, double fromY, double fromZ, double toX, double toY, double toZ) {
		double dx = toX - fromX;
		double dy = toY - fromY;
		double dz = toZ - fromZ;
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		if (horizontal < 1e-9 && Math.abs(dy) < 1e-9) {
			throw new InvalidSpecException("look_at cannot be the same point as position");
		}
		float yaw = horizontal < 1e-9 ? 0f : (float) Math.toDegrees(Math.atan2(-dx, dz));
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
		return new float[]{round1(yaw), round1(Math.max(-90f, Math.min(90f, pitch)))};
	}

	/** Parses one pose object from JSON ({position, look_at | yaw+pitch, fov?, label?}). */
	public static CameraPose parse(JsonObject json, Integer defaultFov) {
		double[] pos = parseVec3(json.get("position"), "position");
		float yaw;
		float pitch;
		boolean hasLookAt = json.has("look_at") && !json.get("look_at").isJsonNull();
		boolean hasYaw = json.has("yaw") && !json.get("yaw").isJsonNull();
		boolean hasPitch = json.has("pitch") && !json.get("pitch").isJsonNull();
		if (hasLookAt && (hasYaw || hasPitch)) {
			throw new InvalidSpecException("Camera pose must specify either look_at or yaw/pitch, not both");
		}
		if (hasLookAt) {
			double[] target = parseVec3(json.get("look_at"), "look_at");
			float[] angles = lookAngles(pos[0], pos[1], pos[2], target[0], target[1], target[2]);
			yaw = angles[0];
			pitch = angles[1];
		} else if (hasYaw && hasPitch) {
			double rawYaw = json.get("yaw").getAsDouble();
			double rawPitch = json.get("pitch").getAsDouble();
			if (!Double.isFinite(rawYaw) || !Double.isFinite(rawPitch)) {
				throw new InvalidSpecException("Camera yaw and pitch must be finite numbers");
			}
			if (rawPitch < -90.0 || rawPitch > 90.0) {
				throw new InvalidSpecException("Camera pitch must be between -90 and 90 degrees");
			}
			yaw = round1(wrapDegrees((float) rawYaw));
			pitch = round1((float) rawPitch);
		} else {
			throw new InvalidSpecException("Camera pose needs look_at, or both yaw and pitch");
		}
		Integer fov = defaultFov;
		if (json.has("fov") && !json.get("fov").isJsonNull()) {
			int parsedFov = json.get("fov").getAsInt();
			if (parsedFov < MIN_FOV || parsedFov > MAX_FOV) {
				throw new InvalidSpecException("Camera fov must be between " + MIN_FOV + " and " + MAX_FOV);
			}
			fov = parsedFov;
		}
		String label = null;
		if (json.has("label") && !json.get("label").isJsonNull()) {
			String raw = json.get("label").getAsString().trim();
			if (!raw.isEmpty()) {
				label = raw.length() > 16 ? raw.substring(0, 16) : raw;
			}
		}
		return new CameraPose(pos[0], pos[1], pos[2], yaw, pitch, fov, label);
	}

	public JsonObject toJson() {
		JsonObject json = new JsonObject();
		JsonArray pos = new JsonArray();
		pos.add(round2(x));
		pos.add(round2(y));
		pos.add(round2(z));
		json.add("position", pos);
		json.addProperty("yaw", round1(yaw));
		json.addProperty("pitch", round1(pitch));
		if (fov != null) {
			json.addProperty("fov", fov);
		}
		if (label != null) {
			json.addProperty("label", label);
		}
		return json;
	}

	private static double[] parseVec3(JsonElement element, String name) {
		if (element == null || !element.isJsonArray()) {
			throw new InvalidSpecException(name + " must be a 3-number array [x, y, z]");
		}
		JsonArray arr = element.getAsJsonArray();
		if (arr.size() != 3) {
			throw new InvalidSpecException(name + " must have exactly 3 numbers [x, y, z]");
		}
		double x = arr.get(0).getAsDouble();
		double y = arr.get(1).getAsDouble();
		double z = arr.get(2).getAsDouble();
		if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
			throw new InvalidSpecException(name + " coordinates must be finite numbers");
		}
		return new double[]{x, y, z};
	}

	private static float wrapDegrees(float deg) {
		float wrapped = deg % 360f;
		if (wrapped >= 180f) {
			wrapped -= 360f;
		}
		if (wrapped < -180f) {
			wrapped += 360f;
		}
		return wrapped;
	}

	private static float round1(float v) {
		return Math.round(v * 10f) / 10f;
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}
}
