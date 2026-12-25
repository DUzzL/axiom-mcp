package io.github.duzzl.axiommcp.geometry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.duzzl.axiommcp.world.InvalidSpecException;

/**
 * A 3D rotation as a unit quaternion (x, y, z, w). Parsed from either Euler angles {@code {yaw, pitch, roll}} in
 * degrees (applied roll → pitch → yaw, matching Axiom's {@code rotateYXZ(yaw, pitch, roll)}) or an explicit quaternion
 * {@code {x, y, z, w}}.
 */
public record RotationSpec(float x, float y, float z, float w) {
	public static final RotationSpec IDENTITY = new RotationSpec(0f, 0f, 0f, 1f);

	public boolean isIdentity() {
		return x == 0f && y == 0f && z == 0f && Math.abs(w) == 1f;
	}

	/**
	 * Builds a unit quaternion from Euler angles in degrees, applied in intrinsic YXZ order (roll around Z, then pitch
	 * around X, then yaw around Y), matching JOML's {@code Quaternionf.rotateYXZ(yawRad, pitchRad, rollRad)}.
	 */
	public static RotationSpec fromEulerDegrees(double yawDeg, double pitchDeg, double rollDeg) {
		if (!Double.isFinite(yawDeg) || !Double.isFinite(pitchDeg) || !Double.isFinite(rollDeg)) {
			throw new InvalidSpecException("rotation angles must be finite numbers");
		}
		if (yawDeg == 0.0 && pitchDeg == 0.0 && rollDeg == 0.0) {
			return IDENTITY;
		}
		double halfYaw = Math.toRadians(yawDeg) * 0.5;
		double halfPitch = Math.toRadians(pitchDeg) * 0.5;
		double halfRoll = Math.toRadians(rollDeg) * 0.5;
		double sy = Math.sin(halfYaw), cy = Math.cos(halfYaw);
		double sx = Math.sin(halfPitch), cx = Math.cos(halfPitch);
		double sz = Math.sin(halfRoll), cz = Math.cos(halfRoll);
		double qx = cy * sx * cz + sy * cx * sz;
		double qy = sy * cx * cz - cy * sx * sz;
		double qz = cy * cx * sz - sy * sx * cz;
		double qw = cy * cx * cz + sy * sx * sz;
		return normalize(qx, qy, qz, qw);
	}

	public static RotationSpec fromQuaternion(double x, double y, double z, double w) {
		if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Double.isFinite(w)) {
			throw new InvalidSpecException("rotation quaternion components must be finite numbers");
		}
		return normalize(x, y, z, w);
	}

	private static RotationSpec normalize(double x, double y, double z, double w) {
		double len = Math.sqrt(x * x + y * y + z * z + w * w);
		if (!(len > 1e-9)) {
			throw new InvalidSpecException("rotation quaternion cannot have zero length");
		}
		return new RotationSpec((float) (x / len), (float) (y / len), (float) (z / len), (float) (w / len));
	}

	/** Parses a rotation JSON object, or returns {@link #IDENTITY} when null/empty. */
	public static RotationSpec parse(JsonObject json) {
		if (json == null || json.isEmpty()) {
			return IDENTITY;
		}
		boolean hasQuat = hasNumber(json, "x") || hasNumber(json, "y") || hasNumber(json, "z") || hasNumber(json, "w");
		boolean hasEuler = hasNumber(json, "yaw") || hasNumber(json, "pitch") || hasNumber(json, "roll");
		if (hasQuat && hasEuler) {
			throw new InvalidSpecException("rotation must specify either {yaw, pitch, roll} or quaternion {x, y, z, w}, not both");
		}
		if (hasQuat) {
			if (!hasNumber(json, "x") || !hasNumber(json, "y") || !hasNumber(json, "z") || !hasNumber(json, "w")) {
				throw new InvalidSpecException("quaternion rotation requires all four fields: x, y, z, w");
			}
			return fromQuaternion(num(json, "x"), num(json, "y"), num(json, "z"), num(json, "w"));
		}
		return fromEulerDegrees(optNum(json, "yaw"), optNum(json, "pitch"), optNum(json, "roll"));
	}

	private static boolean hasNumber(JsonObject json, String key) {
		JsonElement el = json.get(key);
		return el != null && !el.isJsonNull();
	}

	private static double num(JsonObject json, String key) {
		JsonElement el = json.get(key);
		if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
			throw new InvalidSpecException("rotation." + key + " must be a number");
		}
		return el.getAsDouble();
	}

	private static double optNum(JsonObject json, String key) {
		return hasNumber(json, key) ? num(json, key) : 0.0;
	}
}
