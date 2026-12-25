package io.github.duzzl.axiommcp.integration;

import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.jobs.JobTask;

import java.util.concurrent.Callable;

/**
 * Keeps an edit job in the world it started in. A job reads the world in several client-thread tasks and pushes its
 * result in a later one; if the player changes dimension (or rejoins) in between, the result would land in the wrong
 * world at the same coordinates.
 *
 * <p>The first task of a job that uses the world fixes the level, every later one (also the push) must see the same
 * level. {@link ClientThread#call} carries the pin of the calling job to the client thread; the checks sit in the
 * guards every tool uses ({@link AxiomBridge#requireReadyNow}, {@link AxiomBridge#requireWorldNow},
 * {@link WorldReader#current}), so a tool cannot forget them.
 */
public final class LevelPin {
	/** Worker threads: the pin of the job. Client thread: the pin of the task that is running. */
	private static final ThreadLocal<LevelPin> CURRENT = new ThreadLocal<>();

	/** The level of the job's first world access; only used on the client thread. */
	private Object level;

	private LevelPin() {
	}

	/** The same task with a pin of its own. */
	public static JobTask pinned(JobTask task) {
		return context -> new LevelPin().call(() -> task.run(context));
	}

	/** The pin of the calling thread, or null outside of a pinned job. */
	static LevelPin current() {
		return CURRENT.get();
	}

	/** Runs {@code task} with this pin on the calling thread. */
	<T> T call(Callable<T> task) throws Exception {
		LevelPin previous = CURRENT.get();
		CURRENT.set(this);
		try {
			return task.call();
		} finally {
			if (previous == null) {
				CURRENT.remove();
			} else {
				CURRENT.set(previous);
			}
		}
	}

	/** Client thread: fixes the level of the running job, or refuses when it is not the one the job started in. */
	static void check(Object currentLevel) {
		LevelPin pin = CURRENT.get();
		if (pin == null || currentLevel == null) {
			return;
		}
		if (pin.level == null) {
			pin.level = currentLevel;
		} else if (pin.level != currentLevel) {
			throw new InvalidSpecException("The player changed dimension (or rejoined) while the edit was being computed, so nothing was "
					+ "changed. Run the tool again.");
		}
	}
}
