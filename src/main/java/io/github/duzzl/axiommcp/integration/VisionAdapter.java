package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.Axiom;
import com.moulberry.axiom.render.annotations.Annotations;
import io.github.duzzl.axiommcp.integration.mixin.CameraAccessor;
import io.github.duzzl.axiommcp.integration.mixin.SectionOcclusionGraphAccessor;
import io.github.duzzl.axiommcp.vision.CameraPose;
import io.github.duzzl.axiommcp.vision.Images;
import io.github.duzzl.axiommcp.vision.MapGrid;
import io.github.duzzl.axiommcp.world.ColourMath;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.jobs.JobContext;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.ClientClockManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * Client-side vision operations: sampling live chunks for {@code top_down_map} (calling Axiom's public
 * {@link AxiomColours} for texture mode) and capturing rendered frames from temporary camera poses for
 * {@code screenshot} (using vanilla Minecraft camera, HUD, clock, and {@code Screenshot} APIs).
 *
 * <p>All Minecraft state access runs on the client thread via {@link ClientThread} or {@code GameRendererMixin};
 * resizing and image encoding run on the calling job worker thread.
 */
public final class VisionAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(20);
	private static final int MAP_ROWS_PER_BATCH = 64;
	private static final int MAX_WATER_DEPTH_SCAN = 32;

	private static final int MIN_SETTLE_FRAMES = 4;
	private static final int MAX_SETTLE_FRAMES = 2000;
	/** Consecutive frames without pending compiles and with an unchanged {@link #renderSignature}. */
	private static final int STABLE_SETTLE_FRAMES = 3;
	private static final long SETTLE_TIMEOUT_NANOS = Duration.ofSeconds(6).toNanos();
	private static final long READBACK_TIMEOUT_MS = 12_000;

	private static final ReentrantLock CAPTURE_LOCK = new ReentrantLock(true);

	private static volatile PendingCapture activeCapture;
	private static volatile ClockOverride activeClockOverride;
	private static volatile Entity activeCameraEntity;

	private VisionAdapter() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Render hooks (called on the client/render thread from GameRendererMixin)

	/** Called at {@code GameRenderer.render()} HEAD. Zero work when idle. */
	public static void onBeforeFrameRender() {
		ClockOverride clockOverride = activeClockOverride;
		Entity camEntity = activeCameraEntity;
		if (clockOverride == null && camEntity == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (clockOverride != null && mc.level != null) {
			mc.level.clockManager().handleUpdates(mc.level.getGameTime(),
					Map.of(clockOverride.holder(), new ClockNetworkState(clockOverride.targetTicks(), 0f, 0f)));
		}
		if (camEntity != null && mc.getCameraEntity() == camEntity) {
			CameraAccessor cam = (CameraAccessor) mc.gameRenderer.mainCamera();
			cam.axiommcp$setEyeHeight(0f);
			cam.axiommcp$setEyeHeightOld(0f);
			cam.axiommcp$setFovModifier(1f);
			cam.axiommcp$setOldFovModifier(1f);
		}
	}

	/** Called at {@code GameRenderer.render()} RETURN. Zero work when idle. */
	public static void onAfterFrameRender() {
		PendingCapture cap = activeCapture;
		if (cap == null || cap.captureStarted) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		cap.framesRendered++;
		long signature = renderSignature(mc);
		if (signature >= 0) {
			cap.stableFrames = signature == cap.lastSignature ? cap.stableFrames + 1 : 1;
			cap.lastSignature = signature;
		} else {
			cap.stableFrames = 0;
			cap.lastSignature = -1;
		}
		boolean settled = cap.framesRendered >= MIN_SETTLE_FRAMES && cap.stableFrames >= STABLE_SETTLE_FRAMES;
		boolean timedOut = cap.framesRendered >= MAX_SETTLE_FRAMES || System.nanoTime() >= cap.settleDeadlineNanos;
		if (!settled && !timedOut) {
			return;
		}
		cap.captureStarted = true;
		cap.hadPendingCompiles = !settled;
		try {
			Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
				try (image) {
					int w = image.getWidth();
					int h = image.getHeight();
					int[] pixels = image.getPixels();
					cap.future.complete(new RawFrame(w, h, pixels));
				} catch (Throwable t) {
					cap.future.completeExceptionally(t);
				}
			});
		} catch (Throwable t) {
			cap.future.completeExceptionally(t);
		}
	}

	/**
	 * Returns -1 while terrain is still being prepared: a section compile is queued or running, a visible section is
	 * still fading in, or the visibility
	 * graph has a full rebuild pending or running (right after a camera jump or a world join the graph for the new
	 * position is rebuilt on a background task, and until it finishes nothing new is queued). Otherwise returns a
	 * signature of the visible-section count and the number of visible sections without a mesh. Sections at the edge
	 * of the loaded area can stay without a mesh for good, so the caller waits until the signature stops changing
	 * instead of requiring every section to be compiled.
	 */
	private static long renderSignature(Minecraft mc) {
		var dispatcher = mc.levelRenderer.sectionRenderDispatcher();
		if (dispatcher == null || !dispatcher.isQueueEmpty()) {
			return -1;
		}
		if (mc.levelRenderer.sectionOcclusionGraph() instanceof SectionOcclusionGraphAccessor graph) {
			if (graph.axiommcp$needsFullUpdate()) {
				return -1;
			}
			Future<?> task = graph.axiommcp$fullUpdateTask();
			if (task != null && !task.isDone()) {
				return -1;
			}
		}
		var visible = mc.levelRenderer.visibleSections();
		// Minecraft fades newly uploaded sections in (chunkSectionFadeInTime); sections that only became visible from
		// the new camera position are still transparent until that time has passed.
		long fadeMillis = (long) (mc.options.chunkSectionFadeInTime().get() * 1000.0);
		long nowMillis = Util.getMillis();
		long uncompiled = 0;
		for (var section : visible) {
			if (section.hasCompileTaskScheduled() || section.getVisibility(nowMillis, fadeMillis) < 1f) {
				return -1;
			}
			if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
				uncompiled++;
			}
		}
		return ((long) visible.size() << 32) | uncompiled;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Top-down map sampling

	/**
	 * Samples surface heights, block colours, water depth, and chunk-loaded flags over {@code [minX..maxX] x [minZ..maxZ]}
	 * in bounded client-thread batches.
	 *
	 * @param colorMode {@code "map"} (Minecraft MapColor) or {@code "texture"} (Axiom BlockColourMap OkLab average)
	 */
	public static MapGrid sampleMap(int minX, int minZ, int maxX, int maxZ, int step, String colorMode,
									boolean ignoreLeaves, BooleanSupplier cancelled) throws Exception {
		int width = (maxX - minX) / step + 1;
		int height = (maxZ - minZ) / step + 1;
		int count = width * height;
		int[] heights = new int[count];
		int[] colors = new int[count];
		int[] waterDepth = new int[count];
		boolean[] loaded = new boolean[count];
		boolean useTexture = "texture".equals(colorMode);
		Map<Block, Integer> textureColorCache = useTexture ? new HashMap<>() : null;

		for (int z0 = 0; z0 < height; z0 += MAP_ROWS_PER_BATCH) {
			if (cancelled != null && cancelled.getAsBoolean()) {
				throw new CancellationException("Cancelled");
			}
			int startRow = z0;
			int endRow = Math.min(height, z0 + MAP_ROWS_PER_BATCH);
			ClientThread.run(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				ClientLevel level = reader.level();
				int minY = reader.minY();
				int maxY = reader.maxY();
				BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
				for (int iz = startRow; iz < endRow; iz++) {
					int wz = minZ + iz * step;
					for (int ix = 0; ix < width; ix++) {
						int wx = minX + ix * step;
						int idx = iz * width + ix;
						LevelChunk chunk = reader.chunk(wx >> 4, wz >> 4);
						if (chunk == null) {
							loaded[idx] = false;
							continue;
						}
						loaded[idx] = true;
						int startY = Math.min(maxY, Math.max(minY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, wx & 15, wz & 15)));
						int surfaceY = minY;
						int rgb = 0x7F7F7F;
						int depth = 0;
						for (int y = startY; y >= minY; y--) {
							BlockState state = reader.get(wx, y, wz);
							if (state == null || state.isAir()) {
								continue;
							}
							if (ignoreLeaves && state.is(BlockTags.LEAVES)) {
								continue;
							}
							if (state.getFluidState().is(FluidTags.WATER)) {
								surfaceY = y;
								pos.set(wx, y, wz);
								rgb = useTexture ? ColourMath.tint(WATER_TEXTURE_GREY, BiomeColors.getAverageWaterColor(level, pos))
										: MapColor.WATER.col;
								depth = 1;
								for (int wy = y - 1; wy >= minY && depth < MAX_WATER_DEPTH_SCAN; wy--) {
									BlockState below = reader.get(wx, wy, wz);
									if (below == null || !below.getFluidState().is(FluidTags.WATER)) {
										break;
									}
									depth++;
								}
								break;
							}
							pos.set(wx, y, wz);
							MapColor mapColor = state.getMapColor(level, pos);
							if (mapColor == MapColor.NONE && state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty()) {
								continue;
							}
							surfaceY = y;
							if (useTexture) {
								rgb = tinted(state, level, pos, textureRgb(state, level, pos, textureColorCache));
							} else {
								rgb = mapColor.col != 0 ? mapColor.col : 0x7F7F7F;
							}
							break;
						}
						heights[idx] = surfaceY;
						colors[idx] = rgb;
						waterDepth[idx] = depth;
					}
				}
			}, CLIENT_TIMEOUT);
		}
		return new MapGrid(minX, minZ, step, width, height, heights, colors, waterDepth, loaded);
	}

	/** Brightness of vanilla's grey water texture, multiplied with the biome's water colour in texture mode. */
	private static final int WATER_TEXTURE_GREY = 0xB0B0B0;

	/**
	 * Applies the biome tint Minecraft gives a block (grass, leaves, vines, ...) through its {@code BlockColors} tint
	 * source 0, so texture mode shows a meadow green instead of the untinted texture. Client thread.
	 */
	private static int tinted(BlockState state, ClientLevel level, BlockPos pos, int baseRgb) {
		BlockTintSource source = Minecraft.getInstance().getBlockColors().getTintSource(state, 0);
		if (source == null) {
			return baseRgb;
		}
		int tint = source.colorInWorld(state, level, pos);
		if (tint == -1) {
			return baseRgb;
		}
		return ColourMath.tintTexture(baseRgb, tint);
	}

	private static int textureRgb(BlockState state, ClientLevel level, BlockPos pos, Map<Block, Integer> cache) {
		Block block = state.getBlock();
		Integer cached = cache.get(block);
		if (cached != null) {
			return cached;
		}
		int rgb;
		double[] lab = AxiomColours.lab(block);
		if (lab != null) {
			rgb = AxiomColours.labToRgb(lab);
		} else {
			int mc = state.getMapColor(level, pos).col;
			rgb = mc != 0 ? mc : 0x7F7F7F;
		}
		cache.put(block, rgb);
		return rgb;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Screenshot capture

	/** Metadata produced by {@link #captureScreenshots}. */
	public record CaptureResult(List<CameraPose> poses, int imageWidth, int imageHeight, int imageCount,
								boolean contactSheet, int tileWidth, int tileHeight, List<String> warnings) {
	}

	private record RawFrame(int width, int height, int[] pixels) {
	}

	private record ClockOverride(Holder<WorldClock> holder, long targetTicks) {
	}

	private static final class PendingCapture {
		final long settleDeadlineNanos;
		final CompletableFuture<RawFrame> future = new CompletableFuture<>();
		int framesRendered;
		int stableFrames;
		long lastSignature = -1;
		boolean captureStarted;
		boolean hadPendingCompiles;

		PendingCapture(long settleDeadlineNanos) {
			this.settleDeadlineNanos = settleDeadlineNanos;
		}
	}

	private record CameraSnapshot(Entity prevCameraEntity, CameraType prevCameraType,
								  float prevEyeHeight, float prevEyeHeightOld,
								  float prevFovModifier, float prevOldFovModifier,
								  int prevFov, boolean prevHudHidden,
								  Holder<WorldClock> clockHolder, long savedClockTicks,
								  float savedClockPartial, float savedClockRate, long savedGameTime,
								  Marker markerEntity, Boolean prevShowAnnotations) {
	}

	/**
	 * Captures one rendered frame per pose using a client-only {@link Marker} camera entity, restores all camera,
	 * FOV, HUD, and world-clock state in {@code finally} (even on error or job cancellation), and attaches the
	 * resulting JPEG image(s) to {@code context}.
	 */
	public static CaptureResult captureScreenshots(List<CameraPose> poses, int width, int height,
												   boolean hideHud, boolean hideAnnotations, Integer timeOfDay,
												   double jpegQuality, boolean contactSheet,
												   JobContext context) throws Exception {
		if (poses.isEmpty()) {
			throw new InvalidSpecException("At least one camera pose is required.");
		}
		if (!CAPTURE_LOCK.tryLock(30, TimeUnit.SECONDS)) {
			throw new InvalidSpecException("Another screenshot capture is already in progress; try again shortly.");
		}
		List<BufferedImage> frames = new ArrayList<>(poses.size());
		List<String> warnings = new ArrayList<>();
		CameraSnapshot snapshot = null;
		try {
			context.checkCancelled();
			// If the wait ends while beginCapture already changed the camera, the orphan handler puts it back.
			snapshot = ClientThread.call(() -> beginCapture(hideHud, hideAnnotations, timeOfDay), CLIENT_TIMEOUT, VisionAdapter::restoreNow);
			if (hideAnnotations && ClientThread.call(Annotations::showAnnotations, CLIENT_TIMEOUT)) {
				warnings.add("Axiom's annotation tool is the user's active tool, so annotations are drawn in the screenshots anyway. "
						+ "Remove the ones you made with clear_annotations for clean images.");
			}
			String screen = ClientThread.call(() -> {
				var open = Minecraft.getInstance().gui.screen();
				return open == null ? null : open.getClass().getSimpleName();
			}, CLIENT_TIMEOUT);
			if (screen != null) {
				warnings.add("A game screen (" + screen + ") is open, so it is drawn over the screenshots. Close it in the game for clean images.");
			}

			for (int i = 0; i < poses.size(); i++) {
				context.checkCancelled();
				CameraPose pose = poses.get(i);
				int index = i;
				context.progress(0.05 + 0.75 * ((double) i / poses.size()),
						"Capturing pose " + (i + 1) + " of " + poses.size());

				CameraSnapshot snap = snapshot;
				List<String> poseWarnings = new ArrayList<>();
				PendingCapture pending = new PendingCapture(System.nanoTime() + SETTLE_TIMEOUT_NANOS);
				ClientThread.run(() -> {
					AxiomBridge.requireWorldNow();
					Minecraft mc = Minecraft.getInstance();
					applyPose(mc, snap, pose);
					checkPoseWarnings(mc, pose, index + 1, poseWarnings);
					activeCapture = pending;
				}, CLIENT_TIMEOUT);
				warnings.addAll(poseWarnings);

				RawFrame raw = awaitRawFrame(pending, context);
				activeCapture = null;
				if (pending.hadPendingCompiles) {
					warnings.add("Pose " + (i + 1) + " captured after waiting " + pending.framesRendered
							+ " frames while chunk sections were still compiling or fading in.");
				}
				BufferedImage img = new BufferedImage(raw.width(), raw.height(), BufferedImage.TYPE_INT_RGB);
				img.setRGB(0, 0, raw.width(), raw.height(), raw.pixels(), 0, raw.width());
				frames.add(Images.resizeTo(img, width, height));
			}
		} finally {
			activeCapture = null;
			activeClockOverride = null;
			activeCameraEntity = null;
			if (snapshot != null) {
				restoreSafely(snapshot);
			}
			CAPTURE_LOCK.unlock();
		}

		// Encode images on the worker thread after the player's camera is already restored.
		context.checkCancelled();
		context.progress(0.85, "Encoding JPEG images");
		boolean makeSheet = contactSheet && frames.size() > 1;
		int outWidth;
		int outHeight;
		int imageCount;
		int tileWidth = width;
		int tileHeight = height;
		if (makeSheet) {
			List<String> labels = new ArrayList<>(poses.size());
			for (int i = 0; i < poses.size(); i++) {
				String lbl = poses.get(i).label();
				labels.add(lbl != null ? lbl : Integer.toString(i + 1));
			}
			// The sheet has the requested size; every frame is letterboxed into its cell.
			int columns = Images.sheetColumns(frames.size());
			Images.SheetLayout layout = Images.sheetLayout(frames.size(), columns, width, height, width, height);
			tileWidth = layout.tileWidth();
			tileHeight = layout.tileHeight();
			BufferedImage sheet = Images.contactSheet(frames, labels, columns, width, height);
			outWidth = sheet.getWidth();
			outHeight = sheet.getHeight();
			imageCount = 1;
			context.addImage(Images.jpeg(sheet, jpegQuality), "image/jpeg");
		} else {
			outWidth = width;
			outHeight = height;
			imageCount = frames.size();
			for (BufferedImage frame : frames) {
				context.checkCancelled();
				context.addImage(Images.jpeg(frame, jpegQuality), "image/jpeg");
			}
		}
		return new CaptureResult(poses, outWidth, outHeight, imageCount, makeSheet, tileWidth, tileHeight, warnings);
	}

	/** Client thread only. */
	private static CameraSnapshot beginCapture(boolean hideHud, boolean hideAnnotations, Integer timeOfDay) {
		AxiomBridge.requireNoReplayNow();
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		Camera camera = mc.gameRenderer.mainCamera();
		CameraAccessor accessor = (CameraAccessor) camera;

		Entity prevEntity = mc.getCameraEntity();
		CameraType prevType = mc.options.getCameraType();
		float prevEye = accessor.axiommcp$getEyeHeight();
		float prevEyeOld = accessor.axiommcp$getEyeHeightOld();
		float prevFovMod = accessor.axiommcp$getFovModifier();
		float prevOldFovMod = accessor.axiommcp$getOldFovModifier();
		int prevFov = mc.options.fov().get();
		boolean prevHudHidden = mc.gui.hud.isHidden();

		Holder<WorldClock> clockHolder = null;
		long savedTicks = 0L;
		float savedPartial = 0f;
		float savedRate = 1f;
		long savedGameTime = level.getGameTime();
		if (timeOfDay != null) {
			clockHolder = resolveClockHolder(level);
			if (clockHolder != null) {
				ClientClockManager.ClientClockInstance inst = level.clockManager().getInstance(clockHolder);
				savedTicks = inst.totalTicks();
				savedPartial = inst.partialTick();
				savedRate = inst.rate();
				long dayBase = Math.floorDiv(savedTicks, 24000L) * 24000L;
				long targetTicks = dayBase + Math.floorMod(timeOfDay, 24000L);
				activeClockOverride = new ClockOverride(clockHolder, targetTicks);
				level.clockManager().handleUpdates(savedGameTime,
						Map.of(clockHolder, new ClockNetworkState(targetTicks, 0f, 0f)));
			}
		}

		Marker marker = new Marker(EntityTypes.MARKER, level);
		activeCameraEntity = marker;
		mc.options.setCameraType(CameraType.FIRST_PERSON);
		if (hideHud && !mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
		} else if (!hideHud && mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
		}
		// Axiom's own "show annotations" visual setting (public config field); put back by restoreNow.
		Boolean prevShowAnnotations = null;
		if (hideAnnotations && Axiom.configuration != null && Axiom.configuration.visuals != null) {
			prevShowAnnotations = Axiom.configuration.visuals.showAnnotations;
			Axiom.configuration.visuals.showAnnotations = false;
		}
		return new CameraSnapshot(prevEntity, prevType, prevEye, prevEyeOld, prevFovMod, prevOldFovMod,
				prevFov, prevHudHidden, clockHolder, savedTicks, savedPartial, savedRate, savedGameTime, marker,
				prevShowAnnotations);
	}

	/** Client thread only. */
	private static void applyPose(Minecraft mc, CameraSnapshot snap, CameraPose pose) {
		Marker marker = snap.markerEntity();
		marker.setPos(pose.x(), pose.y(), pose.z());
		marker.xo = pose.x();
		marker.yo = pose.y();
		marker.zo = pose.z();
		marker.xOld = pose.x();
		marker.yOld = pose.y();
		marker.zOld = pose.z();
		marker.setYRot(pose.yaw());
		marker.setXRot(pose.pitch());
		marker.yRotO = pose.yaw();
		marker.xRotO = pose.pitch();

		mc.setCameraEntity(marker);
		CameraAccessor accessor = (CameraAccessor) mc.gameRenderer.mainCamera();
		accessor.axiommcp$setEyeHeight(0f);
		accessor.axiommcp$setEyeHeightOld(0f);
		accessor.axiommcp$setFovModifier(1f);
		accessor.axiommcp$setOldFovModifier(1f);

		int targetFov = pose.fov() != null ? pose.fov() : snap.prevFov();
		mc.options.fov().set(Math.max(CameraPose.MIN_FOV, Math.min(CameraPose.MAX_FOV, targetFov)));
	}

	/** Client thread only. */
	private static void checkPoseWarnings(Minecraft mc, CameraPose pose, int poseNumber, List<String> warnings) {
		WorldReader reader = WorldReader.current();
		int bx = Mth.floor(pose.x());
		int bz = Mth.floor(pose.z());
		int by = Mth.floor(pose.y());
		if (!reader.isLoaded(bx, bz)) {
			warnings.add("Pose " + poseNumber + " camera at [" + bx + ", " + by + ", " + bz
					+ "] is in an unloaded chunk [" + (bx >> 4) + ", " + (bz >> 4) + "]: the frame is likely empty (only sky), even "
					+ "for a loaded subject. Put the camera inside loaded chunks (closer to the player).");
		} else {
			String inside = cameraBlockWarning(reader.get(bx, by, bz));
			if (inside != null) {
				warnings.add("Pose " + poseNumber + " camera at [" + bx + ", " + by + ", " + bz + "] is inside " + inside
						+ ", so the frame is blocked. Move the camera into open air (for example a few blocks higher).");
			}
		}
		if (mc.player != null) {
			Vec3 p = mc.player.position();
			double horizDist = Math.hypot(pose.x() - p.x, pose.z() - p.z);
			int renderBlocks = mc.options.getEffectiveRenderDistance() * 16;
			if (horizDist > renderBlocks) {
				warnings.add("Pose " + poseNumber + " is " + Math.round(horizDist)
						+ " blocks from the player (beyond render distance " + renderBlocks + " blocks); distant chunks may not be loaded.");
			}
		}
	}

	/** What blocks the view when the camera sits in {@code state}, or null for air (and void air outside the world). */
	private static String cameraBlockWarning(BlockState state) {
		if (state == null || state.isAir()) {
			return null;
		}
		String full = Blocks.name(state);
		String name = full.indexOf('[') > 0 ? full.substring(0, full.indexOf('[')) : full;
		if (!state.getFluidState().isEmpty() && state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
			return "a fluid (" + name + ": the view is underwater or in lava)";
		}
		if (state.is(BlockTags.LEAVES)) {
			return "leaves (" + name + ": a wall of leaves)";
		}
		if (state.isSolidRender()) {
			return "a solid block (" + name + ": the frame is black)";
		}
		return "a non-air block (" + name + ": plants, glass or similar cover the view)";
	}

	private static RawFrame awaitRawFrame(PendingCapture pending, JobContext context) throws Exception {
		long deadline = System.currentTimeMillis() + READBACK_TIMEOUT_MS;
		while (true) {
			context.checkCancelled();
			long remaining = deadline - System.currentTimeMillis();
			if (remaining <= 0) {
				throw new InvalidSpecException("Timed out waiting for Minecraft to render a frame for screenshot. "
						+ "Make sure the game window is not frozen.");
			}
			try {
				return pending.future.get(Math.min(50L, remaining), TimeUnit.MILLISECONDS);
			} catch (TimeoutException ignored) {
				// Keep waiting until deadline or cancellation.
			} catch (ExecutionException e) {
				Throwable cause = e.getCause();
				if (cause instanceof Exception ex) {
					throw ex;
				}
				throw new RuntimeException(cause);
			}
		}
	}

	/**
	 * Restores camera, FOV, HUD and clock on the client thread, even if the calling thread is interrupted. When that
	 * call fails (timeout, a second interrupt), the restore is queued on the client thread anyway instead of being
	 * dropped.
	 */
	private static void restoreSafely(CameraSnapshot snap) {
		boolean wasInterrupted = Thread.interrupted();
		try {
			ClientThread.run(() -> restoreNow(snap), CLIENT_TIMEOUT);
		} catch (Exception e) {
			ClientThread.post(() -> restoreNow(snap));
		} finally {
			if (wasInterrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/** Client thread: puts back everything {@link #beginCapture} changed. Safe to run twice. */
	private static void restoreNow(CameraSnapshot snap) {
		if (snap == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		try {
			if (mc.level != null) {
				Entity restoreEntity = snap.prevCameraEntity();
				// The saved entity is stale after a dimension change or rejoin (another level, or a replaced player object).
				if (restoreEntity == null || restoreEntity.isRemoved() || restoreEntity.level() != mc.level
						|| (restoreEntity instanceof net.minecraft.world.entity.player.Player && restoreEntity != mc.player)) {
					restoreEntity = mc.player;
				}
				if (restoreEntity != null) {
					mc.setCameraEntity(restoreEntity);
				}
				if (snap.clockHolder() != null) {
					long elapsed = Math.max(0L, mc.level.getGameTime() - snap.savedGameTime());
					long restoredTicks = snap.savedClockTicks() + Math.round(elapsed * (double) snap.savedClockRate());
					mc.level.clockManager().handleUpdates(mc.level.getGameTime(),
							Map.of(snap.clockHolder(), new ClockNetworkState(
									restoredTicks, snap.savedClockPartial(), snap.savedClockRate())));
				}
			}
			CameraAccessor accessor = (CameraAccessor) mc.gameRenderer.mainCamera();
			accessor.axiommcp$setEyeHeight(snap.prevEyeHeight());
			accessor.axiommcp$setEyeHeightOld(snap.prevEyeHeightOld());
			accessor.axiommcp$setFovModifier(snap.prevFovModifier());
			accessor.axiommcp$setOldFovModifier(snap.prevOldFovModifier());
			mc.options.setCameraType(snap.prevCameraType());
			mc.options.fov().set(snap.prevFov());
			if (mc.gui.hud.isHidden() != snap.prevHudHidden()) {
				mc.gui.hud.toggle();
			}
			if (snap.prevShowAnnotations() != null && Axiom.configuration != null && Axiom.configuration.visuals != null) {
				Axiom.configuration.visuals.showAnnotations = snap.prevShowAnnotations();
			}
		} finally {
			activeClockOverride = null;
			activeCameraEntity = null;
		}
	}

	private static Holder<WorldClock> resolveClockHolder(ClientLevel level) {
		return level.dimensionType().defaultClock()
				.or(() -> level.registryAccess().get(WorldClocks.OVERWORLD))
				.orElse(null);
	}
}
