package io.github.duzzl.axiommcp.integration.mixin;

import java.util.concurrent.Future;

import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes whether Minecraft's section visibility graph still has a full rebuild pending or running, so
 * {@code screenshot} does not treat an empty compile queue as "settled" before the graph for a moved camera exists.
 */
@Mixin(SectionOcclusionGraph.class)
public interface SectionOcclusionGraphAccessor {
	@Accessor("needsFullUpdate")
	boolean axiommcp$needsFullUpdate();

	@Accessor("fullUpdateTask")
	Future<?> axiommcp$fullUpdateTask();
}
