package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonPrimitive;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.mcpcore.jobs.JobTask;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An edit job must read and write in one world only, whichever guards its client-thread tasks use. */
class LevelPinTest {
	private final Object overworld = new Object();
	private final Object nether = new Object();

	private static void onClient(ExecutorService client, Object level) throws Exception {
		Callable<Object> task = ClientThread.withPin(() -> {
			LevelPin.check(level);
			return null;
		});
		ClientThread.callOn(client, () -> false, task, Duration.ofSeconds(5), null);
	}

	@Test
	void refusesTheSecondLevelOfOneJob() throws Exception {
		try (ExecutorService client = Executors.newSingleThreadExecutor()) {
			JobTask job = LevelPin.pinned(context -> {
				onClient(client, overworld);
				onClient(client, overworld);
				onClient(client, nether);
				return new JsonPrimitive("pushed");
			});
			InvalidSpecException e = assertThrows(InvalidSpecException.class, () -> job.run(null));
			assertTrue(e.getMessage().contains("changed dimension"), e.getMessage());
			assertNull(LevelPin.current(), "the job thread is reused, so its pin must be gone");
			assertEquals("unpinned", client.submit(() -> LevelPin.current() == null ? "unpinned" : "pinned").get());
		}
	}

	@Test
	void everyJobHasItsOwnPinAndOtherCallsHaveNone() throws Exception {
		try (ExecutorService client = Executors.newSingleThreadExecutor()) {
			JobTask task = LevelPin.pinned(context -> {
				onClient(client, context == null ? overworld : nether);
				return null;
			});
			task.run(null);
			LevelPin.pinned(context -> {
				onClient(client, nether);
				return null;
			}).run(null);
			onClient(client, overworld);
			onClient(client, nether);
		}
	}

	@Test
	void helperThreadsCanAdoptThePin() throws Exception {
		try (ExecutorService client = Executors.newSingleThreadExecutor(); ExecutorService helper = Executors.newSingleThreadExecutor()) {
			JobTask job = LevelPin.pinned(context -> {
				onClient(client, overworld);
				LevelPin pin = LevelPin.current();
				helper.submit(() -> pin.call(() -> {
					onClient(client, nether);
					return null;
				})).get();
				return null;
			});
			Exception e = assertThrows(java.util.concurrent.ExecutionException.class, () -> job.run(null));
			assertTrue(e.getCause() instanceof InvalidSpecException, e::toString);
		}
	}
}
