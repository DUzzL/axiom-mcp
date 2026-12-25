package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPatherUnique;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.ArrayBlockingQueue;

/** Output queue of a unique-position pather (one packed position per entry), drained by its {@code update()}. */
@Mixin(value = AsyncToolPatherUnique.class, remap = false)
public interface AsyncToolPatherUniqueAccessor {
	@Accessor("outputPositions")
	ArrayBlockingQueue<long[]> axiommcp$outputPositions();
}
