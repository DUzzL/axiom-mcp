package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.render.regions.ChunkedBlockRegion;

/**
 * Thread-local capture channel used by {@code FluidBallMixin} to intercept {@code RegionHelper.pushBlockRegionChange}
 * during headless MCP fluid simulations so the output passes through Axiom MCP's standard filtering, dry-run, limit,
 * and {@link AxiomBridge#commit} pipeline. Interactive Axiom UI calls bypass capture completely.
 */
public final class FluidBallCapture {
	private static final ThreadLocal<Holder> ACTIVE = new ThreadLocal<>();

	private static final class Holder {
		ChunkedBlockRegion region;
	}

	private FluidBallCapture() {
	}

	public static void begin() {
		ACTIVE.set(new Holder());
	}

	public static boolean tryCapture(ChunkedBlockRegion region) {
		Holder holder = ACTIVE.get();
		if (holder == null) {
			return false;
		}
		holder.region = region;
		return true;
	}

	public static ChunkedBlockRegion end() {
		Holder holder = ACTIVE.get();
		ACTIVE.remove();
		return holder == null ? null : holder.region;
	}
}
