package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DataResult;
import io.github.duzzl.axiommcp.world.GameRuleNames;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Weather, time of day, difficulty and game rules of the integrated server (vanilla Minecraft only, no Axiom). These
 * are not blocks: they cannot go into Axiom's history, so the result returns the previous values for a restore.
 * Everything is validated before anything is changed, and all of it runs on the server thread.
 */
public final class WorldConditionsAdapter {
	public static final int TICKS_PER_DAY = 24_000;
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration SERVER_TIMEOUT = Duration.ofSeconds(30);

	private WorldConditionsAdapter() {
	}

	/**
	 * @param weather        "clear", "rain", "thunder" or null to keep it
	 * @param weatherTicks   how long the weather lasts in ticks, or null for the game's random duration (as /weather)
	 * @param timeOfDay      0..23999 or null to keep it; the day count is kept
	 * @param difficulty     "peaceful", "easy", "normal", "hard" or null to keep it
	 * @param gameRules      rule id to value (boolean, integer, or their text), in the order given
	 */
	public record Request(String weather, Integer weatherTicks, Integer timeOfDay, String difficulty, Map<String, JsonElement> gameRules) {
	}

	public static JsonObject apply(Request request) throws Exception {
		record Target(IntegratedServer server, ResourceKey<Level> dimension) {
		}
		Target target = ClientThread.call(() -> {
			AxiomBridge.requireReadyNow();
			Minecraft mc = Minecraft.getInstance();
			return new Target(mc.getSingleplayerServer(), mc.level.dimension());
		}, CLIENT_TIMEOUT);
		IntegratedServer server = target.server();
		if (server == null) {
			throw new InvalidSpecException("No integrated server: world conditions can only be changed in singleplayer.");
		}
		try {
			return server.submit(() -> applyOnServer(server, target.dimension(), request)).get(SERVER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		} catch (ExecutionException e) {
			if (e.getCause() instanceof InvalidSpecException invalid) {
				throw invalid;
			}
			throw e;
		}
	}

	/** A validated rule change, applied only after every argument was checked. */
	private record RuleChange<T>(String name, GameRule<T> rule, T value) {
		void apply(GameRules rules, MinecraftServer server) {
			rules.set(rule, value, server);
		}
	}

	private static JsonObject applyOnServer(IntegratedServer server, ResourceKey<Level> dimension, Request request) {
		ServerLevel level = server.getLevel(dimension);
		if (level == null) {
			throw new InvalidSpecException("The player's dimension is not loaded on the integrated server.");
		}
		GameRules rules = level.getGameRules();

		// 1. Validate everything first, so a bad argument changes nothing.
		Holder<WorldClock> clock = null;
		if (request.timeOfDay() != null) {
			clock = level.dimensionType().defaultClock().orElse(null);
			if (clock == null) {
				throw new InvalidSpecException("This dimension (" + dimension.identifier() + ") has no day clock, so time_of_day cannot be "
						+ "set here. Nothing was changed.");
			}
		}
		Difficulty difficulty = null;
		if (request.difficulty() != null) {
			difficulty = Difficulty.byName(request.difficulty().toLowerCase(Locale.ROOT));
			if (difficulty == null) {
				throw new InvalidSpecException("Unknown difficulty '" + request.difficulty() + "'; use peaceful, easy, normal or hard.");
			}
		}
		Map<String, GameRule<?>> available = new LinkedHashMap<>();
		rules.availableRules().forEach(rule -> available.put(rule.id(), rule));
		List<RuleChange<?>> changes = new ArrayList<>();
		List<String> problems = new ArrayList<>();
		if (request.gameRules() != null) {
			for (Map.Entry<String, JsonElement> entry : request.gameRules().entrySet()) {
				String name = GameRuleNames.shortName(entry.getKey());
				GameRule<?> rule = available.get(name);
				if (rule == null) {
					problems.add(GameRuleNames.unknownMessage(entry.getKey(), available.keySet()));
					continue;
				}
				String problem = parse(name, rule, entry.getValue(), changes);
				if (problem != null) {
					problems.add(problem);
				}
			}
		}
		if (!problems.isEmpty()) {
			throw new InvalidSpecException(String.join(" ", problems) + " Nothing was changed.");
		}

		// 2. Remember the previous values in the shape of the arguments, so they can be passed back to restore them.
		JsonObject previous = snapshot(server, level, request, clock, changes, rules);

		// 3. Apply.
		if (request.weather() != null) {
			WeatherData weather = server.getWeatherData();
			switch (request.weather()) {
				case "clear" -> server.setWeatherParameters(duration(request, ServerLevel.RAIN_DELAY.sample(level.getRandom())), 0, false, false);
				case "rain" -> server.setWeatherParameters(0, duration(request, ServerLevel.RAIN_DURATION.sample(level.getRandom())), true, false);
				case "thunder" -> server.setWeatherParameters(0, duration(request, ServerLevel.THUNDER_DURATION.sample(level.getRandom())), true, true);
				default -> throw new InvalidSpecException("weather must be clear, rain or thunder");
			}
			weather.setDirty();
		}
		if (clock != null) {
			long total = server.clockManager().getInstance(clock).totalTicks();
			long target = Math.floorDiv(total, TICKS_PER_DAY) * TICKS_PER_DAY + request.timeOfDay();
			server.clockManager().setTotalTicks(clock, target);
		}
		if (difficulty != null) {
			server.setDifficulty(difficulty, true);
		}
		for (RuleChange<?> change : changes) {
			change.apply(rules, server);
		}

		JsonObject json = new JsonObject();
		json.add("previous", previous);
		json.add("now", snapshot(server, level, request, clock, changes, rules));
		json.addProperty("note", "World conditions are not blocks and are not in Axiom's history: undo and revert_to do not restore "
				+ "them. To restore, call set_world_conditions with the values in previous.");
		return json;
	}

	private static int duration(Request request, int random) {
		return request.weatherTicks() != null ? request.weatherTicks() : random;
	}

	/** Parses a rule value with the rule's own parser (types and ranges are the game's); returns a problem or null. */
	private static <T> String parse(String name, GameRule<T> rule, JsonElement raw, List<RuleChange<?>> changes) {
		String text;
		if (raw != null && raw.isJsonPrimitive()) {
			JsonPrimitive primitive = raw.getAsJsonPrimitive();
			if (primitive.isNumber()) {
				double number = primitive.getAsDouble();
				text = number == Math.rint(number) && Math.abs(number) < 1e15 ? Long.toString((long) number) : primitive.getAsString();
			} else {
				text = primitive.getAsString();
			}
		} else {
			text = null;
		}
		String type = rule.valueClass() == Boolean.class ? "true or false" : rule.valueClass() == Integer.class ? "an integer" : "a "
				+ rule.valueClass().getSimpleName();
		if (text == null) {
			return "Game rule '" + name + "' needs " + type + ", got " + raw + ".";
		}
		DataResult<T> result = rule.deserialize(text);
		Optional<T> value = result.result();
		if (value.isEmpty()) {
			String reason = result.error().map(e -> e.message()).orElse("invalid value");
			return "Game rule '" + name + "' cannot be " + raw + ": " + reason + " (it needs " + type + ", default "
					+ rule.serialize(rule.defaultValue()) + ").";
		}
		changes.add(new RuleChange<>(name, rule, value.get()));
		return null;
	}

	/** The current values of everything the request touches, in the shape of the tool's arguments. */
	private static JsonObject snapshot(IntegratedServer server, ServerLevel level, Request request, Holder<WorldClock> clock,
									   List<RuleChange<?>> changes, GameRules rules) {
		JsonObject json = new JsonObject();
		if (request.weather() != null) {
			WeatherData weather = server.getWeatherData();
			String state = weather.isThundering() && weather.isRaining() ? "thunder" : weather.isRaining() ? "rain" : "clear";
			json.addProperty("weather", state);
			int remaining = switch (state) {
				case "thunder" -> Math.min(positive(weather.getRainTime()), positive(weather.getThunderTime()));
				case "rain" -> positive(weather.getRainTime());
				default -> weather.getClearWeatherTime() > 0 ? weather.getClearWeatherTime() : positive(weather.getRainTime());
			};
			if (remaining > 0 && remaining < Integer.MAX_VALUE) {
				json.addProperty("weather_duration_ticks", remaining);
			}
		}
		if (clock != null) {
			json.addProperty("time_of_day", Math.floorMod(server.clockManager().getInstance(clock).totalTicks(), TICKS_PER_DAY));
		}
		if (request.difficulty() != null) {
			json.addProperty("difficulty", server.getWorldData().getDifficulty().getSerializedName());
		}
		if (!changes.isEmpty()) {
			JsonObject values = new JsonObject();
			for (RuleChange<?> change : changes) {
				Object value = rules.get(change.rule());
				if (value instanceof Boolean b) {
					values.addProperty(change.name(), b);
				} else if (value instanceof Number n) {
					values.addProperty(change.name(), n);
				} else {
					values.addProperty(change.name(), String.valueOf(value));
				}
			}
			json.add("game_rules", values);
		}
		return json;
	}

	private static int positive(int ticks) {
		return ticks > 0 ? ticks : Integer.MAX_VALUE;
	}
}
