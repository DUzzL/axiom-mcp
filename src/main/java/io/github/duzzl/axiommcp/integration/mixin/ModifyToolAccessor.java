package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.tools.modify.ModifyTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Array-rotate settings of the modify tool (its loadSettings does not cover them). */
@Mixin(value = ModifyTool.class, remap = false)
public interface ModifyToolAccessor {
	@Accessor("rotationCount")
	int[] axiommcp$rotationCount();

	@Accessor("rotationType")
	int[] axiommcp$rotationType();

	@Accessor("rotationX")
	float[] axiommcp$rotationX();

	@Accessor("rotationY")
	float[] axiommcp$rotationY();

	@Accessor("rotationZ")
	float[] axiommcp$rotationZ();

	@Accessor("arrayRotateAddTranslation")
	void axiommcp$setArrayRotateAddTranslation(boolean add);

	@Accessor("arrayRotateTranslationX")
	int[] axiommcp$arrayRotateTranslationX();

	@Accessor("arrayRotateTranslationY")
	int[] axiommcp$arrayRotateTranslationY();

	@Accessor("arrayRotateTranslationZ")
	int[] axiommcp$arrayRotateTranslationZ();
}
