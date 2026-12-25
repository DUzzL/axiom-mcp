package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPatherMinSDF;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.ArrayBlockingQueue;

/** Output queue of a distance pather (x, y, z, distance bits per entry), drained by its {@code update()}. */
@Mixin(value = AsyncToolPatherMinSDF.class, remap = false)
public interface AsyncToolPatherMinSdfAccessor {
	@Accessor("outputData")
	ArrayBlockingQueue<int[]> axiommcp$outputData();
}
