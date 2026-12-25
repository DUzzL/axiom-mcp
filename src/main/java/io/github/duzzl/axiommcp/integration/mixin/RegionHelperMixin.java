package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import com.moulberry.axiom.world_modification.DataStatus;
import com.moulberry.axiom.world_modification.undo.AdditionalUndoOperation;
import io.github.duzzl.axiommcp.integration.AxiomHeadless;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Captures history pushes made by Axiom tool code while an {@link AxiomHeadless} session runs, so the result goes
 * through Axiom MCP's own filter and commit path. Outside a session every push passes through unchanged.
 */
@Mixin(value = RegionHelper.class, remap = false)
public abstract class RegionHelperMixin {
	@Inject(method = "pushBlockRegionChange(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;Ljava/lang/String;ILcom/moulberry/axiom/world_modification/undo/AdditionalUndoOperation;Ljava/util/function/Consumer;)V",
			at = @At("HEAD"), cancellable = true)
	private static void axiommcp$captureRegion(ChunkedBlockRegion region, Long2ObjectMap<CompressedBlockEntity> blockEntities,
											  String description, int modifiers, AdditionalUndoOperation undo,
											  Consumer<DataStatus> onFinish, CallbackInfo ci) {
		if (AxiomHeadless.capture(region)) {
			ci.cancel();
		}
	}

	@Inject(method = "pushPositionSetRegionChange(Lcom/moulberry/axiom/collections/PositionSet;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Ljava/lang/String;I)V",
			at = @At("HEAD"), cancellable = true)
	private static void axiommcp$capturePositionSet(PositionSet positions, BlockState fill, BlockPos center, String description,
												   int modifiers, CallbackInfo ci) {
		if (AxiomHeadless.capture(positions, fill)) {
			ci.cancel();
		}
	}

	@Inject(method = {"pushBlockBufferChange", "pushBlockRegionChangeOffset", "pushBlockRegionChangeWithNBT",
			"pushBlockBufferChangeWithNBT", "pushPositionSetRegionChangeWithNBT"}, at = @At("HEAD"), cancellable = true)
	private static void axiommcp$blockOtherPushes(CallbackInfo ci) {
		if (AxiomHeadless.blockUnexpectedPush()) {
			ci.cancel();
		}
	}
}
