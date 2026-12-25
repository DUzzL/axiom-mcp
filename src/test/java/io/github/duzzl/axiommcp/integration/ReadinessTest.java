package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The singleplayer guard as pure logic: multiplayer and LAN worlds are refused before anything else is asked. */
class ReadinessTest {
	private static AxiomBridge.Readiness readiness(boolean world, boolean singleplayer, boolean lan, boolean axiom, boolean build, boolean paused) {
		return new AxiomBridge.Readiness(world, singleplayer, lan, axiom, build, "creative", false, "minecraft:overworld", paused, false, false);
	}

	@Test
	void readyOnlyInOwnUnpausedSingleplayerWorld() {
		AxiomBridge.Readiness ok = readiness(true, true, false, true, true, false);
		assertTrue(ok.ready());
		assertNull(ok.reason());
		JsonObject json = ok.toJson();
		assertTrue(json.get("ready").getAsBoolean());
		assertTrue(json.get("singleplayer").getAsBoolean());
		assertFalse(json.has("reason"));
	}

	@Test
	void multiplayerIsRefused() {
		AxiomBridge.Readiness remote = readiness(true, false, false, true, true, false);
		assertFalse(remote.ready());
		assertTrue(remote.reason().contains("multiplayer server"), remote.reason());
		assertFalse(remote.toJson().get("singleplayer").getAsBoolean());
	}

	@Test
	void lanIsRefusedEvenWithEverythingElseReady() {
		AxiomBridge.Readiness lan = readiness(true, true, true, true, true, false);
		assertFalse(lan.ready());
		assertTrue(lan.reason().contains("LAN"), lan.reason());
		JsonObject json = lan.toJson();
		assertFalse(json.get("ready").getAsBoolean());
		assertFalse(json.get("singleplayer").getAsBoolean(), "a LAN world is reported as not singleplayer");
		assertEquals(lan.reason(), json.get("reason").getAsString());
	}

	@Test
	void reasonsComeInOrder() {
		assertTrue(readiness(false, false, true, false, false, true).reason().contains("No world"));
		// Multiplayer is reported before missing Axiom permissions or the pause state.
		assertTrue(readiness(true, false, false, false, false, true).reason().contains("multiplayer"));
		assertTrue(readiness(true, true, true, false, false, true).reason().contains("LAN"));
		assertTrue(readiness(true, true, false, false, true, false).reason().contains("not enabled"));
		assertTrue(readiness(true, true, false, true, false, false).reason().contains("build permission"));
		assertEquals(AxiomBridge.PAUSED_REASON, readiness(true, true, false, true, true, true).reason());
	}

	@Test
	void namesAxiomWelcomeScreenWhenItPausesTheGame() {
		AxiomBridge.Readiness intro = new AxiomBridge.Readiness(true, true, false, true, true, "creative", true,
				"minecraft:overworld", true, true, false);
		assertFalse(intro.ready());
		assertEquals(AxiomBridge.AXIOM_INTRO_REASON, intro.reason());
	}

	@Test
	void anOpenReplayIsNoWorld() {
		// Flashback's replay server is an integrated server with cheats: everything else looks ready.
		AxiomBridge.Readiness replay = new AxiomBridge.Readiness(true, true, false, true, true, "spectator", false,
				"minecraft:overworld", false, false, true);
		assertFalse(replay.ready());
		assertEquals(AxiomBridge.REPLAY_REASON, replay.reason());
		assertTrue(replay.toJson().get("replay_open").getAsBoolean());
		assertFalse(readiness(true, true, false, true, true, false).toJson().has("replay_open"));
	}

	private static class Server {
	}

	private static final class DerivedServer extends Server {
	}

	@Test
	void serverClassesAreRecognisedByNameUpTheHierarchy() {
		assertTrue(AxiomBridge.extendsClassNamed(DerivedServer.class, Server.class.getName()));
		assertTrue(AxiomBridge.extendsClassNamed(Server.class, Server.class.getName()));
		assertFalse(AxiomBridge.extendsClassNamed(Server.class, DerivedServer.class.getName()));
	}
}
