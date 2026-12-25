package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;

/**
 * Duck interface implemented on {@code com.moulberry.axiom.tools.fluidball.FluidBall} by {@code FluidBallMixin} so
 * {@link TerrainAdapter} can drive a dedicated instance headlessly without touching the package-private
 * {@code FluidBall$FluidSimulation} type directly.
 */
public interface FluidBallDriver {
	void axiommcp$configure(int fluidType, int quality, int flowLength,
							boolean removeFluidsWithoutSource, boolean fillEdges,
							boolean infiniteSources, boolean requireSupportToFlow);

	ChunkedBooleanRegion axiommcp$seedRegion();

	void axiommcp$startSimulation();

	/** Runs up to {@code maxTimeMillis} ms of simulation; returns true when the simulation has finished. */
	boolean axiommcp$stepSimulation(long maxTimeMillis, boolean forceFinish);

	boolean axiommcp$hasActiveSimulation();

	int axiommcp$simulationIterations();

	/** Cells of the running simulation that hold fluid (level above 0), or -1 when no simulation runs. */
	long axiommcp$fluidCells();
}
