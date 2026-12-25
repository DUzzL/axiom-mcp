package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.RayCaster;
import com.moulberry.axiom.brush_shapes.BrushShape;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.editor.widgets.BrushWidget;
import com.moulberry.axiom.render.ChunkRenderOverrider;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.utils.RegionHelper;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.IntFunction;

/**
 * Runs Axiom's own interactive tool code headlessly on the client thread.
 *
 * <p>While a {@link Session} is active (client thread only, always bracketed by {@link #run}), the global hook mixins
 * ({@code RegionHelperMixin}, {@code ChunkRenderOverriderMixin}, {@code SelectionMixin}, {@code BrushWidgetMixin}) and
 * the per-tool redirects consult this class instead of the user's input state:
 * <ul>
 *     <li>history pushes are captured into the session instead of reaching the world (our {@link EditEngine} /
 *     {@link TerrainCommon#filterAndCommit} commit them afterwards, with our options);</li>
 *     <li>{@code ChunkRenderOverrider} acquire/release/preview calls become no-ops, so a headless run never holds the
 *     overrider (an Axiom preview the user has open stays untouched);</li>
 *     <li>{@code Selection.render} and the selection-clearing calls become no-ops;</li>
 *     <li>brush widgets return the session's brush shape when one is set (region targets);</li>
 *     <li>{@code Tool.cancelUsing()}, {@code Tool.isMouseDown(int)}, {@code Tool.raycastBlock(..)} and
 *     {@code Tool.getActiveBlock()} return scripted values inside the redirected tool methods.</li>
 * </ul>
 * Every hook records a hit key; drivers check the keys they rely on with {@link Session#requireHits} so a hook that
 * did not apply (another Axiom build) is reported as "unavailable" instead of silently running interactive code.
 * Axiom's global mask and selection state is neutralised for the duration via {@link TerrainCommon#withNeutralMask}.
 */
public final class AxiomHeadless {
	private static Session current;
	private static Thread owner;
	/** A single client-thread step at least this long is logged, to spot unbounded work. */
	private static final long SLOW_RUN_MILLIS = 50;
	private static Boolean selfTestPassed;
	private static String selfTestFailure;

	private AxiomHeadless() {
	}

	/** Scripted state for one headless run of an Axiom tool. */
	public static final class Session {
		private final String tool;
		private final Set<String> hits = new HashSet<>();
		private final List<ChunkedBlockRegion> captured = new ArrayList<>();
		/** Brush returned by {@code BrushWidget.getBrushShape()}; null keeps the widget's own (loaded) brush. */
		public BrushShape brush;
		/** Brush returned by {@code BrushWidget.createBrushShapeWithAdditional(extra)}; null keeps the widget's own. */
		public IntFunction<BrushShape> expandedBrush;
		/** Result of {@code Tool.raycastBlock(..)} inside redirected tool methods. */
		public RayCaster.RaycastResult raycast;
		/** Value of {@code Tool.isMouseDown(1)} inside redirected render methods. */
		public boolean mouseDown;
		/** Value of {@code Tool.getActiveBlock()} inside redirected tool methods. */
		public BlockState activeBlock = Blocks.STONE.defaultBlockState();
		/** Value returned for the redirected angle computation of the elevation tool (radians); null keeps Axiom's. */
		public Double angle;
		private boolean unexpectedPush;
		/** Largest {@code extra} the tool passed to {@code BrushWidget.createBrushShapeWithAdditional}; -1 = never. */
		private int maxBrushExtra = -1;

		public Session(String tool) {
			this.tool = tool;
		}

		public String tool() {
			return tool;
		}

		/** Sets the scripted raycast result to the given block (hit from above). */
		public void raycastAt(int x, int y, int z) {
			BlockPos pos = new BlockPos(x, y, z);
			this.raycast = new RayCaster.RaycastResult(pos, Vec3.atCenterOf(pos), Direction.UP, false);
		}

		/** Records the margin Axiom asked to grow the brush by (the blocks it reads around the brush). */
		public void recordBrushExtra(int extra) {
			maxBrushExtra = Math.max(maxBrushExtra, extra);
		}

		/** The largest brush margin the tool asked for in this session, or -1 when it never asked. */
		public int maxBrushExtra() {
			return maxBrushExtra;
		}

		public void hit(String key) {
			hits.add(key);
		}

		public boolean wasHit(String key) {
			return hits.contains(key);
		}

		public void clearHits() {
			hits.clear();
		}

		/** Throws an "unavailable" error unless every key was hit during this session. */
		public void requireHits(String... keys) {
			for (String key : keys) {
				if (!hits.contains(key)) {
					throw unavailable(tool, "hook '" + key + "' did not run");
				}
			}
			if (unexpectedPush) {
				throw unavailable(tool, "Axiom tried an unexpected kind of history push");
			}
		}

		/** All regions Axiom tried to push during this session, merged in push order. */
		public ChunkedBlockRegion capturedRegion() {
			ChunkedBlockRegion merged = new ChunkedBlockRegion();
			for (ChunkedBlockRegion region : captured) {
				region.forEachEntry(merged::addBlock);
			}
			return merged;
		}

		public int captureCount() {
			return captured.size();
		}
	}

	/** The error for a tool whose Axiom internals are missing or different on this Axiom build. */
	public static InvalidSpecException unavailable(String tool, String detail) {
		return new InvalidSpecException("The tool '" + tool + "' is unavailable on this Axiom version (" + detail + "). "
				+ "Install Axiom 6.2.x, the version Axiom MCP was built and tested against.");
	}

	/**
	 * Client thread only: runs {@code body} with {@code session} active and Axiom's mask and selection neutralised.
	 * Sessions do not nest.
	 */
	public static <T> T run(Session session, Callable<T> body) throws Exception {
		if (current != null) {
			throw new IllegalStateException("A headless Axiom session is already running");
		}
		selfTest();
		long start = System.nanoTime();
		try {
			return TerrainCommon.withNeutralMask(() -> {
				current = session;
				owner = Thread.currentThread();
				try {
					return body.call();
				} finally {
					current = null;
					owner = null;
				}
			});
		} finally {
			long millis = (System.nanoTime() - start) / 1_000_000L;
			if (millis >= SLOW_RUN_MILLIS) {
				io.github.duzzl.axiommcp.AxiomMcpClient.LOGGER.info("Headless {} step held the game thread for {} ms",
						session.tool, millis);
			}
		}
	}

	/** The active session on the calling thread, or null (hooks use this). */
	public static Session active() {
		Session session = current;
		return session != null && Thread.currentThread() == owner ? session : null;
	}

	// -----------------------------------------------------------------------------------------------------------------
	// Hook entry points (called from mixins)

	/** Called at the head of every block-region push; returns true when the push was captured and must be cancelled. */
	public static boolean capture(ChunkedBlockRegion region) {
		Session session = active();
		if (session == null) {
			return false;
		}
		session.hit("push");
		ChunkedBlockRegion copy = new ChunkedBlockRegion();
		if (region != null) {
			region.forEachEntry(copy::addBlock);
		}
		session.captured.add(copy);
		return true;
	}

	/** Called at the head of position-set pushes (boolean regions filled with one state). */
	public static boolean capture(PositionSet positions, BlockState fill) {
		Session session = active();
		if (session == null) {
			return false;
		}
		session.hit("push");
		ChunkedBlockRegion copy = new ChunkedBlockRegion();
		if (positions != null) {
			positions.forEach((x, y, z) -> copy.addBlock(x, y, z, fill));
		}
		session.captured.add(copy);
		return true;
	}

	/** Called at the head of every other kind of push; cancels it during a session and flags it as unexpected. */
	public static boolean blockUnexpectedPush() {
		Session session = active();
		if (session == null) {
			return false;
		}
		session.unexpectedPush = true;
		return true;
	}

	/** True while a session is active: the hooked overrider/selection-render call must be cancelled. */
	public static boolean suppress(String key) {
		Session session = active();
		if (session == null) {
			return false;
		}
		session.hit(key);
		return true;
	}

	// -----------------------------------------------------------------------------------------------------------------
	// Scripted replacements for Tool's static input queries (called from per-tool redirects)

	public static boolean cancelUsing(String key) {
		Session session = active();
		if (session == null) {
			return com.moulberry.axiom.tools.Tool.cancelUsing();
		}
		session.hit(key + ".cancelUsing");
		return false;
	}

	public static boolean isMouseDown(String key, int button) {
		Session session = active();
		if (session == null) {
			return com.moulberry.axiom.tools.Tool.isMouseDown(button);
		}
		session.hit(key + ".isMouseDown");
		return session.mouseDown;
	}

	public static RayCaster.RaycastResult raycast(String key) {
		Session session = active();
		if (session == null) {
			return com.moulberry.axiom.tools.Tool.raycastBlock();
		}
		session.hit(key + ".raycast");
		return session.raycast;
	}

	public static RayCaster.RaycastResult raycast(String key, boolean includeSelection, boolean includeNonSolid,
												  boolean includeFluids) {
		Session session = active();
		if (session == null) {
			return com.moulberry.axiom.tools.Tool.raycastBlock(includeSelection, includeNonSolid, includeFluids);
		}
		session.hit(key + ".raycast");
		return session.raycast;
	}

	public static BlockState activeBlock(String key) {
		Session session = active();
		if (session == null) {
			return com.moulberry.axiom.tools.Tool.getActiveBlock();
		}
		session.hit(key + ".activeBlock");
		return session.activeBlock;
	}

	/** Render-context time; 0 during a session (there is no render context). */
	public static long nanos(String key, com.moulberry.axiom.render.AxiomWorldRenderContext rc) {
		Session session = active();
		if (session == null) {
			return rc.nanos();
		}
		session.hit(key + ".nanos");
		return 0L;
	}

	/** True when a preview render call must be skipped (session active). */
	public static boolean skipRender(String key) {
		return suppress(key + ".render");
	}

	// -----------------------------------------------------------------------------------------------------------------
	// Self test of the global hooks

	/**
	 * Verifies once that the global hooks are in place, using calls that change nothing even when a hook is missing:
	 * an empty push (Axiom returns early for empty regions), a brush widget query, and a selection render with no
	 * context. Throws an "unavailable" error if any hook is missing. Client thread only.
	 */
	public static void selfTest() {
		if (selfTestPassed == null) {
			selfTestPassed = runSelfTest();
		}
		if (!selfTestPassed) {
			throw unavailable("terrain/geometry tool", selfTestFailure);
		}
	}

	private static boolean runSelfTest() {
		Session probe = new Session("self-test");
		probe.brush = com.moulberry.axiom.brush_shapes.SphereBrushShape.create(1);
		current = probe;
		owner = Thread.currentThread();
		try {
			RegionHelper.pushBlockRegionChange(new ChunkedBlockRegion(), "axiommcp self-test");
			if (!probe.wasHit("push")) {
				selfTestFailure = "history push capture missing";
				return false;
			}
			probe.expandedBrush = extra -> probe.brush;
			BrushWidget widget = new BrushWidget();
			if (widget.getBrushShape() != probe.brush || widget.createBrushShapeWithAdditional(1) != probe.brush) {
				selfTestFailure = "brush override missing";
				return false;
			}
			try {
				Selection.render(null, true);
			} catch (RuntimeException e) {
				// a missing hook ends here (no render context); handled below
			}
			if (!probe.wasHit("selection.render")) {
				selfTestFailure = "selection render hook missing";
				return false;
			}
			// Out of the build height, so even without the hook this call changes nothing.
			ChunkRenderOverrider.setBlock(0, Integer.MIN_VALUE / 2, 0, Blocks.AIR.defaultBlockState());
			if (!probe.wasHit("overrider")) {
				selfTestFailure = "render override hook missing";
				return false;
			}
			return true;
		} finally {
			current = null;
			owner = null;
		}
	}
}
