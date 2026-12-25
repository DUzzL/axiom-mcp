package io.github.duzzl.axiommcp.integration;

import io.github.duzzl.axiommcp.world.BlockProblems;
import io.github.duzzl.axiommcp.world.BlockSpec;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import io.github.duzzl.axiommcp.world.Palette;
import io.github.duzzl.axiommcp.world.Suggest;
import io.github.duzzl.axiommcp.world.UnknownBlockException;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Resolves block specs, block lists and tags against Minecraft's block registry (vanilla only, no Axiom). The block
 * registry is frozen after startup, so these methods may run on any thread; tag contents come from the connected
 * server and are only complete once a world is loaded.
 */
public final class Blocks {
	private Blocks() {
	}

	/** @throws InvalidSpecException with close matches when the block or a property is unknown */
	public static BlockState resolve(BlockSpec spec) {
		Identifier id = Identifier.tryParse(spec.id());
		Optional<Block> block = id == null ? Optional.empty() : BuiltInRegistries.BLOCK.getOptional(id);
		if (block.isEmpty() || (!spec.id().equals("minecraft:air") && block.get() == net.minecraft.world.level.block.Blocks.AIR)) {
			throw new UnknownBlockException(spec.shortId(), false, () -> Suggest.closest(spec.id(), allBlockIds(), 5));
		}
		BlockState state = block.get().defaultBlockState();
		for (Map.Entry<String, String> entry : spec.properties().entrySet()) {
			Property<?> property = block.get().getStateDefinition().getProperty(entry.getKey());
			if (property == null) {
				String names = block.get().getStateDefinition().getProperties().stream().map(Property::getName).collect(Collectors.joining(", "));
				throw new InvalidSpecException("Block '" + spec.shortId() + "' has no property '" + entry.getKey() + "'. "
						+ (names.isEmpty() ? "It has no properties." : "Its properties: " + names + "."));
			}
			state = with(state, property, entry.getValue(), spec);
		}
		return state;
	}

	public static BlockState resolve(String text) {
		return resolve(BlockSpec.parse(text));
	}

	/** Resolves every palette entry; refuses with all unknown or invalid entries at once. */
	public static Palette<BlockState> resolve(Palette<BlockSpec> palette) {
		BlockProblems problems = new BlockProblems();
		Map<BlockSpec, BlockState> states = new HashMap<>();
		for (Palette.Entry<BlockSpec> entry : palette.entries()) {
			BlockSpec spec = entry.block();
			BlockState state = problems.attempt(spec.toString(), ignored -> resolve(spec));
			if (state != null) {
				states.put(spec, state);
			}
		}
		problems.throwIfAny();
		return palette.map(states::get);
	}

	/**
	 * Parses and resolves a palette argument; refuses with every malformed, unknown or invalid entry at once.
	 */
	public static Palette<BlockState> resolvePalette(com.google.gson.JsonElement element, long seed) {
		BlockProblems problems = new BlockProblems();
		List<Palette.Entry<BlockSpec>> specs = BlockSpec.parsePaletteEntries(element, problems);
		List<Palette.Entry<BlockState>> states = new ArrayList<>(specs.size());
		for (Palette.Entry<BlockSpec> entry : specs) {
			BlockState state = problems.attempt(entry.block().toString(), ignored -> resolve(entry.block()));
			if (state != null) {
				states.add(new Palette.Entry<>(state, entry.weight()));
			}
		}
		problems.throwIfAny();
		return new Palette<>(states, seed);
	}

	/**
	 * Resolves block strings (each distinct string once); refuses with all unknown or invalid strings at once.
	 *
	 * @return the state for every input string
	 */
	public static Map<String, BlockState> resolveAll(Collection<String> texts) {
		BlockProblems problems = new BlockProblems();
		Map<String, BlockState> states = new LinkedHashMap<>();
		for (String text : texts) {
			if (!states.containsKey(text)) {
				BlockState state = problems.attempt(text, Blocks::resolve);
				if (state != null) {
					states.put(text, state);
				}
			}
		}
		problems.throwIfAny();
		return states;
	}

	private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value, BlockSpec spec) {
		Optional<T> parsed = property.getValue(value);
		if (parsed.isEmpty()) {
			String allowed = property.getPossibleValues().stream().map(property::getName).collect(Collectors.joining(", "));
			throw new InvalidSpecException("Block '" + spec.shortId() + "': property '" + property.getName() + "' cannot be '" + value
					+ "'. Allowed: " + allowed + ".");
		}
		return state.setValue(property, parsed.get());
	}

	/** "stone" or "oak_stairs[facing=east,half=bottom,...]" (all properties, short id). */
	public static String name(BlockState state) {
		String id = BlockSpec.shortId(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
		if (state.getProperties().isEmpty()) {
			return id;
		}
		StringBuilder builder = new StringBuilder(id).append('[');
		boolean first = true;
		for (Property<?> property : state.getProperties()) {
			if (!first) {
				builder.append(',');
			}
			first = false;
			builder.append(property.getName()).append('=').append(valueName(state, property));
		}
		return builder.append(']').toString();
	}

	/** Short block id without properties. */
	public static String id(BlockState state) {
		return id(state.getBlock());
	}

	public static String id(Block block) {
		return BlockSpec.shortId(BuiltInRegistries.BLOCK.getKey(block).toString());
	}

	public static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
		return property.getName(state.getValue(property));
	}

	/** Copies every property the target also has from {@code from} (stair facing, slab type, axis, ...). */
	public static BlockState copyProperties(BlockState from, BlockState to) {
		BlockState result = to;
		for (Property<?> property : from.getProperties()) {
			if (result.hasProperty(property)) {
				result = copy(from, result, property);
			}
		}
		return result;
	}

	private static <T extends Comparable<T>> BlockState copy(BlockState from, BlockState to, Property<T> property) {
		return to.setValue(property, from.getValue(property));
	}

	public static Set<String> allBlockIds() {
		Set<String> ids = new HashSet<>();
		for (Identifier id : BuiltInRegistries.BLOCK.keySet()) {
			ids.add(id.toString());
		}
		return ids;
	}

	/**
	 * A predicate for a list of conditions: block ids ("stone", any state), block states with some properties
	 * ("oak_stairs[half=top]" matches only those values) and tags ("#minecraft:logs", "#leaves").
	 */
	public static Predicate<BlockState> matcher(List<String> conditions) {
		Set<Block> anyState = new HashSet<>();
		List<Predicate<BlockState>> others = new ArrayList<>();
		BlockProblems problems = new BlockProblems();
		for (String raw : conditions) {
			String text = raw.trim().toLowerCase(Locale.ROOT);
			if (text.startsWith("#")) {
				HolderSet.Named<Block> tag = problems.attempt(text, t -> tag(t.substring(1)));
				if (tag == null) {
					continue;
				}
				Set<Block> members = new HashSet<>();
				for (Holder<Block> holder : tag) {
					members.add(holder.value());
				}
				anyState.addAll(members);
				continue;
			}
			BlockSpec spec = problems.attempt(text, BlockSpec::parse);
			BlockState state = spec == null ? null : problems.attempt(text, ignored -> resolve(spec));
			if (state == null) {
				continue;
			}
			if (spec.properties().isEmpty()) {
				anyState.add(state.getBlock());
			} else {
				Map<Property<?>, Comparable<?>> required = new HashMap<>();
				for (String name : spec.properties().keySet()) {
					Property<?> property = state.getBlock().getStateDefinition().getProperty(name);
					required.put(property, state.getValue(property));
				}
				Block block = state.getBlock();
				others.add(candidate -> {
					if (candidate.getBlock() != block) {
						return false;
					}
					for (Map.Entry<Property<?>, Comparable<?>> entry : required.entrySet()) {
						if (!candidate.getValue(entry.getKey()).equals(entry.getValue())) {
							return false;
						}
					}
					return true;
				});
			}
		}
		problems.throwIfAny();
		if (others.isEmpty()) {
			return state -> anyState.contains(state.getBlock());
		}
		return state -> {
			if (anyState.contains(state.getBlock())) {
				return true;
			}
			for (Predicate<BlockState> predicate : others) {
				if (predicate.test(state)) {
					return true;
				}
			}
			return false;
		};
	}

	/** @param name tag name without '#', namespace optional */
	public static HolderSet.Named<Block> tag(String name) {
		Identifier id = Identifier.tryParse(name.contains(":") ? name : "minecraft:" + name);
		if (id == null) {
			throw new InvalidSpecException("'#" + name + "' is not a valid tag name");
		}
		Optional<HolderSet.Named<Block>> tag = BuiltInRegistries.BLOCK.get(TagKey.create(Registries.BLOCK, id));
		if (tag.isEmpty()) {
			throw new UnknownBlockException(name, true, () -> {
				Set<String> names = BuiltInRegistries.BLOCK.getTags().map(t -> t.key().location().toString()).collect(Collectors.toSet());
				return Suggest.closest(id.toString(), names, 5);
			});
		}
		return tag.get();
	}

	/** The tags of a block, short names ("logs", "mineable/axe"). */
	public static List<String> tagsOf(Block block) {
		return block.builtInRegistryHolder().tags().map(tag -> BlockSpec.shortId(tag.location().toString())).sorted().toList();
	}
}
