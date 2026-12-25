package io.github.duzzl.axiommcp.mcp;

import io.github.duzzl.mcpcore.McpRegistry;
import io.github.duzzl.mcpcore.Prompt;

import java.util.List;
import java.util.Map;

/**
 * MCP prompts with complete building workflows. Each prompt renders one user message that names the real
 * tools step by step. Tool names are written in backticks (and only tool names), so a unit test can check that every
 * one exists. All arguments are optional: a missing one tells the model to decide itself.
 */
public final class BuildPrompts {
	public static final String TERRAFORM = "terraform_landscape";
	public static final String BUILD = "build_structure";
	public static final String DECORATE = "decorate_area";
	public static final String REVIEW = "review_build";
	public static final String CHANGE = "change_existing";
	public static final List<String> NAMES = List.of(TERRAFORM, BUILD, DECORATE, REVIEW, CHANGE);

	/** Longest argument value that is copied into a prompt; longer values are cut. */
	static final int MAX_ARGUMENT_LENGTH = 1000;

	private BuildPrompts() {
	}

	public static void register(McpRegistry registry) {
		registry.prompt(new Prompt(TERRAFORM, "Terraform a landscape",
				"Shape natural terrain (mountains, valleys, coasts, rivers, islands, canyons, meadows) with Axiom's brushes: "
						+ "inspect, plan, large forms, sculpt, smooth, roughen, water, paint, vegetation, review.",
				List.of(arg("request", "What the user wants, in their words (e.g. \"a snowy mountain range with a lake\")."),
						arg("center", "Centre of the area as \"x, z\" or \"x, y, z\". Default: in front of the player."),
						arg("size", "Rough size, e.g. \"160\" (blocks across) or \"200x120\". Default: about 128 across."),
						arg("theme", "Landscape type or mood, e.g. alpine, desert canyon, tropical island, rolling meadow, volcanic."),
						arg("water", "Water features, e.g. \"lake\", \"river to the sea\", \"none\". Default: decide from the theme.")),
				BuildPrompts::terraform));
		registry.prompt(new Prompt(BUILD, "Build a structure",
				"Design and build a structure (house, tower, castle, bridge, temple ...) that fits its site: inspect, plan, "
						+ "foundation, masses, roof, depth, materials, details, integration with the terrain, review.",
				List.of(arg("request", "What the user wants, in their words (e.g. \"a cosy fisherman's hut by the lake\")."),
						arg("kind", "What to build: house, tower, castle, bridge, temple, windmill, gate, ruin ..."),
						arg("style", "Architecture style: medieval, fantasy, rustic, modern, japanese, desert, nordic, ruins ..."),
						arg("location", "Where: \"x, y, z\" of the footprint centre, or a description. Default: in front of the player."),
						arg("size", "Rough footprint and height, e.g. \"small\", \"large\" or \"15x11, 3 storeys\".")),
				BuildPrompts::build));
		registry.prompt(new Prompt(DECORATE, "Decorate an area",
				"Bring an existing area to life: ground texture, paths, trees, rocks, plants, props and lights, scattered "
						+ "naturally with stamps, Lua presets and masks, without damaging what is already built.",
				List.of(arg("request", "What the user wants, in their words (e.g. \"make the village look lived-in\")."),
						arg("area", "The area: \"x1, z1, x2, z2\", a centre and radius, or a description. Default: around the player."),
						arg("theme", "Theme or biome feel: temperate forest, autumn, swamp, desert oasis, japanese garden, winter ..."),
						arg("density", "How full: sparse, normal or dense. Default: normal.")),
				BuildPrompts::decorate));
		registry.prompt(new Prompt(REVIEW, "Review a build",
				"Look at a finished or half-finished build from several angles, criticise it against a checklist, fix the "
						+ "worst problems one undoable edit at a time and compare before/after screenshots.",
				List.of(arg("area", "The build: \"x1, y1, z1, x2, y2, z2\", a centre and radius, or a description. Default: what the player looks at."),
						arg("focus", "What to look at most: silhouette, materials, terrain blending, details, interior, water ..."),
						arg("intent", "What the build is meant to be or feel like, so the review judges it against that.")),
				BuildPrompts::review));
		registry.prompt(new Prompt(CHANGE, "Change an existing build",
				"Change, extend or restyle something that already exists (the user's house, a village, a tree, the terrain next "
						+ "to a build) without damaging what should stay: read it, plan, protect, edit, verify block by block.",
				List.of(arg("request", "What should change, in the user's words (e.g. \"give the house a slate roof and a workshop\")."),
						arg("area", "The thing to change: \"x1, y1, z1, x2, y2, z2\", a centre and radius, or a description. Default: what the player looks at."),
						arg("keep", "What must not change (e.g. \"the garden\", \"the interior\"). Default: everything the request does not name.")),
				BuildPrompts::change));
	}

	private static Prompt.Argument arg(String name, String description) {
		return new Prompt.Argument(name, description, false);
	}

	/** The argument value, trimmed and cut, or null when it was not given. */
	static String value(Map<String, String> arguments, String name) {
		String value = arguments.get(name);
		if (value == null || value.isBlank()) {
			return null;
		}
		value = value.strip();
		return value.length() > MAX_ARGUMENT_LENGTH ? value.substring(0, MAX_ARGUMENT_LENGTH) + "..." : value;
	}

	private static void line(StringBuilder text, String label, String value, String fallback) {
		text.append("- ").append(label).append(": ").append(value != null ? value : fallback).append('\n');
	}

	private static final String SETUP = """
			## Before you start
			- Call `server_info`. If readiness says the world is not ready, stop and tell the user the reason (e.g. unpause \
			the game, open a singleplayer world, turn cheats on). Note the limits.
			- Call `get_context`: player position, what they look at, sea level, build height (min_y), selection. Write \
			down the current history_index: it is your restore point. Take every height (ground, water level, world \
			bottom) from get_context and get_heightmap; the guides' numbers assume the default overworld, and a superflat \
			world has only a few blocks of ground above the world bottom.
			- Read the guides if you have not yet: axiommcp://guide/building and axiommcp://guide/tools (resources/read), \
			plus the specific guides named below.
			- Edits only work in loaded chunks (within the player's view distance) and while the game is not paused. If the \
			requested area is far away, `teleport` next to it first, and back to the reported previous position at the end.
			- Every edit is one undo step. Prefer one idea per call, and undo a step that looks wrong instead of piling \
			fixes on top. Use dry_run=true for big or mask-heavy edits you are unsure about.
			- `screenshot` runs as a job: pass wait_seconds (e.g. 30) so the images come back in the same answer, or poll \
			`job_status`. A result with state "succeeded" is final (its job_id is only a reference); only state \
			"running" or "queued" needs job_status. Tools with dry_run accept a description argument for their history entry.
			""";

	private static final String FINISH = """
			## Finish
			- Remove your planning markers with `clear_annotations` and the uuids that `annotate` returned (without uuids it \
			also deletes the user's own annotations), and any selection you left (`select` with clear=true).
			- Summarize for the user: what you built and where (coordinates), the palettes used, what you would improve \
			next, and how to undo everything: `revert_to` with the restore point history_index you noted at the start \
			(or Axiom's own undo in the game).
			""";

	private static final String LOOK = """
			Camera poses for `screenshot`: for a subject centred at C with radius R, a 3/4 aerial view from \
			C + (1.6R, 0.9R, 1.6R) with look_at C; a second diagonal from the opposite side; an eye-level view (player \
			height 1.6 above the ground) from the approach direction at 2R; a low side view. Read the warnings of each \
			shot: a camera in an unloaded chunk (beyond the render distance, typical for big subjects far from the \
			player) shows only sky, and a camera inside a block or leaves shows black or leaves; move such poses closer \
			to the player or higher and shoot again. Use contact_sheet=true for 2-4 poses in one image (more tiles are \
			too small to judge), or single large shots for details; hide_hud and hide_annotations stay true. Add \
			time_of_day=12600 (low golden evening sun) once to judge depth and shadows. `top_down_map` with grid_step 16 \
			shows the layout and coordinates.""";

	static String terraform(Map<String, String> arguments) {
		StringBuilder text = new StringBuilder("Terraform a landscape in the user's singleplayer world with Axiom MCP.\n\n");
		text.append("## The brief\n");
		line(text, "Request", value(arguments, "request"), "not given: make a believable, beautiful landscape that suits the site");
		line(text, "Centre", value(arguments, "center"), "not given: about 40-80 blocks in front of the player, on loaded ground");
		line(text, "Size", value(arguments, "size"), "not given: about 128 blocks across (split bigger areas into tiles)");
		line(text, "Theme", value(arguments, "theme"), "not given: choose one that fits the biome around the site");
		line(text, "Water", value(arguments, "water"), "not given: decide from the theme (water at one level, never floating)");
		text.append('\n').append(SETUP).append("""
				Specific guides: axiommcp://guide/terrain (recipes), axiommcp://guide/masks, axiommcp://guide/palettes.

				## 1. Inspect
				- `get_heightmap` over the whole area (step 2-4, ignore leaves and foliage to see the real ground), then step 1 \
				where you will work in detail. Note the base ground level, the highest and lowest points and the sea level.
				- `top_down_map` of the area (grid_step 16, markers for your planned features) and `get_biomes`.
				- `analyze_blocks` on a slice of the ground: what the surface and subsoil are made of.
				- `screenshot` from 3 angles (see camera poses below) so you can compare at the end.

				## 2. Plan (write it down before the first edit)
				- One focal landform (a peak, a waterfall, a gorge) and 2-4 supporting ones; odd numbers, no symmetry.
				- Heights in blocks: mountains need a base at least 2.5x their height; hills 15-40 high. Water level for every \
				lake/river reach; rivers flow downhill and widen downstream.
				- Material zones per altitude and slope (pick from axiommcp://guide/palettes), and a stand-in block that does \
				not occur on the site (e.g. stone on grassland) so masks can find the new mass later.
				- Mark the key points with `annotate` (kind text or box) if it helps you keep track; note the returned uuids.

				## 3. Clear and prepare
				- Remove trees that would end up buried or floating: `clear` with only=["#minecraft:logs","#minecraft:leaves"] on \
				the affected box (or the Lua preset "Clear Foliage" via `run_lua`).

				## 4. Large forms (stand-in block)
				- `place_shape`: cone, supersphere or sphere with pivot_from_base=true, extend_to_ground=true and \
				metaball_range 4-10 so the mass melds into the ground; palette air carves basins, bays and valleys. With \
				metaball_range the padded box (each size axis + 4 x metaball_range) may hold at most 1,000,000 blocks: a \
				90x60x90 cone takes metaball_range 5 at most, larger masses are built from several shapes.
				- `elevation`: raise, lower or flatten with points (several points make a ridge or valley), radius up to 32, \
				amount, falloff smooth/circular, and heightmap stamps such as realworld/matterhorn or procedural/rocky.
				- `slope` for ramps and embankments; `draw_path` (curve catmull_rom, profile round) for ridges, and with palette \
				air for river beds and canyons (points at the surface; the cut is about as deep as its radius).
				- Take one `screenshot` and fix proportions now, while it is cheap.

				## 5. Medium forms
				- `sculpt` strokes (sphere brush radius 4-14, strength 0.3-1, many short strokes) to add crags and spurs \
				(mode add) or gullies that fork downhill (mode subtract).
				- `rock` for cliff bands and boulders that meld into the slope; `weld` to flare cliff bases, `melt` for notches.

				## 6. Smooth, then break it up again
				- `smooth` (strength about 2, fix_edges=true) along strokes with radius up to 32, or on region targets of at \
				most 150,000 positions (e.g. a 60x40x60 box); split bigger areas. 1-2 passes.
				- `roughen` (ratio 0.1-0.3) on rock and cliffs, `distort` (scale 12-20, strength 1.5-3) to remove geometric \
				regularity, `shatter` (mode carve, width 1) for cracks, `blend` where two materials meet.

				## 7. Water
				- `floodfill` from a point at the water surface with water=true, up=false, detect_leaks=true and a limit; if \
				it reports a leak, seal it (`fill`, `set_blocks`) and repeat. Never accept a leak.
				- `fluid_ball` for natural waterfalls, streams and lava flows; `run_operation` waterlog for slabs and stairs \
				at the shore.

				## 8. Paint
				- `paint_noise` over the stand-in with 3-6 blocks per zone (palette order = noise order, so neighbours in the \
				list should be similar), scale 8-20 for regions, scale_xyz like [16, 4, 16] for strata, surface_only=true for \
				thin skins. Masks pick the zone: angle (90 = flat top, 0 = wall), y bands, near(3)=water, sky.
				- `paint_gradient` for altitude tinting (from the valley to the peak), dither linear.
				- Soil on the stand-in mass: the slope-aware soil script from axiommcp://guide/lua (`run_lua`, per_block) gives \
				grass on gentle ground, dirt below it and bare rock on steep faces; or `replace` stone with grass_block \
				where mask "above=air & angle>=60".
				- Snow: place snow layers on exposed flat tops above the snow line (`fill` with palette snow and a mask like \
				"block=air & below=[stone,grass_block] & y>=SNOWLINE"), then `smooth_snow` over that box.
				- Optional: `set_biome` or `paint_biome` for grass, foliage and water tint.

				## 9. Vegetation and details
				- Trees: `list_blueprints`; if none fit, grow a forest with the tree script from axiommcp://guide/lua \
				(`run_lua`, mode once), or build one tree, `copy` it, `save_blueprint` it and scatter it with `stamp` \
				(random_yaw, random_flip, min_spacing, clustered [x, z] points). Thinner and smaller towards the tree line.
				- Ground cover: `list_lua_presets` shows each preset's mode. Grass is per_block: `run_lua` with a box target \
				and mask "block=air & below=grass_block". Flowers and Leafy Bushes are once presets: one `run_lua` per patch \
				or bush with an anchor on the ground (or the flower script from axiommcp://guide/lua for a whole area). Boulders with small `rock` dabs.

				## 10. Look, criticise, fix
				""").append(LOOK).append("""

				Check: silhouette from the side and above, a clear focal point, slopes that vary (gentle, steep, vertical), \
				at least three blocks on every large surface, noisy transitions instead of lines, level contained water, \
				foreground/midground/background in the main view, no leftover stand-in blocks (`analyze_blocks`, \
				`find_blocks`). Fix the worst problem first, take the same screenshots again, repeat once or twice.

				""").append(FINISH);
		return text.toString();
	}

	static String build(Map<String, String> arguments) {
		StringBuilder text = new StringBuilder("Design and build a structure in the user's singleplayer world with Axiom MCP.\n\n");
		text.append("## The brief\n");
		line(text, "Request", value(arguments, "request"), "not given: a building that fits the site and looks hand-made");
		line(text, "Kind", value(arguments, "kind"), "not given: choose from the request and the site");
		line(text, "Style", value(arguments, "style"), "not given: choose one that fits the biome (see the styles in the building guide)");
		line(text, "Location", value(arguments, "location"), "not given: a suitable spot 20-60 blocks in front of the player");
		line(text, "Size", value(arguments, "size"), "not given: medium (about 12-20 blocks across), human scale");
		text.append('\n').append(SETUP).append("""
				Specific guides: axiommcp://guide/palettes, axiommcp://guide/masks, axiommcp://guide/lua (stairs, domes, \
				weathering scripts).

				## 1. Inspect the site
				- `get_heightmap` (step 1) of the footprint plus a margin: slope, highest and lowest ground.
				- `screenshot` from the direction people will approach, and a 3/4 aerial view.
				- `analyze_blocks` and `get_biomes`: ground material and biome colours, so the palette fits.

				## 2. Plan (write it down)
				- Footprint with coordinates, number of storeys (4-5 blocks each, floors 1 thick), door 1x2 or 2x3 facing the \
				approach, ceilings 3-4 high, windows in rhythms, roof pitch (45 degrees default, steeper for fantasy, \
				shallower for rustic) with a 1-block overhang.
				- Palette per part: base course, wall body, trim/frame, roof, accent (axiommcp://guide/palettes); check unknown \
				blocks with `block_info`, find matching colours with `find_blocks_by_color` or `make_gradient`.
				- One asymmetric element (annexe, side tower, bay window) and one focal detail.
				- Mark the footprint with `annotate` (kind box) and note the returned uuid.

				## 3. Site and foundation
				- Clear vegetation in the footprint (`clear` with only logs/leaves/plants). Level the plot with `elevation` \
				(mode flatten, target_y) or build a stone plinth with `fill`; on slopes use terraces and retaining walls rather \
				than flattening everything. Pillars and foundations reach the ground with extend_to_ground (`place_shape`) or \
				extend_foundation (`stamp`).

				## 4. Masses and shell
				- `fill` with mode walls or outline for walls and floors, mode all for solid parts; a weighted palette with seed \
				textures walls from the start. Clear interiors with `clear`.
				- `place_shape` for towers (cylinder, hollow=true), domes (sphere, hollow, cutoff 0.5), cones and pyramids; \
				`revolve` a half profile for vases, fountains or onion domes; `twist` for spiral columns.
				- `draw_path` for beams, arches (curve catenary, inverted=true), bridges and buttresses; `draw_line` for \
				rafters and struts.
				- Check proportions with a `screenshot` before adding detail.

				## 5. Roof
				- Gables and hips from stairs and slabs (`set_blocks`, or a short `run_lua` loop per roof slope); curved roofs \
				and eaves with `draw_surface` (grid of control points, thickness 1); tower roofs with `place_shape` cone or \
				pyramid. Ridge caps in slabs, eave rows of upside-down stairs, chimneys above the ridge.

				## 6. Depth on every wall
				- Corner posts and pillars every 4-6 blocks, 1 block proud of the wall; repeat them with `array` (mode \
				translate) instead of placing each by hand. Upper storeys overhang 1 block.
				- Windows recessed 1 block with sills (upside-down stairs) and trapdoor shutters; doors in recessed arches.
				- Horizontal bands: plinth at the bottom, a string course of slabs between storeys.
				- `array` mode rotate for radial elements (battlements of round towers, rib vaults).

				## 7. Materials and weathering
				- `paint_noise` with surface_only=true on walls, `paint_gradient` from the dark base to lighter tops, `replace` \
				with type_replace to swap a whole wood or stone family, the weathering script from axiommcp://guide/lua \
				(`run_lua`) for cracked and mossy bricks. `autoshade` once at the end for baked light (works best on builds \
				of similar-coloured blocks).

				## 8. Details and interior
				- `set_blocks` for doors (both halves), lanterns, chains, signs, flower boxes, barrels, ladders; vines and moss \
				with `run_lua`. Interior: floors, stairs, furniture made of stairs/slabs/trapdoors, hidden light.
				- Signs or plaques with `draw_text` only where it fits the style.

				## 9. Integrate with the site
				- Paths to the door (`draw_path` profile flat, palette dirt_path/gravel/coarse_dirt, extend_to_ground), \
				fences, a garden; soften the seam between building and ground (`paint_noise` with coarse_dirt and moss, a few \
				bushes); trees and rocks around it (`stamp`, `rock`).

				## 10. Look, criticise, fix
				""").append(LOOK).append("""

				Check: player-scale test (doors, ceilings, stairs), no flat 10x10 wall, roof overhang and ridge, rhythm of \
				windows, three or more related blocks per surface, stair and fence shapes correct (`read_blocks` a corner; \
				`run_operation` update_blocks reconnects fences), the base meets the ground, nothing floating. Fix the worst \
				problem first; if a step made it worse, `undo` it.
				- If the user may want copies, offer to save it: `copy` then `save_blueprint`.

				""").append(FINISH);
		return text.toString();
	}

	static String decorate(Map<String, String> arguments) {
		StringBuilder text = new StringBuilder("Decorate an existing area in the user's singleplayer world with Axiom MCP.\n\n");
		text.append("## The brief\n");
		line(text, "Request", value(arguments, "request"), "not given: make the area feel natural and lived-in");
		line(text, "Area", value(arguments, "area"), "not given: about 64 blocks around the player");
		line(text, "Theme", value(arguments, "theme"), "not given: follow the biome and the buildings already there");
		line(text, "Density", value(arguments, "density"), "not given: normal (clusters with clearings, never a uniform carpet)");
		text.append('\n').append(SETUP).append("""
				Specific guides: axiommcp://guide/lua (presets, scatter scripts), axiommcp://guide/masks, \
				axiommcp://guide/palettes.

				## 1. Inspect
				- `top_down_map` and `get_heightmap` of the area; `get_biomes`.
				- `find_blocks` for what must be protected or reused: buildings (planks, bricks, glass), existing trees \
				(#minecraft:logs), water, paths. Note their clusters and bounds.
				- `screenshot` from 2-3 angles for the before/after comparison.

				## 2. Plan zones
				- Paths and open spaces first (they are the negative space), then clusters of trees, rock groups, gardens, \
				props. Groups of 3, 5, 7; vary spacing by 20-40 %; denser at edges and along water, open near the focal point.
				- Protection: masks such as "block != [#minecraft:planks, #minecraft:logs, glass, #minecraft:wool]" and \
				keep_existing=true so no edit overwrites buildings.

				## 3. Ground
				- `paint_noise` on the surface (surface_only=true, mask "block=grass_block" or the biome's ground) with 3-5 \
				blocks: grass_block, coarse_dirt, podzol, moss_block, rooted_dirt; scale 6-14.
				- Paths worn into the grass: `draw_path` (profile flat, radius 1-2, palette dirt_path/coarse_dirt/gravel, \
				extend_to_ground) through the plan's points, then `paint_noise` with mask \
				"block=grass_block & adjacent=dirt_path" for frayed edges.

				## 4. Trees and large plants
				- `list_blueprints` for tree and bush blueprints. If there are none, either run the forest script from \
				axiommcp://guide/lua (`run_lua`, mode once) or make 2-4 variants (one tree with `set_blocks` or `run_lua` at a \
				free spot, `copy` it, `save_blueprint`, then `clear` the original).
				- `stamp` with clustered [x, z] points (on the ground), random_yaw and random_flip, min_spacing 3-6, \
				keep_existing=true, per-blueprint weights (more of the common species, one dead or leaning tree). \
				Use dry_run=true first on a large point list.

				## 5. Rocks and terrain accents
				- Boulder groups with small `rock` strokes (radius 2-4, extend_to_ground) or small `place_shape` spheres \
				followed by `roughen`; mossy bases via `paint_noise` with mask "near(2)=grass_block".

				## 6. Small plants
				- `list_lua_presets` (check each preset's mode), then `run_lua` with preset Grass over a box and mask \
				"block=air & below=grass_block" (this per_block preset acts on the air above the ground); Flowers and Leafy \
				Bushes are once presets, so run them once per patch or bush with an anchor on the ground, or use the flower \
				script from the Lua guide for a whole area. Vines on walls with the Vines preset \
				or the vines script from the Lua guide. Reeds, lily pads and sugar cane only next to water (mask near(2)=water).

				## 7. Props and light
				- `set_blocks` for benches (stairs + trapdoors), wells, carts, crates and barrels, fences around fields, \
				lanterns on posts every 12-16 blocks (irregular), campfires with smoke; hide light sources in the design.
				- Optional: `set_biome`/`paint_biome` for a warmer or cooler tint; `spawn_display` for floating signs or \
				small scale models only when they fit.

				## 8. Look, criticise, fix
				""").append(LOOK).append("""

				Check: not uniform (clusters and clearings), paths read clearly, nothing placed on roofs, in water or in \
				doorways (`find_blocks` for leaves or plants where they should not be), buildings untouched, three detail \
				sizes (trees, bushes/rocks, flowers/props). Undo the step that went wrong rather than fixing by hand.

				""").append(FINISH);
		return text.toString();
	}

	static String review(Map<String, String> arguments) {
		StringBuilder text = new StringBuilder("Review a build in the user's singleplayer world with Axiom MCP: look at it, "
				+ "criticise it honestly, and fix the worst problems.\n\n");
		text.append("## The brief\n");
		line(text, "Build", value(arguments, "area"), "not given: find it from `get_context` (look target), `list_history` "
				+ "(recent edits and their descriptions) and a `top_down_map` around the player");
		line(text, "Focus", value(arguments, "focus"), "not given: everything, most visible problems first");
		line(text, "Intent", value(arguments, "intent"), "not given: infer it from the build and ask yourself what it should feel like");
		text.append('\n').append(SETUP).append("""
				Specific guide: the checklist in axiommcp://guide/building (sections 3-7 and 10).

				## 1. Establish the subject
				- Bounds of the build (min/max) and its centre C and radius R. `analyze_blocks` over the bounds for the \
				material mix; `top_down_map` with grid_step 8-16 for the layout.

				## 2. Take the review shots
				""").append(LOOK).append("""

				Take 4 poses in one `screenshot` call (contact_sheet=true, width 1280, height 720, wait_seconds 30), plus \
				single close-ups of the \
				entrance and one corner, and one shot from inside if it has an interior. Keep the exact poses: you will \
				reuse them after fixing.

				## 3. Criticise (write a ranked list)
				Go through each point and note concrete problems with coordinates:
				- Silhouette: interesting from the side and above, varied heights, no box or blob outline?
				- Focal point: is there one clear eye-catcher, and quieter supporting parts?
				- Scale: doors, ceilings, stairs, windows at player scale; mountains wide enough for their height?
				- Flatness: any plain 10x10 wall, 20x20 floor or single-block surface? Missing pillars, recesses, overhangs, \
				string courses, roof overhang?
				- Materials: 3-6 related blocks per surface, mixed with noise; no clashing accents; colours fit the biome?
				- Computer-made artifacts: straight 1:1 diagonals, perfect circles, even spacing, mirror symmetry in nature, \
				hard edges where a shape meets the ground.
				- Integration: foundation into the terrain, no floating blocks, paths leading to entrances.
				- Water: one level, contained, no leaks, no floating sources.
				- Details at three sizes; light sources hidden in the design.
				- Errors: wrong stair facing or broken fence/pane connections (`read_blocks` the spot), leftover stand-in \
				blocks or test blocks (`find_blocks`), planning markers or display entities still visible. Annotations \
				and displays you did not create in this session may be the user's: report them instead of removing them \
				(`clear_annotations` without uuids would delete every annotation in the dimension).
				Rank the problems by how much they hurt the main view; the top three get fixed now.

				## 4. Fix, one problem per edit
				- Fix the cause before the symptom (shape before colour). Typical fixes: `paint_noise` for flat colour, \
				`fill`/`set_blocks`/`array` for missing depth, `smooth`, `weld` or `blend` for hard seams, `distort` or \
				`roughen` for computer-made shapes, `run_operation` update_blocks for fence and stair shapes, `replace` \
				with type_replace for a clashing wood family, `floodfill` with detect_leaks for water.
				- Protect good parts with a mask; use dry_run when the blast radius is unclear.
				- After each fix take the same screenshot poses again and compare. If it got worse, `undo` it.

				## 5. Report
				- The ranked problem list, what you fixed (with history_index of each edit), before/after observations and \
				the remaining suggestions the user may want next.
				- Remove anything you added only for reviewing (`clear_annotations` with your own annotation uuids) and any \
				selection you left.
				- Tell the user the restore point: `revert_to` with the history_index you noted at the start undoes all fixes.
				""");
		return text.toString();
	}

	static String change(Map<String, String> arguments) {
		StringBuilder text = new StringBuilder("Change something that already exists in the user's singleplayer world with Axiom MCP.\n\n");
		text.append("## The brief\n");
		line(text, "Request", value(arguments, "request"), "not given: ask yourself what would improve it, and keep the changes modest");
		line(text, "Area", value(arguments, "area"), "not given: the build or place the player looks at (look_target in get_context)");
		line(text, "Keep unchanged", value(arguments, "keep"), "not given: everything the request does not name");
		text.append('\n').append(SETUP).append("""
				Specific guides: axiommcp://guide/building section 12 (working with existing builds), axiommcp://guide/masks, \
				axiommcp://guide/palettes.

				## 1. Read what is there
				- `read_blocks` of the part you will change (list format for small parts, layers for bigger ones), with \
				include_block_entities=true where chests, signs or banners are. Keep this as the "before" state.
				- `analyze_blocks` for the material mix, `find_blocks` for everything next to the change: fences, paths, \
				crops, lanterns, doors, chests. Read the whole footprint of anything you will add, not only the wall it \
				touches.
				- `screenshot` from 2-3 poses (note them) and `get_heightmap` around it.
				""").append(LOOK).append("""

				## 2. Plan
				- Write the list of changes with coordinates, and for each one what must stay unchanged next to it.
				- Reuse the build's own materials and proportions; restyle with `replace` (type_replace=true keeps stair, \
				slab and log shapes; copy_properties=true for ordinary swaps) instead of rebuilding.

				## 3. Change it, one undoable step per idea
				- Protect: a mask that allows only what may change, keep_existing=true to only add, replace_only=true to \
				only touch existing blocks; dry_run=true first for anything big and compare the count with your plan.
				- Move parts: `select` with magic (compare non_air plus a mask of the part's blocks), `copy` with cut=true, \
				`paste` with anchor and snap_to_ground. Change sign text or chest contents in place with `set_blocks` nbt.
				- Terrain next to the build: `smooth`, `roughen` or `elevation` with fill_palette (ground blocks) and a mask \
				such as (block=[grass_block,dirt] | (block=air & sky)) & !below=dirt_path, so paths are not buried.
				- Read block_update_changes in every result: blocks that dropped (no support) or turned into dirt are not \
				undone by `undo`; its replaced_blocks list holds their old states, write them back with `set_blocks` and \
				update_blocks=false.

				## 4. Verify
				- `read_blocks` the same boxes again and compare with the before state: every changed position should be one \
				you meant. Repair anything else (the before state tells you the old block).
				- Take the same screenshots again and compare.
				""").append(FINISH);
		return text.toString();
	}
}
