package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.mask.MaskManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Allows temporarily neutralising and restoring Axiom's global mask state without touching the user's UI settings.
 */
@Mixin(value = MaskManager.class, remap = false)
public interface MaskManagerAccessor {
	@Accessor("configuredMask")
	static MaskElement axiommcp$getConfiguredMask() {
		throw new AssertionError();
	}

	@Accessor("configuredMask")
	static void axiommcp$setConfiguredMask(MaskElement mask) {
		throw new AssertionError();
	}
}
