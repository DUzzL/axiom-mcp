package io.github.duzzl.axiommcp.integration.paintmixin;

import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.operations.SetBiomeOperation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Runs Axiom's set-biome operation on a box or position set instead of the user's selection. */
@Mixin(value = SetBiomeOperation.class, remap = false)
public interface SetBiomeOperationAccessor {
	@Invoker("setBiomeAABB")
	static void axiommcp$setBiomeAABB(SelectionBuffer.AABB box, ResourceKey<Biome> biome, boolean fillVertically) {
		throw new AssertionError();
	}

	@Invoker("setBiomeSet")
	static void axiommcp$setBiomeSet(SelectionBuffer.Set set, ResourceKey<Biome> biome, boolean fillVertically) {
		throw new AssertionError();
	}
}
