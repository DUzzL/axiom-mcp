# Which tool for which job

A map of every tool, grouped by what you want to do, with parameter tips. The JSON schema of each tool is
authoritative for exact argument names, ranges and defaults; this guide says when to reach for a tool and how to use it
well. (R) marks read-only tools. Calls are written `tool(arg=value)`; nested values are JSON.

## 1. Quick chooser

| I want to… | Use |
| --- | --- |
| Know if the world is ready, and the limits | `server_info` |
| Know where I am and what is selected | `get_context` |
| Get to a site outside the loaded area | `teleport` |
| Clear weather, set the time, peaceful, freeze the day cycle | `set_world_conditions` |
| Change an existing build or the land around it | building guide §12, then `read_blocks`, `replace`, `select` (magic) |
| See the land from above (shape, heights) | `get_heightmap`, `top_down_map` |
| See it like a player | `screenshot` |
| Read or count blocks | `read_blocks`, `analyze_blocks`, `find_blocks` |
| Know which biomes are where | `get_biomes` |
| Find blocks of a colour / a matching ramp | `find_blocks_by_color`, `make_gradient`, `block_info` |
| Place a few exact blocks | `set_blocks` |
| Fill a box/sphere/cylinder with a palette | `fill` |
| Swap one material for another | `replace` (or `paint` for whole surfaces) |
| Remove things | `clear` |
| Make a ball, dome, tower, torus, cone, pyramid | `place_shape` |
| Make a road, river bed, bridge, beam, branch, rope, arch | `draw_path` |
| Make a roof, sail, organic hull, terrain patch | `draw_surface` |
| Draw a straight beam or triangle | `draw_line` |
| Write text in blocks | `draw_text` |
| Make a vase, tower, fountain (lathe) | `revolve` |
| Twist a form | `twist` |
| Repeat something along a line or around a point | `array` |
| Add or carve mass organically | `sculpt` |
| Smooth rough terrain | `smooth` |
| Make it irregular | `roughen`, `distort` |
| Raise, lower or flatten ground | `elevation` |
| Ramp between two points, cone hills | `slope` |
| Boulders, cliff faces | `rock` |
| Fill concave seams / erode convex ones | `weld` / `melt` |
| Blend two materials | `blend` |
| Cracks, fissures, veins | `shatter` |
| Push or pull a flat face | `extrude` |
| Fill a basin with water or a block | `floodfill`, `fluid_ball` |
| Re-colour existing blocks | `paint`, `paint_noise` |
| Altitude or depth colouring | `paint_gradient` |
| Light and shadow baked into blocks | `autoshade` |
| Smooth snow drifts | `smooth_snow` |
| Change biome colours | `set_biome`, `paint_biome` |
| Define a region for later steps | `select`, `modify_selection` |
| Hollow out, fill holes, drain, waterlog, gravity | `run_operation` |
| Copy, paste, rotate, scale a build | `copy`, `paste`, `transform_clipboard` |
| Reuse builds | `save_blueprint`, `load_blueprint`, `list_blueprints` |
| Scatter trees, rocks, houses | `stamp` |
| Import or export builds | `import_schematic`, `export_schematic` |
| Procedural logic, anything custom | `run_lua`, `list_lua_presets` |
| Floating decorations, scale models | `spawn_display`, `list_displays`, `remove_display` |
| Plan markers | `annotate`, `clear_annotations` |
| Fix a mistake | `undo`, `redo`, `revert_to`, `list_history` |
| Wait for or stop long work | `job_status`, `list_jobs`, `cancel_job` |

## 2. Shared concepts

- **Target:** exactly one of `{"box":{"min":[x,y,z],"max":[x,y,z]}}`, `{"selection":true}` (Axiom's current
  selection), `{"sphere":{"center":[x,y,z],"radius":r}}`, `{"cylinder":{"center":[x,y,z],"radius":r,"height":h}}`
  (height upwards from the centre's y), or for brush tools
  `{"stroke":{"points":[[x,y,z],...],"brush":{"shape":"sphere","radius":r}}}` (one point = one dab). Each tool says
  which it accepts.
- **Palette:** one block (`"stone"`), a plain list with equal weights (`["stone","andesite","tuff"]`), or weighted
  objects `[{"block":"stone","weight":3},{"block":"andesite","weight":1}]` (strings and objects can be mixed). Blocks
  can carry states: `"oak_stairs[facing=east,half=top]"`. Weighted picks are seeded: the same `seed` gives the same
  pattern.
- **Edit options** (every tool that writes blocks):
  - `mask` — only change positions where the expression is true (see the `masks` guide),
  - `keep_existing` — only place into air and replaceable blocks (never overwrite),
  - `replace_only` — only change blocks that are not air (never add),
  - `dry_run` — compute counts and bounds, change nothing,
  - `update_blocks` — let the server reconnect fences/stairs and start fluids afterwards (default true; false for
    `fluid_ball`). These follow-up changes are not in the history,
  - `description` — your own text for the history entry ("AI: …"). Every tool with `dry_run` accepts it except
    `paste`; `run_operation` keeps Axiom's own description,
  - `wait_seconds` — how long the call waits for the edit (default 30; at most 50).
- **Every edit returns** `changed_blocks`, `bounds` and `history_index` (a dry run returns `would_change_blocks`).
- **Jobs:** every edit runs as a job. A finished call answers with `"state":"succeeded"` and its result; the `job_id`
  in it is only a reference (for `list_jobs`), there is nothing to poll. Only an answer with `state` `running` or
  `queued` (the work outlasted `wait_seconds`) needs `job_status(job_id, wait_seconds=…)`. `screenshot`, `set_biome`
  and `paint_biome` default to `wait_seconds=0`: pass e.g. 30 to get the result in the same answer.
- **Loaded chunks only:** edits and reads refuse positions in chunks the client has not loaded. Stay within the
  player's view distance or move the player with `teleport`. Tools that read around their target need those chunks
  too (`smooth` reads 2 × `strength` blocks further, rounded up, at most 16); a refusal names the checked bounds and chunks.
- **Singleplayer only, game not paused:** `server_info` explains why the world is not ready.
- **Limits** (`server_info`): blocks per edit (default 2,000,000), read volume (4,000,000), screenshot size, Lua time
  and instructions. Split bigger work into tiles. Descriptions and errors use the config names from
  `config/axiommcp.json`, `server_info.limits` the snake-case keys: `limits.maxBlocksPerEdit` = `max_blocks_per_edit`,
  `limits.maxReadVolume` = `max_read_volume`, `limits.maxScreenshotSize` = `max_screenshot_size`,
  `limits.maxLuaSeconds` = `max_lua_seconds`, `limits.maxLuaInstructions` = `max_lua_instructions`.
- **Speed:** a call waits for the game's next frame at least once. While the window is minimised Minecraft draws
  only 10 frames per second, which makes every call noticeably slower; keep the window open (it may be in the
  background).

---

## 3. Core and jobs

- `server_info` (R) — versions, limits, conventions, readiness, the guide and prompt list. Call once at the start of a
  session and again when a tool says the world is not ready.
- `get_context` (R) — player position and look target, dimension, build height (`min_y`), sea level, Axiom selection,
  clipboard and active block, current `history_index`. Use the look target or the area in front of the player as the
  build site. Take every height from here and from `get_heightmap`, never from the default world: a superflat world
  has its sea level near -63 and only 3–4 blocks of ground above the world bottom.
- `teleport` — moves the player (feet at the centre of a block, feet and head must be free) and waits until the
  chunks around the target are loaded. Edits, masks, magic select and screenshots only reach loaded chunks, so use it
  for sites far from the player. Returns `previous`: teleport back there when you are done.
- `set_world_conditions` — weather (`clear`/`rain`/`thunder`, optional `weather_duration_ticks`), `time_of_day`
  (0..23999, the day count stays), `difficulty` and `game_rules` by their 26.4 snake_case ids, e.g.
  `{"advance_weather": false, "advance_time": false, "spawn_mobs": false}` (`doWeatherCycle` is `advance_weather` and
  `doDaylightCycle` is `advance_time` in 26.4; an unknown id lists all valid ones). Not blocks, so **not in the
  history**: undo does not restore them. The result's `previous` has the old values in the shape of the arguments;
  pass it back to restore them when you are done (e.g. before screenshots: clear weather, noon, frozen cycle).
- `list_jobs` (R) — running and recent jobs with progress.
- `job_status` (R) — state, progress and result of one job; `wait_seconds` (up to 50) waits instead of polling.
- `cancel_job` — stop a queued or running job (a runaway Lua script, a huge fill).

## 4. Looking (all read-only)

- `get_heightmap` (R) — top block height per column of an `area` `{min:[x,z],max:[x,z]}`, with `top_blocks`.
  **First look at any landscape.** `step` 2–4 for wide areas, 1 at the build site; `ignore` leaves, logs, foliage or
  fluids to see the true ground. At most 512×512 sampled columns.
- `top_down_map` (R) — image from above (`area` or `center`+`radius`), hillshading, water depth, coordinate grid
  (`grid_step`), compass and `markers`. `ignore_leaves=true` shows the ground under forests; `color_mode=texture`
  for block colours (grass, leaves and water tinted by their biome). Markers outside the map are not drawn but
  listed as `markers_outside`. Use it to check composition, symmetry and layout.
- `screenshot` (R) — real renders from up to 6 `poses` (`position` plus `look_at` or `yaw`/`pitch`, optional `fov`
  and `label`), `width`/`height`, `contact_sheet` (all poses in one image of exactly `width`×`height`: 2 poses side by
  side, 3–4 in a 2×2 grid, 5–6 in 3×2; 4 poses at 1280×720 give 629×354 tiles), `time_of_day` (12600 for low golden
  evening light; 11500 still looks like noon), `hide_hud` and `hide_annotations` (both default true). Pass
  `wait_seconds=30`. Good poses: a 3/4 aerial view about 1.5× the subject's size away and above it, an eye-level view
  from the approach, a side view. Prefer 2–4 poses per contact sheet or single large shots; 6 tiles are too small to
  judge details. Read the `warnings`: a camera in an unloaded chunk (beyond the render distance) usually shows only
  sky, and a camera inside a block, leaves or water shows black or a wall of leaves; move such poses closer or higher.
- `read_blocks` (R) — exact block states in a box (at most 64×64×64) as palette + run-length layers. For small
  structures and checking details like stair facing.
- `analyze_blocks` (R) — census of a target, optionally under a `mask`: counts, air, fluids, solid, top blocks
  with percentages (`by_state` for states). Test a mask with it (0 matches usually means a wrong id) and measure
  material mixes.
- `find_blocks` (R) — locate blocks or tags in a `box` or around a `center`/`radius`: counts, nearest matches and
  clusters (a tree, a house, a vein). Find trees, leftovers of a stand-in block, water pockets.
- `get_biomes` (R) — biome grid of an area at a height `y`; use it before choosing vegetation and palettes.
- `block_info` (R) — properties and valid values, tags, flags (full cube, solid, gravity, light), colour, family
  members (stairs/slab/wall of the same material) and whether it can be a `type_replace` target. Up to 64 blocks per
  call; an unknown id gets an item with `error` and `suggestions` instead of failing the call, so check a whole
  material list before a large `set_blocks` (e.g. `chain` is `iron_chain` in 26.4).
- `find_blocks_by_color` (R) — blocks whose texture colour is closest to a hex colour, with filters (solid, opaque,
  full cube, no ores, no glazed terracotta, no block entities). For "a block that looks like #8a5a3b".
- `make_gradient` (R) — an even ramp between two or more blocks or colours (`stops`, `steps`). Feed its palette to
  `paint_gradient` or `autoshade`.

## 5. Basic edits

- `set_blocks` — explicit `{pos, block}` list (≤ 100,000 entries; a request may be at most `max_request_bytes`
  from `server_info`, 16 MiB by default, which fits 100,000 entries of up to about 160 bytes each): doors (both halves),
  stairs with facing, lanterns, signs, single details. One unknown id refuses the whole request (nothing is written);
  the error lists every unknown id of the request with close matches, so fix them all at once. An entry's optional `nbt` (SNBT, the form `read_blocks` returns with `include_block_entities`) sets
  block entity data: sign text, chest and barrel contents, banner patterns. With `nbt` the block is written even when
  its state is already there, so existing signs and chests can be changed in place. Blocks that need support
  (lanterns, torches, plants, doors) drop when it is missing: check `block_update_changes` in the result.
- `fill` — palette into a target. `mode`: `all` (solid), `walls` (side walls), `outline` (the whole hull: walls,
  top and bottom), `top`, `bottom`, `inside` (the interior without the hull). Tips: `keep_existing=true` to add
  without overwriting; a weighted palette + `seed` for textured walls.
- `replace` — swap existing blocks matching `from` (blocks or tags; all non-air when omitted) for a palette.
  `copy_properties=true` keeps stair facing and log axis; `type_replace=true` converts material families (oak stairs →
  spruce stairs, oak planks → spruce planks) and leaves blocks outside any family unchanged — ideal for re-theming.
- `clear` — target to air; `only` limits it to some blocks or tags, e.g. `["#minecraft:logs","#minecraft:leaves"]`
  to remove trees. Axiom's clear-foliage Lua preset (`run_lua` with `preset`) is the alternative for plants.

## 6. Geometry

- `place_shape` — 13 solids (`sphere, cuboid, octahedron, cylinder, supersphere, supercylinder, capsule, tube, cone,
  pyramid, torus, dodecahedron, icosahedron`) and 5 planes (`disk, plane, polygon, superellipse, spiral`) at `center`
  with `size` [x, y, z] (or one number for all three axes).
  - `rotation` `{yaw, pitch, roll}` in degrees; `hollow=true` for shells; `cutoff` 0.5 keeps the upper half (a dome)
    whose flat base lies at `center` (do not add `pivot_from_base`, which lifts the dome by half its height).
    `cutoff` is ignored when `metaball_range` > 0.
  - Sizes are exact: an even size such as 4 covers `center`-1 … `center`+2 (`center_even_diameters`, default true;
    false shrinks even sizes by one).
  - `metaball_range` (0–32) melds the shape into existing terrain: hills and rocks without separate smoothing. The
    padded box (each size axis + 4 × `metaball_range`) may hold at most 1,000,000 blocks (a 90×60×90 cone allows 5).
  - `pivot_from_base=true` puts the base at `center` (towers, cones); `extend_to_ground=true` for pillars and
    foundations (the lowest block of each column is copied down to solid ground, at most 256 blocks).
  - Shape parameters: `exponent` (super shapes; 2 is round, lower is pinched, higher is boxy), `ring_horizontal` /
    `ring_vertical` (torus), `thickness` (tube), `cap_height` (capsule), `cone_rounding`, `polygon_sides` (3–32),
    `loops` (spiral).
  - Palette `air` carves: basins, lakes, caves, windows.
- `draw_path` — sweeps a cross-section through control `points` (`{pos, radius, block, roll, easing}` each).
  `curve`: `catmull_rom` (through every point: roads, rivers), `bezier` (smoother), `catenary` (hanging ropes;
  `inverted=true` for arches; `slack` in %), `bresenham`/`dda` (exact polylines). `profile`: `round`, `flat`
  (ribbons, roads), `spike` (tapering), `clipboard` (sweeps the copied shape: cornices, railings). `radius` and
  `end_radius` in whole blocks (0–32), `depth` for flat profiles, `looped`, `extend_to_ground`, `stairs_and_slabs`
  (smooth slopes), palette or per-point `block`.
- `draw_surface` — surfaces from a `grid` of control points (`mode` `flat`, `catmull_rom`, `bezier`; `thickness` up to
  16) or from `points` (`hull`, `smart_surface`, `triangle_strip`, `triangle_fan`). Curved roofs and eaves, sails,
  terrain patches, organic hulls.
- `draw_line` — straight 3D polylines (`bresenham`, `dda`, `closed`) or triangles (`triangles`, `triangle_strip`,
  `triangle_fan`), thickened with `brush_shape` and `radius`: struts, rafters, wireframes, flat triangles. Points far
  apart are refused (a whole edit may touch at most 16,384 chunk sections); split such a line.
- `draw_text` — one line of text as upright blocks at `origin`: `size` (4–256), `direction`, `fancy` (stairs and
  slabs), optional `.ttf` in `<game dir>/axiommcp/fonts`. Signs on gates, monuments; check with a screenshot.
- `revolve` — lathes the non-air blocks of a target around an `axis` through `pivot` by `angle`, optional helical
  `translation`: vases, fountains, onion domes, columns. Build a thin half-profile first.
- `twist` — twists a target in place by `angle` along an `axis`: spiral towers, Solomonic columns, horns.
- `array` — repeats a target: `mode=translate` with `step` (or `relative=true` to tile by its size) and `count`;
  `mode=rotate` around `pivot` (evenly around 360° unless `rotation` is given, optional helical `translation`).
  Colonnades, window rows, battlements of round towers, radial rooms.

## 7. Terrain brushes

Brush tools take a `target`: a `stroke` (points + brush) or, where listed, a box/sphere/cylinder/selection. Feed
strokes with **many points** spaced about one radius apart rather than one big dab. Typical radius: 6–14 for big
forms, 3–6 for detail. Check each step with a screenshot.

`smooth`, `roughen`, `distort`, `elevation` and `slope` fill new solid blocks with material copied from nearby blocks.
Next to buildings, fences or log piles pass `fill_palette` (e.g. `"dirt"` or a dirt/coarse dirt mix) so no fence posts or
logs grow into the ground, plus a `mask` such as `block=[grass_block,dirt,coarse_dirt] | (block=air & sky)` so the
build itself is never changed.

- `sculpt` — clay-like build-up (`mode=add`) or carving (`mode=subtract`) along the surface normal. Stroke only,
  sphere brush, radius 1–32; `strength` 0.1–3 (default 0.5, repeat light strokes rather than one heavy one),
  `lock_y`, optional `palette` for added material. Ridges, crags, overhangs, gullies.
- `smooth` — volume-preserving smoothing: `strength` (0.75–10, about 2), `mode` `normal|grow|melt`, `fix_edges`,
  `iterations` (1–4; each pass is its own history entry, so undo `iterations` steps). Stroke brushes up to radius 32,
  region targets up to 150,000 positions. Reads `read_margin_blocks` (2 × strength rounded up, at most 16) around the target, which
  must be loaded. The default cleanup after sculpting or placing shapes.
- `roughen` — random erosion/accretion of surface blocks: `ratio` (share changed, default 0.2), `min_faces` (1–4),
  `add`/`remove`. Random each call (no seed). Cliffs, rock, over-smooth hills.
- `distort` — 3D noise warp: `scale` (feature size 2–32, default 16), `strength` (default 2; per axis with
  `strength_x/y/z`), `iterations` (1–5). Large scale + low strength wobbles shapes gracefully; small scale adds chaos.
- `elevation` — heightmap brush at `points` (several points form a ridge or valley): `mode`
  `raise|lower|flatten|flatten_up|flatten_down`, `radius` (1–32), `amount` (0–64), `target_y` for flattening,
  `falloff`, optional `heightmap` stamp (e.g. `realworld/matterhorn`, `dunes/simple_50`, `procedural/rocky`) with
  `rotation`. Keeps grass/dirt/stone layering and lifts plants. Plateaus, valley floors, building plots.
- `slope` — a ramp from `from` to `to` (`shape=plane`) or a cone hill/crater (`shape=cone`), `mode`
  `raise_and_lower|raise|lower`, `radius`, `falloff`. Hillside paths, embankments, ramps to a gate.
- `rock` — noisy boulders and cliffs that meld into the ground: `noisiness` (0–1), `noise_radius` (2–30),
  `smoothing` (0–5), `meld` (0–3), `extend_to_ground`, `palette`. 3–7 dabs for a cliff face, single dabs for boulders.
- `weld` — fills concave seams with fillets (`palette`, `strength` 1–8 about the fillet reach, `threshold` 0–1, lower =
  thicker; defaults 4 and 0.2): flare cliff bases, join rocks to the ground. Flat ground is never touched.
- `melt` — erodes convex corners and spikes to air (`strength` 1–8, `threshold` 0–1, lower = deeper; defaults 2 and
  0.5: a one-block chamfer on outside edges, spikes removed): erosion notches, softened spikes. From strength 3 up,
  features narrower than about twice the strength melt away substantially. Flat surfaces are never touched.
- `blend` — mixes neighbouring surface materials (`mode=spread` swaps blocks, `mode=warp` drags them with noise):
  soft borders between sand and grass, stone and dirt.
- `shatter` — Voronoi cracks (`mode=carve`) or veins (`mode=replace` with `palette`): `scale` (cell size 2–50),
  `width` (1–8), `axis` (`3d`, or `y` for vertical fissures). Cracked ground, ruined walls, ore veins.
- `extrude` — pushes (`shrink=false`) or pulls (`shrink=true`) a flat face from `start` in a `direction` by `count`
  layers; `compare` `block|state|solid|non_air`, `displace` moves the face instead of copying it. Walls from a floor
  plan, ledges, recesses.
- `floodfill` — fills the connected non-solid space from `start` with a `palette` or `water=true` (waterlogs stairs
  and slabs). Spreads `down` and `horizontal` by default, never `up` unless asked, so the start height is the water
  level. Always set `limit` and `detect_leaks=true`; a leak changes nothing and returns `leak_path` — seal it and
  repeat. `reached_unloaded_chunks` means the fill stopped at the edge of the loaded world. Lakes, pools, moats, flooded caves.
- `fluid_ball` — Axiom's flow simulation of `fluid` water, lava or snow at `points` (brush, `quality`, `flow_length`,
  `max_time_ms`): water falls, spreads and settles, adds waterfall veils over ledges. It floods: on open or sloped
  ground the water keeps spreading downhill until `max_blocks` (default 2,000, 0 = no cap) or the time limit stops
  it, and a `mask` only clips the result. Use it in contained basins; use `floodfill` for exactly level bodies of
  water. For a waterfall, carve a cleft at the lip and `set_blocks` one water source in it (with `update_blocks`
  on), then let the game's own flow run down.

## 8. Painting and look

- `paint` — repaints existing (non-air) blocks of a target with a palette. `surface_only=true` for the visible shell;
  `copy_properties` keeps stair facing; `type_replace` swaps families. "The upper third becomes andesite":
  `mask="y>=90 & block=stone"`.
- `paint_noise` — noise patches of a palette over existing blocks: `noise` (`simplex`, `voronoi_edges`, `worley`,
  `metaball`, `white`, `splatter`), `scale` (1–256) or `scale_xyz` per axis, `octaves`, `two_d` (settings you leave out keep Axiom's own defaults), `mode=shares` (each
  block gets its weight's share) or `thresholds`, `surface_only`, `seed`. Palette order is noise order, so put similar
  blocks next to each other.
  - Big patches (scale 10–20) for terrain regions; small (2–4) for stone walls.
  - `scale_xyz` like [16, 3, 16] gives horizontal strata; [3, 16, 3] vertical streaks on cliffs.
- `paint_gradient` — gradient `from` → `to` through an ordered palette, `shape=plane|sphere`, `dither`
  `nearest|linear|bezier` (linear: the first block sits at `from`, the last at `to`, the others evenly between, and
  neighbours mix with a linear ramp), `clamp`. Altitude tinting, dark base to light top (`palettes` has ramps).
- `autoshade` — bakes light into block choice: `sun_yaw`/`sun_pitch`, `ambient_occlusion`, `global_illumination`,
  `dither`, `point_lights`, palette `auto` (similar-colour blocks by lightness) or a custom list from darkest to
  lightest. Run once at the end, on builds of similar-coloured blocks.
- `smooth_snow` — reshapes the snow layers already in a box into smooth drifts that follow the terrain. Place snow
  first (`fill` with palette `snow` and a mask like `"block=air & below=stone"`), then smooth it once.
- `set_biome` — biome of a target (`full_height=true` for whole columns). Changes grass, leaf, water and sky tint.
  Pass `wait_seconds`. At most min(4 x `limits.maxBlocksPerEdit`, `limits.maxReadVolume`) biome positions per call
  (4,000,000 by default); split larger areas.
- `paint_biome` — biome along a path of `points` with a `radius` brush: a strip of swamp along a river.

## 9. Selection and operations

- `select` — sets (`mode` set/add/subtract/intersect) Axiom's selection from `boxes`, a `target` (optionally limited
  by a `mask`), **magic select** (`magic` flood from a seed by `block|state|solid|family|non_air`, `surface_only`,
  `range`, `limit`) or `clear=true`. Not an undo step; the user sees it, so clear it when done.
- `modify_selection` — `operation` `expand|shrink` (`amount`), `distort` (`noise_radius`, `distance`), `smooth`
  (`distance`, `threshold`), `mask` (keep blocks matching a mask), `move` (`offset`).
- `run_operation` — Axiom operations on the selection or a `target`: `hollow` (keep the outer shell), `fill_gaps`
  (fill enclosed air pockets with `block`), `fill_unreachable` (fill everything enclosed with `block`),
  `fill_nearest` (fill air with the nearest solid neighbour's block), `drain` (remove water and waterlogging),
  `waterlog`, `simulate_gravity` (drop blocks onto the ground), `update_blocks` (reconnect fences, walls, stairs).
  No dry run: check with a screenshot afterwards, `undo` if needed. Include a margin of air around the structure for
  the fill operations.

## 10. Clipboard, blueprints, schematics, stamping

- `copy` — target into Axiom's clipboard (`cut`, `include_air`, `include_entities`, `name`, and `description` for the
  cut's history entry). Returns size and census. Copy and cut keep block entity data (chest contents, sign text).
- `paste` — clipboard at `position`: `anchor` (`min`, `center`, `bottom_center`), `rotate` (multiples of 90 about
  `axis`), `flip`, `snap_to_ground`, `paste_air`, `paste_entities`, plus the edit options. Trees and buildings:
  `anchor=bottom_center`, `snap_to_ground=true`. Command blocks, structure blocks, jigsaws, spawners, click events,
  command block minecarts and primed explosives are neutralised (reported as `active_content`) unless
  `allow_active_block_entities=true`; the same applies to `load_blueprint`, `import_schematic` and `stamp`. Only allow them when the user asks.
- `transform_clipboard` — any-angle `rotate` `{x, y, z}` (lossy; use paste's 90° steps when possible) and `scale` 2×
  or 3× for bigger copies of a small model.
- `list_blueprints` (R) — the blueprint library (`query`, `folder`, optional `thumbnails`).
- `save_blueprint` — clipboard to a blueprint file (`name`, `file`, `tags`, `overwrite`): "I built one good tree"
  becomes a forest via `stamp`. Saves always go into the library's `Axiom MCP/` folder (`overwrite` only replaces
  files there); use the returned `file` (e.g. `Axiom MCP/trees/oak.bp`) for `load_blueprint` and `stamp`.
- `load_blueprint` — blueprint into the clipboard, for `paste` or `transform_clipboard`.
- `stamp` — places blueprints at many `points` as one history entry: weights per blueprint, `random_yaw`,
  `random_flip`, `min_spacing` (blocks), `extend_foundation` or `apply_gravity` (not both), `mask` and
  `keep_existing`. `[x, z]` points sit on the terrain surface. Cluster points for natural scatter; mix 2–4 variants.
- `import_schematic` — `.schem`, `.litematic` or `.schematic` from `<game dir>/schematics` into the clipboard; without
  `file` it lists the files. Schematics contain air: paste with `paste_air=false`.
- `export_schematic` — clipboard to `.schem` or `.nbt` in `<game dir>/axiommcp/exports` (`overwrite=true` to replace).

## 11. Lua

- `run_lua` — Axiom's Lua API (see the `lua` guide). `mode=per_block` over a `target` (return a block id or nil) or
  `mode=once` at an `anchor` (call `setBlock`). `preset` runs a built-in script; `args`, `macros`, `max_seconds`,
  `max_instructions`. One history entry; printed output is returned. Test on a small box with `dry_run=true`.
- `list_lua_presets` (R) — Axiom's built-in scripts with source, `mode` and macros: terrain layering, grass, kelp,
  leafy bushes, flowers, vines, clear foliage, heart. A `per_block` preset needs a `target`, a `once` preset (Flowers,
  Leafy Bushes, Heart) an `anchor`. Start from one rather than from scratch.

## 12. Entities and annotations

- `spawn_display` — block, item or text display entity with `scale`, `rotation`, `billboard`, `brightness`, glow:
  floating signs, scale models, decorative details. Undo removes it.
- `list_displays` (R) — display entities near a point or in a box with UUID and data.
- `remove_display` — deletes displays by `uuid`/`uuids`; undoable (undo spawns them again). Check the UUIDs: it also
  removes the user's own displays.
- `annotate` — Axiom annotation for planning (`kind` `text`, `box` or `line`, `color`): mark footprints, focal points,
  route nodes. Not blocks; saved with the world, so remove them when finished.
- `clear_annotations` — removes annotations by `uuid`/`uuids`. Without a UUID it removes **all** annotations in the
  dimension, the user's own included: keep the UUIDs `annotate` returns and pass them.

## 13. History

- `undo` — undoes the newest entries (`steps`), the AI's and the user's alike; read the description first. It restores
  exactly the blocks the entries wrote. What the block updates changed afterwards (a neighbouring pane or fence that
  connected, dirt_path that turned to dirt under a new block, a dropped lantern) is not in the history and stays: every
  edit result lists these in `block_update_changes` (`replaced_blocks` gives each replaced block's old state); write
  them back with `set_blocks` and `update_blocks=false`, and use `run_operation` `update_blocks` on the area when fences
  or panes look unconnected after an undo. Grass covered by a new block turns to dirt later by itself (random ticks):
  that is in no report, so compare with your before snapshot after undoing terrain edits.
- `redo` — redoes undone entries (until a new edit is made). For the AI's entries written with `update_blocks` it
  runs the block updates again, so the result matches the state right after the original edit.
- `revert_to` — jumps to a `history_index` (from an edit result or `get_context`); -1 undoes everything.
- `list_history` (R) — index, description, applied, by (`ai` or `user`), kind. The history lives in memory: it is
  lost when the world is reopened or the player changes dimension.

## 14. Typical call sequences

**New landscape**
`get_context` → `get_heightmap` + `top_down_map` + `screenshot` → `place_shape`/`elevation`/`sculpt` →
`smooth` → `roughen`/`distort` → `floodfill` (water) → `paint_noise` + `paint_gradient` → `run_lua`/`stamp`
(vegetation) → `screenshot` from 3 angles → fix.

**New building**
`get_context` → `get_heightmap` + `screenshot` → `annotate` (footprint) → `fill` (shell) → `place_shape`/`draw_surface`
(roof, towers) → `array` (repeated elements) → `paint_noise`/`replace` (materials) → `set_blocks` (doors, windows,
trim) → `run_lua` (weathering, vines) → interior → `screenshot` from 3 angles → fix.

**Decorate / re-theme**
`read_blocks`/`analyze_blocks` → `replace` with `type_replace=true` → `paint_noise` with a new palette → `autoshade` →
`stamp`/`run_lua` details.

**Change an existing build**
`get_context` (`teleport` if far) → `read_blocks`/`analyze_blocks`/`find_blocks` of the whole footprint, including what
is next to it (gardens, fences, paths) → `replace` (`type_replace`, `from`), `paint` with a `mask`, or `select` with
`magic` → `copy`(`cut`) → `paste` to move a part → `dry_run` before anything big → `read_blocks` again and compare →
`screenshot`. Details in the building guide, section 12.

**Fix a mistake**
`list_history` → `undo` (steps) or `revert_to` (history_index) → redo the step with different parameters.

## 15. Common mistakes

- Painting before shaping, then reshaping and losing the paint.
- One block for a whole surface (flat look). Use noise and 3–6 blocks.
- Forgetting `keep_existing`, so a new shape erases trees, buildings or earlier work.
- Building onto an existing structure after reading only its wall: an annex foundation can swallow the garden fence
  next to it. Read the whole footprint first (`find_blocks` for fences, paths, crops) and `dry_run` with
  `replace_only=true` to count what would be overwritten.
- Smoothing or roughening terrain right next to a build without `fill_palette`: the tool copies nearby materials, so
  fence posts and logs grow into the ground.
- Filling water without `detect_leaks`, or with an uneven shoreline.
- One huge brush dab instead of many moderate ones along a stroke.
- Skipping `dry_run` before a Lua script or a mask-heavy edit on a big area.
- Calling `screenshot` without `wait_seconds` and forgetting to fetch the job result.
- Copying heights from the default world (sea at 62, ground at 64) instead of reading `get_context` and the
  heightmap: on a superflat world deep carving reaches the world bottom.
- Leaving an Axiom selection active: `{"selection":true}` targets and `run_operation` use it. Clear it with `select`
  (`clear=true`) when done. The `selected` mask term is unreliable (true everywhere while Axiom's editor is closed);
  use a selection target instead.
