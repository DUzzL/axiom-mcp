package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPather;
import com.moulberry.axiom.pather.async.AsyncToolPatherCombined;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The two pathers of a combined pather, updated in this order by Axiom. */
@Mixin(value = AsyncToolPatherCombined.class, remap = false)
public interface AsyncToolPatherCombinedAccessor {
	@Accessor("one")
	AsyncToolPather axiommcp$one();

	@Accessor("two")
	AsyncToolPather axiommcp$two();
}
