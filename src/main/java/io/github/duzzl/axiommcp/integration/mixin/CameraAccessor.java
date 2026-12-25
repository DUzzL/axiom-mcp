package io.github.duzzl.axiommcp.integration.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@link Camera}'s interpolated eye-height and FOV-modifier fields so {@code screenshot} can snap them
 * to a client-only camera entity without vertical drift and restore the exact previous values afterwards.
 */
@Mixin(Camera.class)
public interface CameraAccessor {
	@Accessor("eyeHeight")
	float axiommcp$getEyeHeight();

	@Accessor("eyeHeight")
	void axiommcp$setEyeHeight(float value);

	@Accessor("eyeHeightOld")
	float axiommcp$getEyeHeightOld();

	@Accessor("eyeHeightOld")
	void axiommcp$setEyeHeightOld(float value);

	@Accessor("fovModifier")
	float axiommcp$getFovModifier();

	@Accessor("fovModifier")
	void axiommcp$setFovModifier(float value);

	@Accessor("oldFovModifier")
	float axiommcp$getOldFovModifier();

	@Accessor("oldFovModifier")
	void axiommcp$setOldFovModifier(float value);
}
