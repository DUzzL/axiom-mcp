package io.github.duzzl.axiommcp.integration.mixin;

import com.moulberry.axiom.collections.Position2FloatMap;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.render.regions.ChunkedBooleanRegion;
import com.moulberry.axiom.tools.fluidball.FluidBall;
import com.moulberry.axiom.utils.RegionHelper;
import io.github.duzzl.axiommcp.integration.FluidBallCapture;
import io.github.duzzl.axiommcp.integration.FluidBallDriver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/**
 * Equips {@link FluidBall} with {@link FluidBallDriver} so dedicated headless instances can be configured, stepped in
 * bounded time slices, and captured into {@link FluidBallCapture} without modifying interactive editor behavior.
 */
@Mixin(value = FluidBall.class, remap = false)
public abstract class FluidBallMixin implements FluidBallDriver {
	@Shadow
	@Final
	private ChunkedBooleanRegion chunkedBooleanRegion;

	@Shadow
	@Final
	private int[] quality;

	@Shadow
	@Final
	private int[] flowLength;

	@Shadow
	private boolean removeFluidsWithoutSource;

	@Shadow
	private boolean fillEdges;

	@Shadow
	@Final
	private int[] fluidType;

	@Shadow
	private boolean infiniteSources;

	@Shadow
	private boolean requireSupportToFlow;

	@Shadow
	private void runFluidSimulationJob(long maxTimeMillis, boolean forceFinish) {
		throw new AssertionError();
	}

	@Unique
	private static volatile boolean axiommcp$handlesReady;
	@Unique
	private static MethodHandle axiommcp$createJob;
	@Unique
	private static VarHandle axiommcp$currentJob;
	@Unique
	private static VarHandle axiommcp$iterations;
	@Unique
	private static VarHandle axiommcp$levelMap;

	@Unique
	private static void axiommcp$initHandles() {
		if (axiommcp$handlesReady) {
			return;
		}
		try {
			Class<?> simClass = Class.forName("com.moulberry.axiom.tools.fluidball.FluidBall$FluidSimulation",
					false, FluidBall.class.getClassLoader());
			MethodHandles.Lookup lookup = MethodHandles.lookup();
			axiommcp$createJob = lookup.findSpecial(FluidBall.class, "createFluidSimulationJob",
					MethodType.methodType(simClass), FluidBall.class);
			axiommcp$currentJob = lookup.findVarHandle(FluidBall.class, "currentJob", simClass);
			MethodHandles.Lookup simLookup = MethodHandles.privateLookupIn(simClass, lookup);
			axiommcp$iterations = simLookup.findVarHandle(simClass, "iterations", int.class);
			axiommcp$levelMap = simLookup.findVarHandle(simClass, "levelMap", Position2FloatMap.class);
			axiommcp$handlesReady = true;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Could not bind Axiom FluidBall simulation handles", e);
		}
	}

	@Override
	public void axiommcp$configure(int fluidType, int quality, int flowLength,
								   boolean removeFluidsWithoutSource, boolean fillEdges,
								   boolean infiniteSources, boolean requireSupportToFlow) {
		this.fluidType[0] = fluidType;
		this.quality[0] = quality;
		this.flowLength[0] = flowLength;
		this.removeFluidsWithoutSource = removeFluidsWithoutSource;
		this.fillEdges = fillEdges;
		this.infiniteSources = infiniteSources;
		this.requireSupportToFlow = requireSupportToFlow;
	}

	@Override
	public ChunkedBooleanRegion axiommcp$seedRegion() {
		return this.chunkedBooleanRegion;
	}

	@Unique
	private int axiommcp$lastIterations;

	@Override
	public void axiommcp$startSimulation() {
		axiommcp$initHandles();
		try {
			Object job = axiommcp$createJob.invoke(this);
			axiommcp$lastIterations = 0;
			axiommcp$currentJob.set(this, job);
		} catch (Throwable t) {
			if (t instanceof RuntimeException re) {
				throw re;
			}
			throw new IllegalStateException("Failed to create Axiom FluidBall simulation", t);
		}
	}

	@Override
	public boolean axiommcp$stepSimulation(long maxTimeMillis, boolean forceFinish) {
		axiommcp$initHandles();
		Object job = axiommcp$currentJob.get(this);
		if (job == null) {
			return true;
		}
		this.runFluidSimulationJob(maxTimeMillis, forceFinish);
		axiommcp$lastIterations = (int) axiommcp$iterations.get(job);
		return axiommcp$currentJob.get(this) == null;
	}

	@Override
	public boolean axiommcp$hasActiveSimulation() {
		axiommcp$initHandles();
		return axiommcp$currentJob.get(this) != null;
	}

	@Override
	public int axiommcp$simulationIterations() {
		axiommcp$initHandles();
		Object job = axiommcp$currentJob.get(this);
		return job == null ? axiommcp$lastIterations : (int) axiommcp$iterations.get(job);
	}

	@Override
	public long axiommcp$fluidCells() {
		axiommcp$initHandles();
		Object job = axiommcp$currentJob.get(this);
		if (job == null) {
			return -1;
		}
		Position2FloatMap levels = (Position2FloatMap) axiommcp$levelMap.get(job);
		if (levels == null) {
			return 0;
		}
		long[] count = {0};
		levels.forEachEntry((x, y, z, level) -> {
			if (level > 0) {
				count[0]++;
			}
		});
		return count[0];
	}

	@Redirect(
			method = "runFluidSimulationJob",
			at = @At(
					value = "INVOKE",
					target = "Lcom/moulberry/axiom/utils/RegionHelper;pushBlockRegionChange(Lcom/moulberry/axiom/render/regions/ChunkedBlockRegion;Ljava/lang/String;)V"
			)
	)
	private void axiommcp$redirectPush(ChunkedBlockRegion region, String historyDescription) {
		if (!FluidBallCapture.tryCapture(region)) {
			RegionHelper.pushBlockRegionChange(region, historyDescription);
		}
	}
}
