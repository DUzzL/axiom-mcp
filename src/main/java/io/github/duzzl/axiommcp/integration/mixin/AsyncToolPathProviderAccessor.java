package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.pather.async.AsyncToolPathProvider;
import com.moulberry.axiom.pather.async.AsyncToolPather;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The pather a tool built for its interactive path provider; headless drivers feed it directly. */
@Mixin(value = AsyncToolPathProvider.class, remap = false)
public interface AsyncToolPathProviderAccessor {
	@Accessor("pather")
	AsyncToolPather axiommcp$pather();
}
