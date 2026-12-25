package io.github.duzzl.axiommcp.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.axiom.AsyncChunkProvider;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import com.moulberry.axiom.custom_blocks.CustomBlockState;
import com.moulberry.axiom.mask.LuaHelper;
import com.moulberry.axiom.render.regions.ChunkedBlockRegion;
import com.moulberry.axiom.tools.script_brush.ScriptArgument;
import com.moulberry.axiom.tools.script_brush.ScriptBrushPresets;
import com.moulberry.axiom.utils.BlockHelper;
import io.github.duzzl.axiommcp.lua.ColumnHeights;
import io.github.duzzl.axiommcp.lua.LuaArgs;
import io.github.duzzl.axiommcp.lua.LuaMacros;
import io.github.duzzl.axiommcp.lua.LuaSandbox;
import io.github.duzzl.axiommcp.lua.LuaText;
import io.github.duzzl.axiommcp.world.Box;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Shape;
import io.github.duzzl.mcpcore.jobs.JobContext;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaFunction;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.ThreeArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.Map;
import java.util.Set;

/**
 * Runs Lua scripts against the world (run_lua) in our sandbox ({@link LuaSandbox}): interpreted, interruptible, off
 * the client thread.
 *
 * <p>The script API is Axiom's: the pure functions (isSolid, isBlockTagged, noise, block properties, colours) are the
 * ones Axiom's {@code LuaHelper.initializeGeneric} creates. The functions that read the world or the selection, and
 * setBlock, are ours, because Axiom's read the live client level, which is only safe on the client thread: our reads
 * go through Axiom's {@link AsyncChunkProvider} (copies of chunk sections), writes are collected and committed once.
 */
public final class LuaAdapter {
	private static final Duration CLIENT_TIMEOUT = Duration.ofSeconds(30);
	private static final long BATCH = 131_072;
	/** Distinct chunk sections one run may read (each is a copy of up to a few KB). */
	static final int MAX_SECTIONS = 16_384;
	/** Selection positions copied for isSelected. */
	static final long MAX_SELECTION_COPY = 4_000_000;
	static final int MAX_COLOUR_INDEX = 256;
	/**
	 * Functions of Axiom's script API that are replaced in the sandbox because Axiom's implementations read live client
	 * state or write directly to the world. World reads go through {@link AsyncChunkProvider},
	 * {@code getHighestBlockYAt} uses {@link ColumnHeights}, and writes are buffered; all other allowed API functions
	 * come directly from Axiom's {@code LuaHelper}.
	 */
	public static final Set<String> OURS = Set.of("getBlock", "getBlockState", "getHighestBlockYAt", "setBlock", "isSelected",
			"blocks", "x", "y", "z");
	/**
	 * The globals of Axiom's API that are copied into the sandbox: an allow-list of the pure functions and pose values
	 * documented in the Lua guide, so a function added by a later Axiom version (one that writes, reads live client
	 * state, or exposes a library table) never appears in run_lua automatically. The game test fails when Axiom creates
	 * a name that is neither here nor in {@link #OURS}.
	 */
	public static final Set<String> AXIOM_ALLOWED = Set.of("isSolid", "isBlockTagged", "getFluidBlockStateOrAir", "getSimplexNoise",
			"getVoronoiEdgeNoise", "getBlockProperty", "withBlockProperty", "getBlockRGB", "findClosestBlockToRGB", "player_x", "player_y",
			"player_z", "player_yaw", "player_pitch", "activeBlockState");
	private static final LuaValue X = LuaValue.valueOf("x");
	private static final LuaValue Y = LuaValue.valueOf("y");
	private static final LuaValue Z = LuaValue.valueOf("z");

	private static volatile LuaTable readOnlyBlocks;
	private static volatile Map<String, String> presets;

	private LuaAdapter() {
	}

	/**
	 * One run.
	 *
	 * @param shape        positions for per_block mode (null in once mode)
	 * @param anchor       x, y, z for once mode (null in per_block mode)
	 * @param maxPositions limit for per_block positions
	 */
	public record Run(String source, Shape shape, int[] anchor, JsonObject args, EditEngine.Options options, long maxInstructions,
					  int maxSeconds, int maxBlocks, long maxPositions, String description) {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Presets and macros

	/** Axiom's built-in script presets, name to source. */
	public static Map<String, String> presets() {
		Map<String, String> cached = presets;
		if (cached == null) {
			Map<String, String> map = new LinkedHashMap<>();
			for (Map.Entry<String, CompoundTag> entry : ScriptBrushPresets.getDefaultPresets().entrySet()) {
				map.put(entry.getKey(), entry.getValue().getStringOr("Script", ""));
			}
			cached = java.util.Collections.unmodifiableMap(map);
			presets = cached;
		}
		return cached;
	}

	/** The argument macros of a source, for list_lua_presets: name, type, default, min, max. */
	public static JsonArray describeMacros(String source) {
		JsonArray list = new JsonArray();
		for (LuaMacros.Macro macro : LuaMacros.find(source)) {
			if (!macro.isArgument()) {
				continue;
			}
			ScriptArgument argument = ScriptArgument.parse(macro.id(), macro.args());
			if (argument == null) {
				continue;
			}
			JsonObject json = new JsonObject();
			json.addProperty("name", argument.name);
			json.addProperty("type", argument.type.name().toLowerCase(Locale.ROOT));
			json.addProperty("default", defaultText(argument));
			List<String> values = macro.values();
			if (values.size() >= 2) {
				json.addProperty("min", values.get(1));
			}
			if (values.size() >= 3) {
				json.addProperty("max", values.get(2));
			}
			list.add(json);
		}
		return list;
	}

	private static String defaultText(ScriptArgument argument) {
		if (argument.type == ScriptArgument.Type.BLOCK_STATE && argument.value instanceof CustomBlockState state) {
			return Blocks.name(state.getVanillaState());
		}
		return String.valueOf(argument.value);
	}

	/**
	 * Replaces the macros of a source by Lua literals. Values come from Axiom's own macro parser
	 * ({@link ScriptArgument#parse}, {@link ScriptArgument#toLuaString}); {@code overrides} (by macro name) replace
	 * the defaults.
	 */
	public static String expandMacros(String source, JsonObject overrides) {
		Set<String> used = new java.util.HashSet<>();
		String expanded = LuaMacros.expand(source, macro -> {
			ScriptArgument argument = ScriptArgument.parse(macro.id(), macro.args());
			if (argument == null) {
				throw new InvalidSpecException("Cannot read macro " + macro.text());
			}
			JsonElement override = overrides == null ? null : overrides.get(argument.name);
			if (override != null && !override.isJsonNull()) {
				used.add(argument.name);
				argument.value = overrideValue(argument, macro, override);
			}
			return argument.toLuaString();
		});
		if (overrides != null) {
			for (String name : overrides.keySet()) {
				if (!used.contains(name)) {
					List<String> names = new ArrayList<>();
					for (LuaMacros.Macro macro : LuaMacros.find(source)) {
						if (macro.isArgument() && macro.name() != null) {
							names.add(macro.name());
						}
					}
					throw new InvalidSpecException("The script has no macro named '" + name + "'"
							+ (names.isEmpty() ? " (it has no argument macros; use args instead)." : ". Its macros: " + String.join(", ", names) + "."));
				}
			}
		}
		return expanded;
	}

	private static Object overrideValue(ScriptArgument argument, LuaMacros.Macro macro, JsonElement value) {
		try {
			return switch (argument.type) {
				case INT -> {
					double number = value.getAsDouble();
					if (number != Math.rint(number)) {
						throw new InvalidSpecException("Macro " + argument.name + " needs a whole number, got " + value);
					}
					checkRange(argument.name, macro, number);
					yield (int) number;
				}
				case FLOAT -> {
					double number = value.getAsDouble();
					checkRange(argument.name, macro, number);
					yield (float) number;
				}
				case BOOLEAN -> value.getAsBoolean();
				case BLOCK_STATE -> (CustomBlockState) (Object) Blocks.resolve(value.getAsString());
			};
		} catch (InvalidSpecException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new InvalidSpecException("Macro " + argument.name + " has an invalid value " + value + " for type "
					+ argument.type.name().toLowerCase(Locale.ROOT));
		}
	}

	private static void checkRange(String name, LuaMacros.Macro macro, double value) {
		List<String> values = macro.values();
		Double min = values.size() >= 2 ? parse(values.get(1)) : null;
		Double max = values.size() >= 3 ? parse(values.get(2)) : null;
		if ((min != null && value < min) || (max != null && value > max)) {
			throw new InvalidSpecException("Macro " + name + " must be between " + values.get(1) + " and " + values.get(2) + ", got " + value);
		}
	}

	private static Double parse(String text) {
		try {
			return Double.parseDouble(text.trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Running

	/** Everything taken from the client thread before the script starts. */
	private record Setup(Globals axiomApi, AsyncChunkProvider world, int minY, int maxY) {
	}

	public static JsonObject run(Run run, JobContext context) throws Exception {
		AxiomBridge.requireReady();
		boolean once = run.anchor() != null;
		Setup setup = ClientThread.call(() -> {
			AxiomBridge.requireWorldNow();
			Globals api = new Globals();
			LuaHelper.initializeGeneric(api, null);
			if (readOnlyBlocks == null) {
				readOnlyBlocks = LuaSandbox.readOnlyCopy(api.get("blocks"));
			}
			var level = Minecraft.getInstance().level;
			return new Setup(api, new AsyncChunkProvider(level), level.getMinY(), level.getMaxY());
		}, CLIENT_TIMEOUT);
		if (context != null) {
			context.checkCancelled();
		}

		int[] positions = once ? null : candidates(run, context);
		if (context != null) {
			context.progress(0.1, once ? "Running the script" : "Running the script on " + positions.length / 3 + " positions");
		}

		Writes writes = new Writes(setup.minY(), setup.maxY(), run.maxBlocks());
		Snapshot snapshot = new Snapshot(setup.world(), setup.minY(), setup.maxY());
		LuaSandbox sandbox = new LuaSandbox(LuaSandbox.Limits.DEFAULT
				.withMaxInstructions(run.maxInstructions())
				.withWallTimeout(Duration.ofSeconds(run.maxSeconds()))
				.withWorkerGraceTimeout(Duration.ofSeconds(2)));
		long[] ran = {0};
		// The script runs on a thread of its own, which reads the world (isSelected) for this job.
		LevelPin pin = LevelPin.current();
		LuaSandbox.Result result = sandbox.execute(run.source(),
				globals -> install(globals, setup, snapshot, writes, run.args(), pin),
				(globals, chunk) -> once
						? runOnce(globals, chunk, run.anchor(), writes, ran)
						: runPerBlock(globals, chunk, positions, writes, ran, context));
		if (!result.isSuccess()) {
			if (result.status() == LuaSandbox.Status.CANCELLED && context != null) {
				context.checkCancelled();
			}
			throw new InvalidSpecException(LuaText.failureMessage(result.status().name().toLowerCase(Locale.ROOT).replace('_', ' '),
					result.error(), result.output()));
		}
		if (context != null) {
			context.checkCancelled();
			context.progress(0.85, "Committing " + writes.region.count() + " blocks");
		}

		JsonObject json;
		if (writes.region.isEmpty()) {
			json = new JsonObject();
			json.addProperty("changed_blocks", 0);
			json.addProperty("note", "The script placed no blocks. No history entry was created.");
		} else {
			// In per_block mode the mask already chose the positions the script ran on; writes it makes elsewhere
			// (setBlock next to the position, e.g. tall plants) must not be filtered by it again.
			EditEngine.Options options = run.options();
			if (!once && options.mask() != null) {
				options = new EditEngine.Options(null, options.keepExisting(), options.replaceOnly(), options.dryRun(), options.updateBlocks(),
						options.label());
			}
			json = GeometryAdapter.commitRegion(writes.region, 0, 0, 0, null, options, run.description(), run.maxBlocks(), context);
		}
		JsonObject lua = new JsonObject();
		lua.addProperty("mode", once ? "once" : "per_block");
		if (!once) {
			lua.addProperty("positions", positions.length / 3);
		}
		lua.addProperty("script_runs", ran[0]);
		lua.addProperty("blocks_written", writes.region.count());
		if (writes.outside > 0) {
			lua.addProperty("writes_outside_build_height_dropped", writes.outside);
		}
		lua.addProperty("instructions", result.instructionsExecuted());
		lua.addProperty("elapsed_ms", result.elapsedNanos() / 1_000_000);
		lua.addProperty("sections_read", snapshot.sections.size());
		if (!result.output().isEmpty()) {
			lua.addProperty("output", result.output());
			io.github.duzzl.axiommcp.mcp.Conventions.markUntrusted(json);
		}
		json.add("lua", lua);
		return json;
	}

	/** The per_block positions: shape, build height, mask; refuses unloaded chunks. Client thread in batches. */
	private static int[] candidates(Run run, JobContext context) throws Exception {
		IntArrayList list = new IntArrayList();
		long[] unloaded = {0};
		AxiomMasks.Compiled[] mask = new AxiomMasks.Compiled[1];
		Shape shape = run.shape();
		List<Box> parts = shape.bounds().split(BATCH);
		for (int i = 0; i < parts.size(); i++) {
			if (context != null) {
				context.checkCancelled();
				context.progress(0.08 * i / parts.size(), "Collecting positions");
			}
			Box part = parts.get(i);
			ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				WorldReader reader = WorldReader.current();
				if (run.options().mask() != null && mask[0] == null) {
					mask[0] = AxiomMasks.compile(run.options().mask(), reader.level());
				}
				for (int x = part.minX(); x <= part.maxX(); x++) {
					for (int z = part.minZ(); z <= part.maxZ(); z++) {
						if (!reader.isLoaded(x, z)) {
							for (int y = part.minY(); y <= part.maxY(); y++) {
								if (shape.contains(x, y, z)) {
									unloaded[0]++;
								}
							}
							continue;
						}
						for (int y = Math.max(part.minY(), reader.minY()); y <= Math.min(part.maxY(), reader.maxY()); y++) {
							if (!shape.contains(x, y, z) || (mask[0] != null && !mask[0].test(x, y, z))) {
								continue;
							}
							if (list.size() / 3 >= run.maxPositions()) {
								throw new InvalidSpecException("The target has more than " + run.maxPositions() + " positions for a per_block "
										+ "script (limits.maxReadVolume). Use a smaller target or a mask.");
							}
							list.add(x);
							list.add(y);
							list.add(z);
						}
					}
				}
				return null;
			}, CLIENT_TIMEOUT);
		}
		if (unloaded[0] > 0) {
			throw new InvalidSpecException(unloaded[0] + " of the target positions are in chunks the client has not loaded (outside the "
					+ "render distance), so nothing was changed. Move the player closer or make the target smaller.");
		}
		return list.toIntArray();
	}

	/**
	 * The user's selection for isSelected, read on the client thread when the script first asks (Lua worker thread).
	 * Null when nothing is selected.
	 */
	private static Shape selectionNow(LevelPin pin) {
		try {
			Callable<Shape> read = () -> ClientThread.call(() -> {
				AxiomBridge.requireWorldNow();
				SelectionBuffer buffer = Selection.getSelectionBuffer();
				return buffer == null || buffer.isEmpty() ? null : copySelection(buffer);
			}, CLIENT_TIMEOUT);
			return pin == null ? read.call() : pin.call(read);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw LuaSandbox.abort("isSelected: the run was cancelled while reading the selection");
		} catch (Exception e) {
			throw LuaSandbox.abort("isSelected: " + io.github.duzzl.mcpcore.jobs.Job.errorText(e));
		}
	}

	/** Copies the selection for isSelected (the live selection may only be read on the client thread). */
	private static Shape copySelection(SelectionBuffer buffer) {
		BlockPos min = buffer.min();
		BlockPos max = buffer.max();
		Box bounds = new Box(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
		if (buffer instanceof SelectionBuffer.AABB) {
			return Shape.box(bounds);
		}
		if (buffer.size() > MAX_SELECTION_COPY) {
			throw new InvalidSpecException("The user's selection has " + buffer.size() + " blocks; isSelected supports at most "
					+ MAX_SELECTION_COPY + ". Remove isSelected from the script or select less.");
		}
		LongOpenHashSet set = new LongOpenHashSet((int) buffer.size());
		buffer.forEach((x, y, z) -> set.add(BlockPos.asLong(x, y, z)));
		return new Shape() {
			@Override
			public Box bounds() {
				return bounds;
			}

			@Override
			public boolean contains(int x, int y, int z) {
				return set.contains(BlockPos.asLong(x, y, z));
			}

			@Override
			public String describe() {
				return "selection";
			}
		};
	}

	private static LuaValue runOnce(Globals globals, LuaFunction chunk, int[] anchor, Writes writes, long[] ran) {
		setPosition(globals, anchor[0], anchor[1], anchor[2]);
		ran[0]++;
		LuaValue value = chunk.call();
		BlockState state = returnedState(value, "once");
		if (state != null) {
			writes.put(anchor[0], anchor[1], anchor[2], state);
		}
		return LuaValue.NIL;
	}

	private static LuaValue runPerBlock(Globals globals, LuaFunction chunk, int[] positions, Writes writes, long[] ran,
										JobContext context) {
		int count = positions.length / 3;
		for (int i = 0; i < count; i++) {
			int x = positions[i * 3];
			int y = positions[i * 3 + 1];
			int z = positions[i * 3 + 2];
			setPosition(globals, x, y, z);
			ran[0]++;
			BlockState state = returnedState(chunk.call(), "per_block");
			if (state != null) {
				writes.put(x, y, z, state);
			}
			if (context != null && (i & 0x3FFF) == 0) {
				context.progress(0.1 + 0.75 * i / count, "Ran the script on " + i + " of " + count + " positions");
			}
		}
		return LuaValue.NIL;
	}

	private static void setPosition(Globals globals, int x, int y, int z) {
		globals.rawset(X, LuaValue.valueOf(x));
		globals.rawset(Y, LuaValue.valueOf(y));
		globals.rawset(Z, LuaValue.valueOf(z));
	}

	/** A script's return value: nil keeps the block, a whole number is a block or state id. */
	private static BlockState returnedState(LuaValue value, String mode) {
		if (value.isnil()) {
			return null;
		}
		if (!isIntId(value)) {
			throw new LuaError(mode + " scripts must return a block id (an integer such as blocks.stone) or nil, got "
					+ value.typename() + " " + value.tojstring());
		}
		BlockState state = LuaHelper.internalIdToState(value.toint());
		if (state == null) {
			throw new LuaError("the script returned " + value.toint() + ", which is not a block id");
		}
		return state;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// API

	/** Installs Axiom's API into the sandbox globals, with our thread-safe world access. Lua worker thread. */
	private static void install(Globals globals, Setup setup, Snapshot snapshot, Writes writes, JsonObject args, LevelPin pin) {
		Globals api = setup.axiomApi();
		LuaValue key = LuaValue.NIL;
		while (true) {
			Varargs next = api.next(key);
			key = next.arg1();
			if (key.isnil()) {
				break;
			}
			if (key.isstring() && AXIOM_ALLOWED.contains(key.tojstring())) {
				globals.set(key, next.arg(2));
			}
		}
		setPosition(globals, 0, 0, 0);
		globals.set("blocks", readOnlyBlocks);
		globals.set("args", LuaArgs.toLua(args));

		LuaValue axiomWithProperty = api.get("withBlockProperty");
		globals.set("withBlockProperty", new VarArgFunction() {
			@Override
			public Varargs onInvoke(Varargs arguments) {
				stateOf(arguments.arg1(), "withBlockProperty");
				return axiomWithProperty.invoke(arguments);
			}
		});
		LuaValue axiomClosest = api.get("findClosestBlockToRGB");
		globals.set("findClosestBlockToRGB", new VarArgFunction() {
			@Override
			public Varargs onInvoke(Varargs arguments) {
				LuaValue index = arguments.arg(3);
				if (!index.isnil() && index.todouble() > MAX_COLOUR_INDEX) {
					throw new LuaError("findClosestBlockToRGB: index must be at most " + MAX_COLOUR_INDEX);
				}
				return axiomClosest.invoke(arguments);
			}
		});

		globals.set("getBlock", new ThreeArgFunction() {
			@Override
			public LuaValue call(LuaValue x, LuaValue y, LuaValue z) {
				BlockState state = snapshot.get(coordinate(x, "getBlock", "x"), coordinate(y, "getBlock", "y"), coordinate(z, "getBlock", "z"));
				return LuaValue.valueOf(LuaHelper.blockToInternalId(state.getBlock()));
			}
		});
		globals.set("getBlockState", new ThreeArgFunction() {
			@Override
			public LuaValue call(LuaValue x, LuaValue y, LuaValue z) {
				BlockState state = snapshot.get(coordinate(x, "getBlockState", "x"), coordinate(y, "getBlockState", "y"),
						coordinate(z, "getBlockState", "z"));
				return LuaValue.valueOf(LuaHelper.stateToInternalId(state));
			}
		});
		globals.set("getHighestBlockYAt", new TwoArgFunction() {
			@Override
			public LuaValue call(LuaValue x, LuaValue z) {
				return LuaValue.valueOf(snapshot.highest(coordinate(x, "getHighestBlockYAt", "x"), coordinate(z, "getHighestBlockYAt", "z")));
			}
		});
		globals.set("setBlock", new VarArgFunction() {
			@Override
			public Varargs onInvoke(Varargs arguments) {
				int x = coordinate(arguments.arg(1), "setBlock", "x");
				int y = coordinate(arguments.arg(2), "setBlock", "y");
				int z = coordinate(arguments.arg(3), "setBlock", "z");
				writes.put(x, y, z, stateOf(arguments.arg(4), "setBlock"));
				return LuaValue.NONE;
			}
		});
		globals.set("isSelected", new ThreeArgFunction() {
			/** The user's selection, copied on the first call (null: nothing is selected, every position counts). */
			private Shape selection;
			private boolean copied;

			@Override
			public LuaValue call(LuaValue x, LuaValue y, LuaValue z) {
				int bx = coordinate(x, "isSelected", "x");
				int by = coordinate(y, "isSelected", "y");
				int bz = coordinate(z, "isSelected", "z");
				if (!copied) {
					selection = selectionNow(pin);
					copied = true;
				}
				return LuaValue.valueOf(selection == null || selection.contains(bx, by, bz));
			}
		});
	}

	/** A coordinate argument: a number, rounded down. */
	static int coordinate(LuaValue value, String function, String name) {
		if (value.type() != LuaValue.TNUMBER) {
			throw new LuaError(function + ": " + name + " must be a number, got " + value.typename());
		}
		double number = Math.floor(value.todouble());
		if (Math.abs(number) > 30_000_000) {
			throw new LuaError(function + ": " + name + " = " + number + " is outside the world");
		}
		return (int) number;
	}

	/** A whole number in the int range (ids outside it must not wrap around to another block). */
	static boolean isIntId(LuaValue value) {
		if (value.type() != LuaValue.TNUMBER) {
			return false;
		}
		double number = value.todouble();
		return number == Math.rint(number) && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE;
	}

	/** A block or state id argument. */
	static BlockState stateOf(LuaValue value, String function) {
		if (!isIntId(value)) {
			throw new LuaError(function + ": the block must be an id such as blocks.stone, got " + value.typename()
					+ (value.isnil() ? " (a misspelled blocks.<name> is nil)" : ""));
		}
		BlockState state = LuaHelper.internalIdToState(value.toint());
		if (state == null) {
			throw new LuaError(function + ": " + value.toint() + " is not a block id");
		}
		return state;
	}

	/** Collected writes; the last write to a position wins. Lua worker thread only. */
	static final class Writes {
		final ChunkedBlockRegion region = new ChunkedBlockRegion();
		final int minY;
		final int maxY;
		final int maxBlocks;
		long calls;
		long outside;

		Writes(int minY, int maxY, int maxBlocks) {
			this.minY = minY;
			this.maxY = maxY;
			this.maxBlocks = maxBlocks;
		}

		void put(int x, int y, int z, BlockState state) {
			if (y < minY || y > maxY) {
				outside++;
				return;
			}
			region.addBlock(x, y, z, state);
			if ((++calls & 0x3FF) == 0 && region.count() > maxBlocks) {
				throw LuaSandbox.abort("The script wrote more than " + maxBlocks + " blocks (limits.maxBlocksPerEdit); nothing was "
						+ "changed. Use a smaller area or split the work.");
			}
		}
	}

	/**
	 * World reads for the script: Axiom's AsyncChunkProvider (lazily copied chunk sections, usable from one worker
	 * thread), limited to {@link #MAX_SECTIONS} sections. Unloaded chunks read as void air.
	 */
	static final class Snapshot {
		private final AsyncChunkProvider world;
		private final int minY;
		private final int maxY;
		final LongOpenHashSet sections = new LongOpenHashSet();
		private long lastSection = Long.MIN_VALUE;

		private final ColumnHeights<BlockState> heights;

		Snapshot(AsyncChunkProvider world, int minY, int maxY) {
			this.world = world;
			this.minY = minY;
			this.maxY = maxY;
			this.heights = new ColumnHeights<>(minY, maxY, this::get, BlockHelper::hasCollision,
					state -> state.is(net.minecraft.world.level.block.Blocks.VOID_AIR));
		}

		BlockState get(int x, int y, int z) {
			if (y >= minY && y <= maxY) {
				long section = BlockPos.asLong(x >> 4, y >> 4, z >> 4);
				if (section != lastSection) {
					lastSection = section;
					if (sections.add(section) && sections.size() > MAX_SECTIONS) {
						throw LuaSandbox.abort("The script read more than " + MAX_SECTIONS + " chunk sections (about "
								+ MAX_SECTIONS * 4096L + " blocks); read a smaller area.");
					}
				}
			}
			return world.get(x, y, z);
		}

		/**
		 * getHighestBlockYAt over our snapshot: the highest block of the column for which Axiom's
		 * {@code BlockHelper.hasCollision} is true (matching {@code isSolid}); see {@link ColumnHeights}. Reads go
		 * through {@link #get}, so they count against the section limit; an unloaded chunk reads as void air and is
		 * reported as an error.
		 */
		int highest(int x, int z) {
			return heights.highest(x, z);
		}
	}
}
