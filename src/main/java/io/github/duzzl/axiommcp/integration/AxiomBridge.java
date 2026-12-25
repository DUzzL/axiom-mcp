package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import com.moulberry.axiom.AxiomClient;
import com.moulberry.axiom.clipboard.SelectionHistoryElement;
import com.moulberry.axiom.collections.PositionSet;
import com.moulberry.axiom.hooks.ServerLevelExt;
import com.moulberry.axiom.packets.AxiomServerboundTickBlocks;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.restrictions.AxiomPermission;
import com.moulberry.axiom.utils.RegionHelper;
import com.moulberry.axiom.world_modification.BiomeBuffer;
import com.moulberry.axiom.world_modification.BlockBuffer;
import com.moulberry.axiom.world_modification.CompressedBlockEntity;
import com.moulberry.axiom.world_modification.DataStatus;
import com.moulberry.axiom.world_modification.Dispatcher;
import com.moulberry.axiom.world_modification.DummyBuffer;
import com.moulberry.axiom.world_modification.HistoryEntry;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.FollowUpChanges;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.time.Duration;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The one place that changes the world through Axiom: readiness checks, committing block regions into Axiom's
 * history, waiting until a change has really arrived, and history navigation (undo, redo, revert).
 *
 * <p>All public methods are called from worker threads (HTTP or job threads) and do their client-thread work through
 * {@link ClientThread}; waiting happens on the calling thread, never on the client thread.
 *
 * <p>Writes and history steps are serialised: Axiom records undo data from the client's view of the world at push
 * time, so a second overlapping change must not start before the client has received the first one.
 */
public final class AxiomBridge {
	/** Prefix of every history description we create. */
	public static final String PREFIX = "AI: ";
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(30);
	/** Axiom's own chunk/block-entity request timeout is 60 s; allow a bit more. */
	private static final Duration PUSH_TIMEOUT = Duration.ofSeconds(75);
	private static final Duration SERVER_TIMEOUT = Duration.ofSeconds(120);
	private static final int SAMPLE_TICKS = 40;
	/** Block update requests above this size make Axiom broadcast a lag warning; we skip them. */
	public static final long MAX_UPDATE_VOLUME = 1_048_576;

	private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("Axiom MCP");
	private static final ReentrantLock WRITE_LOCK = new ReentrantLock(true);
	/** History entries created by us, by identity, with the positions sampled to verify undo and redo. */
	private static final Map<HistoryEntry<?>, List<Sample>> OURS = new IdentityHashMap<>();
	/** Our entries that were written with update_blocks; redo requests the updates again (guarded by OURS). */
	private static final Map<HistoryEntry<?>, Boolean> UPDATED = new IdentityHashMap<>();
	/** At most this many updated positions are compared before and after block updates to report follow-up changes. */
	private static final int MAX_FOLLOW_UP_CHECK = 262_144;

	private AxiomBridge() {
	}

	/** A position with its state before and after one of our changes. */
	public record Sample(int x, int y, int z, BlockState before, BlockState after) {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Readiness

	/**
	 * What decides whether world tools may run.
	 *
	 * @param axiomEnabled Axiom's handshake with the integrated server is done ({@code AxiomClient.serverConfig} set);
	 *                     only then does Axiom record complete undo data. Needs cheats (commands) in the world.
	 * @param paused       the integrated server is paused (pause menu or another pausing screen is open). Axiom still
	 *                     applies edits then, but it only sends the changed chunks back to the client on a level tick,
	 *                     so the client view (which reads and Axiom's undo data use) would go stale.
	 * @param axiomIntroOpen Axiom's first-start welcome screen is the open screen (it pauses the game).
	 * @param replay       the "world" is an open Flashback replay: it runs on an integrated server like a real
	 *                     singleplayer world, but it is rebuilt from the recording and never saved.
	 */
	public record Readiness(boolean worldLoaded, boolean singleplayer, boolean publishedToLan, boolean axiomEnabled,
							boolean buildPermission, String gameMode, boolean axiomActive, String dimension, boolean paused,
							boolean axiomIntroOpen, boolean replay) {
		public boolean ready() {
			return worldLoaded && !replay && singleplayer && !publishedToLan && axiomEnabled && buildPermission && !paused;
		}

		/** Why tools are blocked, or null when ready. */
		public String reason() {
			if (!worldLoaded) {
				return "No world is loaded. Open a singleplayer world in Minecraft first.";
			}
			if (replay) {
				return REPLAY_REASON;
			}
			if (!singleplayer) {
				return "Connected to a multiplayer server. Axiom MCP only works in singleplayer worlds.";
			}
			if (publishedToLan) {
				return "This singleplayer world is opened to LAN, which counts as multiplayer. Reopen the world without LAN.";
			}
			if (!axiomEnabled) {
				return "Axiom is not enabled in this world yet. If the world was just opened, wait a second. Otherwise cheats are "
						+ "off: run /axiomenablecheats in chat (or enable 'Allow Commands'), then leave and rejoin the world.";
			}
			if (!buildPermission) {
				return "Axiom has not granted the build permission (axiom.build.section) in this world.";
			}
			if (paused && axiomIntroOpen) {
				return AXIOM_INTRO_REASON;
			}
			if (paused) {
				return PAUSED_REASON;
			}
			return null;
		}

		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("ready", ready());
			String reason = reason();
			if (reason != null) {
				json.addProperty("reason", reason);
			}
			json.addProperty("world_loaded", worldLoaded);
			json.addProperty("singleplayer", singleplayer && !publishedToLan);
			if (replay) {
				json.addProperty("replay_open", true);
			}
			json.addProperty("axiom_enabled", axiomEnabled);
			json.addProperty("build_permission", buildPermission);
			if (gameMode != null) {
				json.addProperty("game_mode", gameMode);
			}
			json.addProperty("axiom_editor_active", axiomActive);
			json.addProperty("game_paused", paused);
			if (dimension != null) {
				json.addProperty("dimension", dimension);
			}
			return json;
		}
	}

	/** Client thread only. */
	public static Readiness readinessNow() {
		Minecraft mc = Minecraft.getInstance();
		boolean world = mc.level != null && mc.player != null;
		IntegratedServer server = mc.getSingleplayerServer();
		boolean singleplayer = mc.hasSingleplayerServer() && server != null;
		boolean published = singleplayer && server.isPublished();
		boolean enabled = AxiomClient.serverConfig != null;
		boolean permission = AxiomClient.hasPermission(AxiomPermission.BUILD_SECTION);
		String gameMode = mc.gameMode != null ? mc.gameMode.getPlayerMode().getName() : null;
		boolean active = world && AxiomClient.isAxiomActive();
		String dimension = mc.level != null ? mc.level.dimension().identifier().toString() : null;
		var screen = mc.gui.screen();
		boolean intro = screen != null && AXIOM_INTRO_SCREEN.equals(screen.getClass().getName());
		return new Readiness(world, singleplayer, published, enabled, permission, gameMode, active, dimension, mc.isPaused(),
				intro, singleplayer && isReplayServer(server.getClass()));
	}

	/**
	 * Class name of Flashback's replay server, an IntegratedServer (compared by name only: Flashback is no dependency
	 * and never called).
	 */
	private static final String REPLAY_SERVER = "com.moulberry.flashback.playback.ReplayServer";

	private static boolean isReplayServer(Class<?> type) {
		return extendsClassNamed(type, REPLAY_SERVER);
	}

	/** Whether {@code type} or one of its superclasses has this name. */
	static boolean extendsClassNamed(Class<?> type, String name) {
		for (Class<?> c = type; c != null; c = c.getSuperclass()) {
			if (c.getName().equals(name)) {
				return true;
			}
		}
		return false;
	}

	public static final String REPLAY_REASON = "A Flashback replay is open, not a world. Edits there would be lost and would disturb "
			+ "the replay, so world changes, teleport and screenshots are refused. Ask the user to leave the replay and open a "
			+ "singleplayer world.";

	/** Class name of Axiom's first-start welcome screen (compared by name only, never called). */
	private static final String AXIOM_INTRO_SCREEN = "com.moulberry.axiom.screen.AxiomIntroductionScreen";

	public static final String AXIOM_INTRO_REASON = "Axiom's welcome screen (\"Welcome to Axiom\") is open and pauses the "
			+ "game, so edits cannot finish. Close it in the game; Axiom shows it only once. Read-only tools still work.";

	public static final String PAUSED_REASON = "Minecraft is paused (the pause menu or another menu that pauses the game "
			+ "is open), so the world does not tick and edits cannot finish. Close the menu in the game. Read-only tools "
			+ "still work. To keep the game running while its window is in the background, leave "
			+ "game.keepRunningUnfocused on in config/axiommcp.json, or turn off pause on lost focus (F3+P).";

	/** Client thread only. */
	private static boolean pausedNow() {
		return Minecraft.getInstance().isPaused();
	}

	private static String clientLagWarning(String what, String mismatch) throws Exception {
		if (ClientThread.call(AxiomBridge::pausedNow, CLIENT_TIMEOUT)) {
			return "The game was paused (a menu is open), so the client view did not show " + what + " yet; the server has "
					+ "the change and the view updates once the game resumes. Do not chain edits on this area until then.";
		}
		return "The client view did not show " + what + " within " + SAMPLE_TICKS + " ticks (" + mismatch + "); the server "
				+ "has the change, the client may lag behind (or block updates changed some states).";
	}

	public static Readiness readiness() throws Exception {
		return ClientThread.call(AxiomBridge::readinessNow, Duration.ofSeconds(5));
	}

	/** Client thread only: throws the readiness reason as a model-facing error. */
	public static void requireReadyNow() {
		String reason = readinessNow().reason();
		if (reason != null) {
			throw new InvalidSpecException(reason);
		}
		LevelPin.check(Minecraft.getInstance().level);
	}

	/** Any thread. */
	public static void requireReady() throws Exception {
		ClientThread.run(AxiomBridge::requireReadyNow, Duration.ofSeconds(5));
	}

	/** Client thread only: the singleplayer and world checks without the Axiom ones (for read-only tools). */
	public static void requireWorldNow() {
		Readiness readiness = readinessNow();
		if (!readiness.worldLoaded() || !readiness.singleplayer() || readiness.publishedToLan()) {
			throw new InvalidSpecException(readiness.reason());
		}
		LevelPin.check(Minecraft.getInstance().level);
	}

	/** Client thread only: {@link #requireWorldNow} for tools that move the player or the camera. */
	public static void requireNoReplayNow() {
		requireWorldNow();
		if (readinessNow().replay()) {
			throw new InvalidSpecException(REPLAY_REASON);
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Commit

	/**
	 * @param changedBlocks positions written (positions whose state would not change are left out by the caller)
	 * @param warnings      non-fatal observations, e.g. the client view did not catch up in time
	 * @param followUps     what the block updates after the edit changed ({@link FollowUpChanges#toJson()}), or null
	 */
	public record CommitResult(int changedBlocks, Box bounds, int historyIndex, String historyDescription, List<String> warnings,
							   JsonObject followUps) {
		public CommitResult(int changedBlocks, Box bounds, int historyIndex, String historyDescription, List<String> warnings) {
			this(changedBlocks, bounds, historyIndex, historyDescription, warnings, null);
		}

		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("changed_blocks", changedBlocks);
			if (bounds != null) {
				json.add("bounds", bounds.toJson());
			}
			json.addProperty("history_index", historyIndex);
			json.addProperty("history_description", historyDescription);
			if (!warnings.isEmpty()) {
				com.google.gson.JsonArray list = new com.google.gson.JsonArray();
				warnings.forEach(list::add);
				json.add("warnings", list);
			}
			if (followUps != null) {
				json.add("block_update_changes", followUps);
			}
			return json;
		}
	}

	/**
	 * Commits a region as one Axiom history entry and waits until the integrated server has applied it and the client
	 * shows the sampled positions.
	 *
	 * @param region       blocks to write; must not be empty. Positions without a block stay unchanged, air erases.
	 * @param description  history description without the {@link #PREFIX}
	 * @param keepExisting only write where the world currently has air (Axiom's {@code MODIFIER_KEEP_EXISTING})
	 * @param samples      up to ~16 positions with their expected states, to see when the client has the change
	 * @param updateBlocks afterwards ask the server to update block shapes and tick fluids in the bounds (not undoable)
	 */
	public static CommitResult commit(ChunkedBlockRegion region, String description, boolean keepExisting, List<Sample> samples,
									  boolean updateBlocks) throws Exception {
		return commit(region, null, description, keepExisting, samples, updateBlocks);
	}

	/**
	 * Like {@link #commit(ChunkedBlockRegion, String, boolean, List, boolean)} and also writes block entity data
	 * (chests, signs, ...).
	 *
	 * @param blockEntities block entities by absolute world position ({@code BlockPos.asLong}), or null
	 */
	public static CommitResult commit(ChunkedBlockRegion region, Long2ObjectMap<CompressedBlockEntity> blockEntities, String description,
									  boolean keepExisting, List<Sample> samples, boolean updateBlocks) throws Exception {
		if (region.isEmpty()) {
			throw new IllegalArgumentException("empty region");
		}
		String full = PREFIX + (description.length() > 120 ? description.substring(0, 117) + "..." : description);
		lock();
		try {
			CompletableFuture<PushOutcome> outcome = new CompletableFuture<>();
			Target target = callOrExplain(() -> {
				requireReadyNow();
				int modifiers = HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME;
				if (keepExisting) {
					modifiers |= HistoryEntry.MODIFIER_KEEP_EXISTING;
				}
				HistoryEntry<?> previousTop = topEntry();
				RegionHelper.pushBlockRegionChange(region, blockEntities, full, modifiers, null,
						status -> outcome.complete(afterPush(status, previousTop, full, samples)));
				return Target.now();
			});
			PushOutcome pushed;
			try {
				pushed = outcome.get(PUSH_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
			} catch (TimeoutException e) {
				throw new InvalidSpecException("Axiom did not finish the edit within " + PUSH_TIMEOUT.toSeconds()
						+ " s (it was waiting for chunk data from the server). Check list_history before retrying.");
			}
			if (pushed.status() != DataStatus.SUCCESS) {
				throw new InvalidSpecException("Axiom aborted the edit (" + pushed.status().name().toLowerCase(java.util.Locale.ROOT)
						+ " while fetching chunk data for undo); nothing was changed. Retry, or move closer to the area.");
			}
			if (pushed.entry() == null) {
				throw new InvalidSpecException("Axiom did not accept the edit (no history entry was created). "
						+ "Check server_info for the readiness report.");
			}
			List<String> warnings = new ArrayList<>();
			awaitServer(target);
			String mismatch = awaitClient(target, samples);
			if (mismatch != null) {
				warnings.add(clientLagWarning("all sampled blocks", mismatch));
			}
			Box bounds = new Box(region.min().getX(), region.min().getY(), region.min().getZ(), region.max().getX(),
					region.max().getY(), region.max().getZ());
			JsonObject followUps = null;
			if (updateBlocks) {
				UpdateReport report = requestBlockUpdates(target, bounds, updateSet(region::forEachEntry, region.count(), bounds), region);
				report.addTo(warnings);
				followUps = report.changes();
				synchronized (OURS) {
					UPDATED.put(pushed.entry(), Boolean.TRUE);
				}
			}
			addBuriedWarning(target, warnings);
			return new CommitResult(region.count(), bounds, pushed.index(), full, warnings, followUps);
		} finally {
			WRITE_LOCK.unlock();
		}
	}

	/**
	 * Runs Axiom code that pushes its own history entry (placement, selection operations) and waits until the
	 * change has arrived. Axiom's callback is not available for these, so the new top entry of the history is the
	 * completion signal. The entry is remembered as ours (for {@code list_history} and the undo checks), its blocks
	 * are read back from the entry to report the change and to sample the client view.
	 *
	 * <p>Axiom's own description and modifiers stay as they are: the description does not start with "AI: ".
	 *
	 * <p>Which entry is ours: an entry that is on top right after {@code start} returned, inside the same client-thread
	 * task, can only come from {@code start}. Cores that first request chunk or block entity data push later; for
	 * those a new top entry is only taken when {@code accept} says it is ours (the user may edit in the meantime, and
	 * other MCP writes are excluded by the write lock).
	 *
	 * @param start        runs on the client thread and calls the Axiom core; may throw to abort
	 * @param waitForEntry how long to wait for a delayed entry after {@code start} returned (zero for cores that always
	 *                     push at once); cores with nothing to do push nothing at all
	 * @param accept       decides whether a delayed new top entry is the one {@code start} caused (client thread)
	 * @return null when no history entry appeared (nothing was changed)
	 */
	public static InternalPush pushInternally(java.util.concurrent.Callable<?> start, Duration waitForEntry,
											  java.util.function.Predicate<HistoryEntry<?>> accept) throws Exception {
		lock();
		try {
			record Started(HistoryEntry<?> previous, NewEntry immediate, Target target) {
			}
			Started started = callOrExplain(() -> {
				requireReadyNow();
				HistoryEntry<?> previous = topEntry();
				start.call();
				return new Started(previous, newEntry(previous), Target.now());
			});
			NewEntry newest = started.immediate();
			long deadline = System.nanoTime() + waitForEntry.toNanos();
			while (newest == null) {
				if (System.nanoTime() > deadline) {
					return null;
				}
				Thread.sleep(50);
				newest = ClientThread.call(() -> {
					NewEntry candidate = newEntry(started.previous());
					return candidate != null && accept.test(candidate.entry()) ? candidate : null;
				}, CLIENT_TIMEOUT);
			}
			NewEntry found = newest;
			Changes changes = ClientThread.call(() -> changesOf(found.entry()), CLIENT_TIMEOUT);
			synchronized (OURS) {
				OURS.put(found.entry(), List.copyOf(changes.samples()));
			}
			List<String> warnings = new ArrayList<>();
			awaitServer(started.target());
			String mismatch = awaitClient(started.target(), changes.samples());
			if (mismatch != null) {
				warnings.add(clientLagWarning("all sampled blocks", mismatch));
			}
			addBuriedWarning(started.target(), warnings);
			String description = found.entry().description() == null ? "" : found.entry().description();
			return new InternalPush(new CommitResult(changes.changed(), changes.bounds(), found.index(), description, warnings),
					found.entry().origin(), started.target());
		} finally {
			WRITE_LOCK.unlock();
		}
	}

	/**
	 * Result of {@link #pushInternally}.
	 *
	 * @param origin the position Axiom recorded as the entry's origin (for a placement: where it was put)
	 * @param target where the change was made
	 */
	public record InternalPush(CommitResult commit, BlockPos origin, Target target) {
	}

	private record NewEntry(HistoryEntry<?> entry, int index) {
	}

	/** Client thread: the block/biome entry that is on top now and differs from {@code previous}, or null. */
	private static NewEntry newEntry(HistoryEntry<?> previous) {
		int position = Dispatcher.getHistoryPosition(false);
		Dispatcher.HistoryData data = Dispatcher.getHistoryData(position);
		if (data == null || data.isActiveSelection() || data.entry() == previous) {
			return null;
		}
		return new NewEntry(data.entry(), position);
	}

	private record Changes(int changed, Box bounds, List<Sample> samples) {
	}

	/** Client thread: what a pushed entry writes, read from its forward and backward buffers. */
	private static Changes changesOf(HistoryEntry<?> entry) {
		if (!(entry.forwards() instanceof BlockBuffer forwards) || !(entry.backwards() instanceof BlockBuffer backwards)) {
			return new Changes(-1, null, List.of());
		}
		int[] count = {0};
		int[] bounds = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		List<Sample> samples = new ArrayList<>();
		forwards.forEach((x, y, z, after) -> {
			BlockState before = backwards.get(x, y, z);
			if (before == after) {
				return;
			}
			count[0]++;
			bounds[0] = Math.min(bounds[0], x);
			bounds[1] = Math.min(bounds[1], y);
			bounds[2] = Math.min(bounds[2], z);
			bounds[3] = Math.max(bounds[3], x);
			bounds[4] = Math.max(bounds[4], y);
			bounds[5] = Math.max(bounds[5], z);
			Sample sample = new Sample(x, y, z, before == null ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState() : before, after);
			if (samples.size() < 16) {
				samples.add(sample);
			} else {
				long slot = Math.floorMod(io.github.duzzl.axiommcp.world.PositionHash.hash(x, y, z, count[0]), (long) count[0]);
				if (slot < 16) {
					samples.set((int) slot, sample);
				}
			}
		});
		Box box = count[0] == 0 ? null : new Box(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
		return new Changes(count[0], box, samples);
	}

	private record PushOutcome(DataStatus status, HistoryEntry<?> entry, int index) {
	}

	/** Where a change was pushed. The steps after a push use this, not the level the player is in by then. */
	public record Target(IntegratedServer server, UUID player, ResourceKey<Level> dimension) {
		/** Client thread, right after a readiness check. */
		static Target now() {
			Minecraft mc = Minecraft.getInstance();
			return new Target(mc.getSingleplayerServer(), mc.player.getUUID(), mc.level.dimension());
		}

		/** Client thread: the client's level when the player is still in this dimension, else null. */
		net.minecraft.client.multiplayer.ClientLevel level() {
			var level = Minecraft.getInstance().level;
			return level != null && level.dimension() == dimension ? level : null;
		}
	}

	/** Runs on the client thread inside Axiom's completion callback, right after its push. */
	private static PushOutcome afterPush(DataStatus status, HistoryEntry<?> previousTop, String description, List<Sample> samples) {
		if (status != DataStatus.SUCCESS) {
			return new PushOutcome(status, null, -1);
		}
		int position = Dispatcher.getHistoryPosition(false);
		Dispatcher.HistoryData data = Dispatcher.getHistoryData(position);
		if (data == null || data.isActiveSelection() || data.entry() == previousTop || !description.equals(data.entry().description())) {
			return new PushOutcome(status, null, position);
		}
		synchronized (OURS) {
			OURS.put(data.entry(), List.copyOf(samples));
		}
		return new PushOutcome(status, data.entry(), position);
	}

	/** Client thread: the applied block/biome entry at the current position, or null. */
	private static HistoryEntry<?> topEntry() {
		Dispatcher.HistoryData data = Dispatcher.getHistoryData(Dispatcher.getHistoryPosition(false));
		return data == null ? null : data.entry();
	}

	private static void lock() throws InterruptedException {
		if (!WRITE_LOCK.tryLock(120, TimeUnit.SECONDS)) {
			throw new InvalidSpecException("Another edit is still running; try again when it has finished.");
		}
	}

	/**
	 * Runs {@code body} (on the calling worker thread) while holding the write lock that serialises every world change
	 * and history move, for changes that do not go through {@link #commit} (entity spawns and removals).
	 */
	public static <T> T underWriteLock(java.util.concurrent.Callable<T> body) throws Exception {
		lock();
		try {
			return body.call();
		} finally {
			WRITE_LOCK.unlock();
		}
	}

	/**
	 * Client thread, with the write lock held ({@link #underWriteLock}): pushes a history entry that changes no blocks
	 * but runs {@code undo} when it is undone (entity spawns and removals), checks that Axiom took it and registers it
	 * as ours.
	 *
	 * @param description full description, starting with {@link #PREFIX}
	 * @return the history index of the new entry
	 */
	public static int pushEntityEntry(BlockPos origin, String description,
									  com.moulberry.axiom.world_modification.undo.AdditionalUndoOperation undo) {
		requireReadyNow();
		HistoryEntry<?> previous = topEntry();
		// Empty block buffers: Axiom rejects other buffer types for block history and skips the additional undo
		// operation when the backwards buffer is a DummyBuffer.
		Dispatcher.push(new HistoryEntry<com.moulberry.axiom.world_modification.BlockOrBiomeBuffer>(new BlockBuffer(), new BlockBuffer(),
				origin, description, HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME, undo));
		int position = Dispatcher.getHistoryPosition(false);
		Dispatcher.HistoryData data = Dispatcher.getHistoryData(position);
		if (data == null || data.entry() == previous || !description.equals(data.entry().description())) {
			throw new InvalidSpecException("Axiom did not accept the history entry. Check server_info for the readiness report.");
		}
		synchronized (OURS) {
			OURS.put(data.entry(), List.of());
		}
		return position;
	}

	/**
	 * Runs the push task on the client thread. If the wait times out after the task had started, the push may still
	 * have happened, so the error says to check the history instead of claiming that nothing changed.
	 */
	private static <T> T callOrExplain(java.util.concurrent.Callable<T> task) throws Exception {
		try {
			return ClientThread.call(task, CLIENT_TIMEOUT);
		} catch (ClientThread.TimeoutError e) {
			throw new InvalidSpecException("The game did not respond within " + CLIENT_TIMEOUT.toSeconds() + " s while starting the edit. "
					+ "It may still have been applied: check list_history before retrying.");
		}
	}

	/**
	 * Waits until the integrated server has applied everything Axiom handed to it. Axiom submits its apply task to
	 * the server's FIFO task queue, so our probe runs after it; the apply itself may continue over several ticks
	 * (chunk loading, per-tick budget), which the probe sees as pending tasks of the player.
	 */
	private static void awaitServer(Target target) throws Exception {
		IntegratedServer server = target.server();
		if (server == null) {
			return;
		}
		long deadline = System.nanoTime() + SERVER_TIMEOUT.toNanos();
		while (true) {
			boolean pending = server.submit(() -> {
				ServerLevel level = server.getLevel(target.dimension());
				return level != null && ((ServerLevelExt) (Object) level).axiom$getChunkLoadProvider().hasPendingTasks(target.player());
			}).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
			if (!pending) {
				return;
			}
			if (System.nanoTime() > deadline) {
				throw new InvalidSpecException("The server is still applying the change after " + SERVER_TIMEOUT.toSeconds() + " s.");
			}
			Thread.sleep(50);
		}
	}

	/**
	 * Waits (bounded) until the client level shows the expected states at the samples.
	 *
	 * @return null when they match or the player has left the dimension, else the first mismatch ("x,y,z: expected A, client shows B")
	 */
	private static String awaitClient(Target target, List<Sample> samples) throws Exception {
		if (samples.isEmpty()) {
			return null;
		}
		String mismatch = null;
		for (int tick = 0; tick < SAMPLE_TICKS; tick++) {
			mismatch = ClientThread.call(() -> {
				var level = target.level();
				if (level == null) {
					return null;
				}
				BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
				for (Sample sample : samples) {
					BlockState actual = level.getBlockState(pos.set(sample.x(), sample.y(), sample.z()));
					if (actual != sample.after()) {
						return sample.x() + "," + sample.y() + "," + sample.z() + ": expected " + Blocks.name(sample.after())
								+ ", client shows " + Blocks.name(actual);
					}
				}
				return null;
			}, CLIENT_TIMEOUT);
			if (mismatch == null) {
				return null;
			}
			Thread.sleep(50);
		}
		return mismatch;
	}

	/**
	 * Result of a block update request.
	 *
	 * @param skipped why the request was skipped, or null
	 * @param changes {@link FollowUpChanges#toJson()} of what the updates changed, or null (nothing changed or not checked)
	 * @param warning a warning when the updates replaced blocks, or null
	 */
	public record UpdateReport(String skipped, JsonObject changes, String warning) {
		/** Adds the skip note and the warning to a result's warnings. */
		public void addTo(List<String> warnings) {
			if (skipped != null) {
				warnings.add(skipped);
			}
			if (warning != null) {
				warnings.add(warning);
			}
		}
	}

	/**
	 * Asks the server (Axiom's tick-blocks packet) to recompute block shapes from their neighbours and tick fluids in
	 * the box: fences, walls, panes and stairs connect, water starts to flow. Not recorded in the history. The updated
	 * positions are read before and after (up to {@link #MAX_FOLLOW_UP_CHECK}) to report what the updates changed.
	 *
	 * @param positions the positions to update, or null for the whole box
	 * @param written   the region the edit wrote (to tell written positions from neighbours), or null
	 */
	private static UpdateReport requestBlockUpdates(Target target, Box box, PositionSet positions, ChunkedBlockRegion written)
			throws Exception {
		long count = positions == null ? box.volume() : positions.count();
		if (count > MAX_UPDATE_VOLUME) {
			return new UpdateReport("Block updates were skipped: more than " + MAX_UPDATE_VOLUME + " positions would be updated.", null, null);
		}
		if (ClientThread.call(AxiomBridge::pausedNow, CLIENT_TIMEOUT)) {
			return new UpdateReport("Block updates were skipped: the game is paused.", null, null);
		}
		IntegratedServer server = target.server();
		ResourceKey<Level> dimension = target.dimension();
		if (server == null) {
			return new UpdateReport("Block updates were skipped: no integrated server.", null, null);
		}
		long[] checked = count <= MAX_FOLLOW_UP_CHECK ? positionsOf(box, positions, (int) count) : null;
		BlockState[] before = checked == null ? null : readServer(server, dimension, checked);
		int startTick = server.submit(server::getTickCount).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		// The edit itself is done: from here on nothing may fail the tool, only skip the updates.
		String skipped = ClientThread.call(() -> {
			if (target.level() == null) {
				return "the player left the dimension right after the edit";
			}
			String reason = readinessNow().reason();
			if (reason != null) {
				return reason;
			}
			(positions == null ? new AxiomServerboundTickBlocks(dimension, new BlockPos(box.minX(), box.minY(), box.minZ()),
					new BlockPos(box.maxX(), box.maxY(), box.maxZ())) : new AxiomServerboundTickBlocks(dimension, positions)).send();
			return null;
		}, CLIENT_TIMEOUT);
		if (skipped != null) {
			return new UpdateReport("Block updates were skipped: " + skipped + ".", null, null);
		}
		// The packet is handled on the server thread during one of the next ticks; there is no completion signal.
		long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (server.submit(server::getTickCount).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS) < startTick + 3) {
			if (System.nanoTime() > deadline) {
				break;
			}
			Thread.sleep(25);
		}
		if (before == null) {
			return new UpdateReport(null, null, null);
		}
		BlockState[] after = readServer(server, dimension, checked);
		it.unimi.dsi.fastutil.longs.LongOpenHashSet writtenSet = null;
		if (written != null) {
			it.unimi.dsi.fastutil.longs.LongOpenHashSet set = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(written.count());
			written.forEachEntry((x, y, z, state) -> set.add(BlockPos.asLong(x, y, z)));
			writtenSet = set;
		}
		FollowUpChanges changes = new FollowUpChanges();
		for (int i = 0; i < checked.length; i++) {
			BlockState old = before[i];
			BlockState now = after[i];
			if (old == null || now == null || old == now) {
				continue;
			}
			int x = BlockPos.getX(checked[i]);
			int y = BlockPos.getY(checked[i]);
			int z = BlockPos.getZ(checked[i]);
			boolean wasWritten = writtenSet != null && writtenSet.contains(checked[i]);
			boolean fluid = !now.getFluidState().isEmpty() && (old.isAir() || old.canBeReplaced()) && old.getFluidState().isEmpty();
			changes.add(new FollowUpChanges.Change(x, y, z, Blocks.name(old), Blocks.name(now), wasWritten, old.getBlock() != now.getBlock(),
					fluid, leafDistanceOnly(old, now)));
		}
		return new UpdateReport(null, changes.toJson(), changes.warning());
	}

	/**
	 * Adds a warning when the player's body now overlaps a block with a collision shape (an edit or history move
	 * buried the player). Reads the integrated server after the edit was applied. Standing on a slab, carpet or path
	 * does not count: only collision boxes that intersect the player's own bounding box do. Never fails the edit.
	 */
	private static void addBuriedWarning(Target target, List<String> warnings) {
		IntegratedServer server = target.server();
		if (server == null) {
			return;
		}
		try {
			String warning = server.submit(() -> buriedWarning(server, target.player())).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
			if (warning != null) {
				warnings.add(warning);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			LOGGER.debug("Buried-player check failed", e);
		}
	}

	/** Server thread: the warning when the player overlaps a block with collision, else null. */
	static String buriedWarning(IntegratedServer server, UUID uuid) {
		net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayer(uuid);
		if (player == null || player.isSpectator()) {
			return null;
		}
		Level level = player.level();
		net.minecraft.world.phys.AABB body = player.getBoundingBox().deflate(1.0E-3);
		net.minecraft.world.phys.shapes.CollisionContext context = net.minecraft.world.phys.shapes.CollisionContext.of(player);
		for (BlockPos pos : BlockPos.betweenClosed(net.minecraft.util.Mth.floor(body.minX), net.minecraft.util.Mth.floor(body.minY),
				net.minecraft.util.Mth.floor(body.minZ), net.minecraft.util.Mth.floor(body.maxX), net.minecraft.util.Mth.floor(body.maxY),
				net.minecraft.util.Mth.floor(body.maxZ))) {
			if (!level.isLoaded(pos)) {
				continue;
			}
			BlockState state = level.getBlockState(pos);
			net.minecraft.world.phys.shapes.VoxelShape shape = state.getCollisionShape(level, pos, context);
			if (shape.isEmpty()) {
				continue;
			}
			for (net.minecraft.world.phys.AABB part : shape.toAabbs()) {
				if (part.move(pos).intersects(body)) {
					BlockPos feet = player.blockPosition();
					Integer ground = level.isLoaded(feet)
							? level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ())
							: null;
					return io.github.duzzl.axiommcp.world.BuriedPlayer.warning(new int[]{feet.getX(), feet.getY(), feet.getZ()},
							Blocks.name(state), new int[]{pos.getX(), pos.getY(), pos.getZ()}, ground);
				}
			}
		}
		return null;
	}

	/** True when only the distance of a leaves block changed (the game recomputes it from nearby logs). */
	static boolean leafDistanceOnly(BlockState old, BlockState now) {
		if (old.getBlock() != now.getBlock() || !(old.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock)
				|| !old.hasProperty(net.minecraft.world.level.block.LeavesBlock.DISTANCE)) {
			return false;
		}
		return old.setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE, now.getValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE)) == now;
	}

	/** The packed positions of a position set, or of every position of the box when the set is null. */
	private static long[] positionsOf(Box box, PositionSet positions, int count) {
		long[] result = new long[count];
		int[] index = {0};
		if (positions == null) {
			for (int x = box.minX(); x <= box.maxX(); x++) {
				for (int y = box.minY(); y <= box.maxY(); y++) {
					for (int z = box.minZ(); z <= box.maxZ(); z++) {
						result[index[0]++] = BlockPos.asLong(x, y, z);
					}
				}
			}
		} else {
			positions.forEach((x, y, z) -> {
				if (index[0] < result.length) {
					result[index[0]++] = BlockPos.asLong(x, y, z);
				}
			});
		}
		return index[0] == result.length ? result : java.util.Arrays.copyOf(result, index[0]);
	}

	/** Server thread read of the states at the positions; null where the chunk is not loaded on the server. */
	private static BlockState[] readServer(IntegratedServer server, ResourceKey<Level> dimension, long[] positions) throws Exception {
		return server.submit(() -> {
			BlockState[] states = new BlockState[positions.length];
			ServerLevel level = server.getLevel(dimension);
			if (level == null) {
				return states;
			}
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int i = 0; i < positions.length; i++) {
				pos.set(positions[i]);
				if (level.isLoaded(pos)) {
					states[i] = level.getBlockState(pos);
				}
			}
			return states;
		}).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
	}

	/**
	 * Asks the server to update block shapes and tick fluids in the bounds of a change (see {@code update_blocks}); for
	 * tools whose change was pushed by an Axiom core. Not recorded in the history.
	 *
	 * @return the skip note, the follow-up changes and a warning when blocks were replaced
	 */
	public static UpdateReport requestBlockUpdatesFor(InternalPush push) throws Exception {
		return requestBlockUpdates(push.target(), push.commit().bounds(), null, null);
	}

	/** Iterates the written blocks of a region or of a history entry. */
	interface WrittenBlocks {
		void forEach(com.moulberry.axiom.collections.PositionConsumer<BlockState> consumer);
	}

	/**
	 * Which positions {@code update_blocks} asks the server to update for written blocks, the same after an
	 * edit and after its redo: a dense change (at least half of its bounds written) sends the bounds; a sparse one sends
	 * only the written positions and their six neighbours, so blocks far from the edit (between two distant writes) are
	 * not touched while the neighbours of new blocks can still connect to them.
	 *
	 * @return null to use the bounds
	 */
	private static PositionSet updateSet(WrittenBlocks blocks, long written, Box bounds) {
		if (written * 2 >= bounds.volume() || written * 7 > MAX_UPDATE_VOLUME) {
			return null;
		}
		PositionSet set = new PositionSet();
		blocks.forEach((x, y, z, state) -> {
			set.add(x, y, z);
			set.add(x + 1, y, z);
			set.add(x - 1, y, z);
			set.add(x, y + 1, z);
			set.add(x, y - 1, z);
			set.add(x, y, z + 1);
			set.add(x, y, z - 1);
		});
		return set;
	}

	/** Positions to update again after a redo, with their bounds; {@code positions == null} means the whole bounds. */
	private record UpdateTarget(Box bounds, PositionSet positions) {
	}

	/** Client thread: what {@link #commit} updated for this entry, or null when the entry wrote no blocks. */
	private static UpdateTarget updateTargetOf(HistoryEntry<?> entry) {
		if (!(entry.forwards() instanceof BlockBuffer forwards)) {
			return null;
		}
		long[] written = {0};
		int[] bounds = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		forwards.forEach((x, y, z, state) -> {
			written[0]++;
			bounds[0] = Math.min(bounds[0], x);
			bounds[1] = Math.min(bounds[1], y);
			bounds[2] = Math.min(bounds[2], z);
			bounds[3] = Math.max(bounds[3], x);
			bounds[4] = Math.max(bounds[4], y);
			bounds[5] = Math.max(bounds[5], z);
		});
		if (written[0] == 0) {
			return null;
		}
		Box box = new Box(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5]);
		return new UpdateTarget(box, updateSet(forwards::forEach, written[0], box));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// History

	/** One row of Axiom's history list. */
	public record HistoryItem(int index, String label, String description, boolean applied, boolean ours, String kind,
							  int[] origin, int bytes) {
		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("index", index);
			if (!label.equals(Integer.toString(index))) {
				json.addProperty("label", label);
			}
			json.addProperty("description", description);
			json.addProperty("applied", applied);
			json.addProperty("by", ours ? "ai" : "user");
			json.addProperty("kind", kind);
			if (origin != null) {
				json.add("origin", Box.point(origin[0], origin[1], origin[2]));
			}
			json.addProperty("bytes", bytes);
			return json;
		}
	}

	public record HistoryState(int position, int count, long bytes, List<HistoryItem> items) {
	}

	/** Lists history rows (newest first) from {@code offset} rows below the newest, at most {@code limit}. */
	public static HistoryState history(int offset, int limit) throws Exception {
		return ClientThread.call(() -> {
			requireWorldNow();
			int count = Dispatcher.getHistoryDataCount();
			int position = Dispatcher.getHistoryPosition(false);
			List<HistoryItem> items = new ArrayList<>();
			for (int index = count - 1 - offset; index >= 0 && items.size() < limit; index--) {
				Dispatcher.HistoryData data = Dispatcher.getHistoryData(index);
				if (data != null) {
					items.add(item(index, data, position));
				}
			}
			pruneOurs();
			return new HistoryState(position, count, Dispatcher.getHistoryBytes(), items);
		}, CLIENT_TIMEOUT);
	}

	private static HistoryItem item(int index, Dispatcher.HistoryData data, int position) {
		HistoryEntry<?> entry = data.entry();
		boolean ours;
		synchronized (OURS) {
			ours = OURS.containsKey(entry);
		}
		String description = entry.description() == null ? "" : entry.description();
		ours = ours || description.startsWith(PREFIX);
		Object forwards = entry.forwards();
		String kind = data.isActiveSelection() || forwards instanceof SelectionHistoryElement ? "selection"
				: forwards instanceof BlockBuffer ? "blocks"
				: forwards instanceof BiomeBuffer ? "biomes"
				: forwards instanceof DummyBuffer ? "tool" : "other";
		BlockPos origin = entry.origin();
		return new HistoryItem(index, data.getIndexIdentifier(), description, index <= position, ours, kind,
				origin == null ? null : new int[]{origin.getX(), origin.getY(), origin.getZ()}, entry.bytes());
	}

	/** Client thread: forgets entries Axiom no longer holds (history cleared, redo tail overwritten). */
	private static void pruneOurs() {
		java.util.Set<HistoryEntry<?>> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
		int count = Dispatcher.getHistoryDataCount();
		for (int i = 0; i < count; i++) {
			Dispatcher.HistoryData data = Dispatcher.getHistoryData(i);
			if (data != null) {
				live.add(data.entry());
			}
		}
		synchronized (OURS) {
			OURS.keySet().retainAll(live);
			UPDATED.keySet().retainAll(live);
		}
	}

	/** Current history position (index of the last applied entry, -1 when none). */
	public static int historyPosition() throws Exception {
		return ClientThread.call(() -> Dispatcher.getHistoryPosition(false), Duration.ofSeconds(5));
	}

	/**
	 * Result of a history move.
	 *
	 * @param changed descriptions of the entries undone or redone, in order
	 */
	public record MoveResult(int from, int to, int requested, List<String> changed, List<String> warnings, com.google.gson.JsonArray followUps) {
		public MoveResult(int from, int to, int requested, List<String> changed, List<String> warnings) {
			this(from, to, requested, changed, warnings, null);
		}

		public JsonObject toJson() {
			JsonObject json = new JsonObject();
			json.addProperty("history_index_before", from);
			json.addProperty("history_index", to);
			if (to != requested) {
				json.addProperty("requested_index", requested);
			}
			com.google.gson.JsonArray list = new com.google.gson.JsonArray();
			changed.forEach(list::add);
			json.add(to < from ? "undone" : "redone", list);
			if (!warnings.isEmpty()) {
				com.google.gson.JsonArray w = new com.google.gson.JsonArray();
				warnings.forEach(w::add);
				json.add("warnings", w);
			}
			if (followUps != null && !followUps.isEmpty()) {
				json.add("block_update_changes", followUps);
			}
			return json;
		}
	}

	/**
	 * Moves the history to {@code target} (-1 = before the first entry) by undoing or redoing step by step, then
	 * waits until the server has applied it.
	 *
	 * @param relative if true, {@code target} is a delta (negative = undo)
	 */
	public static MoveResult moveHistory(int target, boolean relative) throws Exception {
		lock();
		try {
			record Step(int from, int to, int requested, List<String> changed, List<Sample> expected, Target target,
						List<UpdateTarget> reupdate) {
			}
			Step step = callOrExplain(() -> {
				requireReadyNow();
				if (com.moulberry.axiom.clipboard.Placement.INSTANCE.isPlacing()) {
					// Axiom's history move would silently cancel the preview.
					throw new InvalidSpecException("The user has an Axiom placement preview open, which undo/redo would cancel. Ask them to "
							+ "confirm or cancel it first.");
				}
				int from = Dispatcher.getHistoryPosition(false);
				int count = Dispatcher.getHistoryDataCount();
				// Relative moves stop at the ends of the history instead of failing.
				int requested = relative ? Math.max(-1, Math.min(count - 1, from + target)) : target;
				if (requested < -1 || requested >= count) {
					throw new InvalidSpecException("History index " + requested + " does not exist; valid are -1 (before the first entry) to "
							+ (count - 1) + ". Current position: " + from + ".");
				}
				List<String> changed = new ArrayList<>();
				List<Sample> expected = new ArrayList<>();
				boolean undo = requested < from;
				// Collect what will change, newest first for undo, oldest first for redo.
				if (undo) {
					for (int i = from; i > requested; i--) {
						collect(i, true, i == requested + 1, changed, expected);
					}
				} else {
					for (int i = from + 1; i <= requested; i++) {
						collect(i, false, i == requested, changed, expected);
					}
				}
				// Redo writes the recorded states without block updates; entries we wrote with update_blocks get them again so
				// the redone state matches the state right after the edit (shapes connect, unsupported blocks drop).
				List<UpdateTarget> reupdate = new ArrayList<>();
				if (!undo) {
					for (int i = from + 1; i <= requested; i++) {
						Dispatcher.HistoryData data = Dispatcher.getHistoryData(i);
						boolean updated;
						synchronized (OURS) {
							updated = data != null && UPDATED.containsKey(data.entry());
						}
						UpdateTarget again = updated ? updateTargetOf(data.entry()) : null;
						if (again != null) {
							reupdate.add(again);
						}
					}
				}
				Dispatcher.setHistoryPosition(requested);
				int to = Dispatcher.getHistoryPosition(false);
				return new Step(from, to, requested, changed, List.copyOf(expected), Target.now(),
						to == requested ? reupdate : List.of());
			});
			List<String> warnings = new ArrayList<>();
			if (step.from() != step.to()) {
				awaitServer(step.target());
				// The samples describe the requested end state; they say nothing reliable if Axiom stopped elsewhere.
				String mismatch = step.to() == step.requested() ? awaitClient(step.target(), step.expected()) : null;
				if (mismatch != null) {
					warnings.add(clientLagWarning("the restored blocks", mismatch));
				}
			}
			if (step.to() != step.requested()) {
				warnings.add("Axiom stopped at index " + step.to() + " instead of " + step.requested()
						+ " (selection steps are undone first, or Axiom refused the step).");
			}
			com.google.gson.JsonArray followUps = new com.google.gson.JsonArray();
			for (UpdateTarget again : step.reupdate()) {
				UpdateReport report = requestBlockUpdates(step.target(), again.bounds(), again.positions(), null);
				report.addTo(warnings);
				if (report.changes() != null) {
					followUps.add(report.changes());
				}
			}
			if (step.from() != step.to()) {
				addBuriedWarning(step.target(), warnings);
			}
			return new MoveResult(step.from(), step.to(), step.requested(), step.changed(), warnings, followUps);
		} finally {
			WRITE_LOCK.unlock();
		}
	}

	/**
	 * Records the step's description and, if {@code last}, its samples as the expected final states. Only the step
	 * applied last is certain: each entry keeps a few random samples, so an earlier step's sample may sit where a
	 * later step changes the block again without a sample of its own.
	 */
	private static void collect(int index, boolean undo, boolean last, List<String> changed, List<Sample> expected) {
		Dispatcher.HistoryData data = Dispatcher.getHistoryData(index);
		if (data == null) {
			return;
		}
		changed.add(data.entry().description());
		if (!last) {
			return;
		}
		List<Sample> samples;
		synchronized (OURS) {
			samples = OURS.get(data.entry());
		}
		if (samples != null) {
			for (Sample sample : samples) {
				// The expected state after the move: before-states when undoing, after-states when redoing. Swapping
				// keeps the checking code (which compares with after()) the same.
				expected.add(undo ? new Sample(sample.x(), sample.y(), sample.z(), sample.after(), sample.before()) : sample);
			}
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Biomes

	/**
	 * Pushes a biome change as one Axiom history entry (like Axiom's own set-biome operation) and waits until the
	 * integrated server has applied it. Undo restores {@code backwards}.
	 *
	 * @param forwards  new biome per changed position (block coordinates; biomes are stored per block on 26.4)
	 * @param backwards the old biome per changed position
	 * @param changed   number of positions in {@code forwards}
	 */
	public static CommitResult commitBiomes(BiomeBuffer forwards, BiomeBuffer backwards, int changed, Box bounds, String description)
			throws Exception {
		String full = PREFIX + (description.length() > 120 ? description.substring(0, 117) + "..." : description);
		lock();
		try {
			int[] index = {-1};
			Target target = ClientThread.call(() -> {
				requireReadyNow();
				HistoryEntry<?> previousTop = topEntry();
				BlockPos origin = new BlockPos((bounds.minX() + bounds.maxX()) >> 1, (bounds.minY() + bounds.maxY()) >> 1,
						(bounds.minZ() + bounds.maxZ()) >> 1);
				Dispatcher.push(new HistoryEntry<com.moulberry.axiom.world_modification.BlockOrBiomeBuffer>(forwards, backwards, origin,
						full, HistoryEntry.MODIFIER_CAN_BE_UNDONE_INGAME));
				int position = Dispatcher.getHistoryPosition(false);
				Dispatcher.HistoryData data = Dispatcher.getHistoryData(position);
				if (data == null || data.entry() == previousTop || !full.equals(data.entry().description())) {
					throw new InvalidSpecException("Axiom did not accept the biome change (no history entry was created). "
							+ "Check server_info for the readiness report.");
				}
				synchronized (OURS) {
					OURS.put(data.entry(), List.of());
				}
				index[0] = position;
				return Target.now();
			}, CLIENT_TIMEOUT);
			awaitServer(target);
			return new CommitResult(changed, bounds, index[0], full, List.of());
		} finally {
			WRITE_LOCK.unlock();
		}
	}
}
