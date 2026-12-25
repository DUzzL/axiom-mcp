# Terrain recipes

Step-by-step recipes for landscapes. Each lists tool calls in order with suggested parameters. Numbers are starting
points: scale them to the area and read the tool's JSON schema for exact argument names. Calls are written
`tool(arg=value)`; `P`, `A`, `B` are positions you pick from `get_heightmap` data. Palettes are written
`[stone 50, andesite 20]` for short: pass them as `[{"block":"stone","weight":50},{"block":"andesite","weight":20}]`
(a list without weights, `["stone","andesite"]`, gives equal shares).
Brush tools take `target={stroke: {points, brush: {radius}}}`; "a stroke along X" means points spaced about one radius
apart along X.

Read `building` first for the general workflow, `masks` for the mask expressions used below, `palettes` for block
lists and `lua` for scripts.

## 0. Before every recipe

1. `get_context`, `get_heightmap(area, step=2)`, `top_down_map(area)`, `screenshot` from 3 angles.
2. Note the **base level** (typical ground height, from the heightmap) and the **water level** W: `get_context`
   reports `sea_level` (the sea surface block is one below it in a normal world; verify with the heightmap of existing
   water). Every `y` in the recipes below is written relative to these levels; substitute the real numbers. Note
   the world bottom (`min_y`) too: on a superflat world the ground is only 3–4 blocks thick, so river beds, lakes and
   canyons carve into the void. There, build the terrain up first (`place_shape`/`elevation` with a stand-in) or
   keep carving shallow and line the bed with a non-gravity block (`clay`, `mud`), and add `y>=` min_y + 1 to masks.
3. Pick a **stand-in block** that does not occur on the site (for example `stone` on grass land, `sandstone` in a
   desert). New masses are shaped in the stand-in; painting later replaces it (`mask: block=stone`).
4. Edit in the order: **large mass → sculpt → smooth → roughen/distort → paint → details → scatter**.
5. After each big step take a screenshot. `undo` immediately when the shape is wrong.

Brush sizes: sculpt/rock/roughen radius 6–14 for big forms, 3–6 for detail (sculpt and smooth brushes at most 32).
Smooth strength about 2 (3–4 for heavy blending); region targets for `smooth` hold at most 150,000 positions, so
smooth a big mountain with strokes. Use many short strokes with different radii, never one huge dab. Edits refuse
chunks that are not loaded, so work within the player's view distance.

---

## 1. Mountain with ridges

Goal: a main peak, 2–3 sub-peaks, connecting ridges, gullies on the flanks.

1. **Main mass.** `place_shape(shape=cone, size=[90, 60, 90], palette=stone, pivot_from_base=true,
   metaball_range=4, extend_to_ground=true)` at the peak position. `metaball_range` melds the base into the ground.
   With `metaball_range` the padded box (each size axis + 4 × `metaball_range`) may hold at most 1,000,000 blocks:
   this cone allows 5 at most; build bigger massifs from several overlapping shapes.
2. **Sub-peaks.** 2–3× `place_shape(shape=cone or supersphere, size≈[40–60, 25–40, 40–60])` at 20–35 blocks from the
   peak, different sizes and heights (50–70 % of the main peak), `metaball_range=6`.
3. **Ridges.** `draw_path(points=[main peak, saddle, sub-peak], curve=catmull_rom, profile=round,
   radius=6, end_radius=3, palette=stone)` for each sub-peak, one slightly off the straight line. Add 2–3 shorter spurs
   downhill.
4. **Sculpt up.** `sculpt(mode=add, target={stroke along each ridge crest, brush radius 6–9}, strength=0.5)` to
   sharpen the crest and add a few outcrops; `sculpt(mode=add)` small dabs near the top for a craggy peak.
5. **Gullies.** `sculpt(mode=subtract, target={stroke from just under the crest down the flank, brush radius 3–5})`. 4–8 gullies
   per flank, not parallel — they should fork and merge.
6. **Smooth.** `smooth(strength=2, fix_edges=true)` with strokes (brush radius 16–32) that cover the whole
   mountain, 1–2 passes (`iterations=2`).
7. **Cliff bands.** In the upper third: `rock(noisiness≈0.4–0.6, smoothing≈2, meld≈2, noise_radius≈8–15,
   target={stroke of 3–5 points along the steepest flanks, brush radius 8–12}, palette=stone)`.
8. **Roughen.** `roughen(ratio≈0.15–0.3)` over the top half, then `distort(scale=12–20, strength=2–3)` over
   the whole mountain (in tiles if needed) to remove geometric regularity. A final light `smooth(strength=1)` on the
   lower foothills.
9. **Foot.** `weld(palette=stone, target={stroke along the base seam})` where cliffs meet the ground;
   `elevation(mode=raise, points=[...], radius=20–32, amount=4–8, falloff=smooth)` foothills at the base for a gradual
   transition.
10. **Paint.** See recipe 6 (snowy peaks) for the top and recipe 7 (forests) for the lower slopes:
    - `paint_noise(target=mountain box, mask="block=stone", palette=[stone 50, andesite 20, tuff 15, cobblestone 10,
      gravel 5], scale_xyz=[10, 14, 10], seed=7)` for the rock,
    - `paint_gradient(from=base level, to=peak, palette=[grass_block, coarse_dirt, stone, andesite, snow_block],
      mask="block=stone & angle>=20")` to tint by altitude,
    - `paint_noise(mask="block=stone & angle<=30", palette=[stone, deepslate, tuff], scale_xyz=[8, 3, 8])` darker
      cliff faces.
11. **Verify.** Screenshots: side silhouette (should have a distinct summit and a saddle), top-down (ridges
    radiate from the peak), low 3/4 view.

## 2. Cliffs and coastlines

**Rocky cliff coast**
1. `get_heightmap` along the coast to find the shoreline.
2. `elevation(mode=raise, points=[points along the coast], radius=10, amount=10–25)` to lift the land edge. Vary
   the amount between calls.
3. `sculpt(mode=subtract, target={strokes parallel to the shoreline, brush radius 5})` to cut a near-vertical face;
   a few perpendicular strokes make inlets and coves.
4. `rock(...)` at 6–10 points along the face for ledges and stacks; place 2–4 detached sea stacks with
   `place_shape(shape=cone or supersphere, size=[6–12, 10–20, 6–12], palette=stone, extend_to_ground=true)`
   standing in the water 5–15 blocks off the coast, then `roughen`.
5. `smooth(strength=1.5)` lightly, `roughen` again on the face. Avoid long straight walls.
6. `shatter(mode=carve, width=1, scale≈8)` on the lower face for cracks and caves at wave level.
7. Paint: rock face `paint_noise(mask="angle<=40", palette=[stone 40, andesite 25, tuff 20, cobblestone 10,
   mossy_cobblestone 5])`; top with grass: `paint(mask="angle>=60 & above=air", palette=grass_block)`; splash zone moss
   `paint_noise(mask="block=stone & near(3)=water", palette=[stone 60, moss_block 40])`.
8. Foot of cliff: a few boulders (`place_shape` small spheres + `roughen`) and a band of gravel and cobblestone
   (`paint_noise` with `mask="block=[stone,dirt] & y<=W+3 & angle>=30"`).

**Beach coast**
1. `elevation(mode=flatten, target_y=water level + 1, points=[points along the shore], radius=12, amount=6,
   falloff=smooth)` for a gentle slope into the water.
2. `paint(mask="y<=W+2 & block=[grass_block,dirt,stone]", palette=[sand 80, gravel 10, coarse_dirt 10])` for a band
   above the waterline; underwater: `paint_noise(mask="y<W & surface", palette=[sand 60, gravel 25, clay 15])`.
3. Dunes at the back: `sculpt(mode=add, target={short strokes, brush radius 6–9})` low mounds, `smooth`, then re-paint the layers below the dunes as `sandstone`.
4. Scatter: `run_lua` for `sea_pickle`, `seagrass`, `kelp` (see presets via `list_lua_presets`), driftwood with
   `draw_path(profile=round, radius=0–1, palette=stripped_oak_log)`.

## 3. Rivers and lakes

**Rule:** flowing downhill, widening downstream. Water is carved first, filled last.

**River**
1. Plan a centreline of 6–12 control points following the lowest ground, with S-curves (offset points
   alternately left/right by 5–15 blocks). `annotate` it and check with a screenshot.
2. **Flatten the valley floor** if the ground is bumpy: `elevation(mode=flatten, points=[the centreline],
   radius=10–14, target_y=water level + 1)`. For a long river on a slope, make the bed descend in gentle steps
   (every 20–40 blocks lower by 1) and fill each reach separately.
3. **Carve the bed.** `draw_path(points=centreline, curve=catmull_rom, profile=round, radius=4,
   end_radius=6 [downstream], palette=air)` with the points at **ground-surface height**. Radii are whole blocks: a
   round channel is about as deep as its radius and twice as wide, so radius 3–5 gives a 3–5 deep bed (check that
   this stays above the world bottom). Give bend
   points a larger per-point radius. The water will later stand one block below the bank top.
4. **Line the bed.** Paint the carved channel's surface:
   `paint_noise(mask="block=[dirt,grass_block,stone,coarse_dirt] & y<=W & neighbor=air", palette=[sand 40,
   gravel 30, clay 15, dirt 15])` — a mix of sand, gravel and clay reads as river bed. (Run it before the water
   is filled, while the channel is still air.)
5. **Soften banks.** `smooth(strength=2, target={stroke along both banks})`, then `roughen(ratio≈0.15)`.
6. **Fill.** Floodfill spreads through every connected non-solid block it is allowed to enter. With the defaults
   (`down=true`, `horizontal=true`, `up=false`) it never rises above its start, so start at a point **at the water
   surface height**; a `mask="y<=W"` (W = the water surface block, a real number) is extra safety. Always set a `limit`.
   `floodfill(start=P at water level, water=true, mask="y<=W", detect_leaks=true, limit=20000)`. If it reports a leak, fix the leak (block it with `set_blocks`/`fill`
   or lift the bank) and repeat — never accept a leak. Flat reaches are filled in one go; separate reaches at
   different levels need separate fills with their own level.
7. **Waterfalls and steps:** carve a narrow cleft (1–3 wide, 1–2 deep) into the lip of the drop with
   `sculpt(mode=subtract)` or `draw_path(palette=air)`, then `set_blocks` one `water` source at the back of the cleft
   (`update_blocks` stays on so the game lets it flow). The water runs down the face and pools at the foot; check
   with a screenshot after a few seconds. Do not use `fluid_ball` for this: on a slope its simulation keeps spreading
   downhill (only `max_blocks`, default 2,000, stops it) and floods the valley.
8. **Waterlog** any slabs/stairs touching water: select the area, `run_operation(operation=waterlog)`.
9. **Banks and vegetation:** `paint(mask="y>=W & y<=W+2 & surface & near(3)=water",
   palette=[coarse_dirt 20, mud 10, grass_block 70])`, then reeds/ferns/flowers via `run_lua`
   (`sugar_cane`, `large_fern`) and `stamp` willows.

**Lake**
1. `place_shape(shape=sphere or supersphere, size=[40, 10, 30], palette=air, metaball_range=0)` centred at ground
   level to dig a basin: the upper half lies in air and changes nothing, the lower half becomes the bowl. Make it
   irregular by adding 1–2 more overlapping shapes of different sizes, then `distort`.
2. `smooth` the rim; `paint_noise` bed (`sand`, `gravel`, `clay`, a little `dirt`); the deep centre darker
   (`gravel`).
3. Make the **shoreline all one height**: if the rim is uneven, `elevation(mode=flatten...)` along the edge.
4. `floodfill(start=a point at the water surface height, water=true, mask="y<=W", limit=20000, detect_leaks=true)`
   (see River step 6).
5. Detail: lily pads, reeds, rocks half in water, an overhanging tree, a dock (`draw_path` + `fill`).

## 4. Islands

**Sea island**
1. `place_shape(shape=cone or supersphere, size=[70, 30, 60], palette=stone,
   pivot_from_base=true, metaball_range=6)` with the base at the sea floor (below water). Use `exponent=2.5` for the
   supersphere.
2. Add 2–3 satellite lumps; join with `draw_path(profile=round, radius=4)` ridges for peninsulas.
3. `sculpt`, `smooth`, `roughen` as in recipe 1 but with gentler heights; shape the shoreline (coves, spits).
4. Beach band (recipe 2), grass/forest inland, rocks on the shore, optionally a lagoon via recipe 3.
5. `fill`/`paint` the underwater shelf with sand and add coral/kelp (`list_lua_presets` → Kelp).

**Floating island**
1. `place_shape(shape=cone, size=[40, 30, 40], palette=stone, rotation={pitch: 180})` — an inverted cone as the
   underside, then a flattened sphere for the top (`size=[44, 8, 44]`, grass-ready).
2. `sculpt` (mode add and subtract) to fray the underside into hanging roots/stalactites; `roughen` strongly underneath,
   lightly on top.
3. Paint the top with the slope-aware soil script from the `lua` guide (`run_lua`, per_block over the top half:
   grass, dirt, rubble, stone), underside `paint_noise(palette=[stone, tuff, deepslate, dripstone_block])`.
4. Waterfalls: a water source on the rim falls off the edge. Hanging vines under the lip: `run_lua`.
5. `draw_path(profile=round, radius=0, curve=catenary, inverted=false)` for hanging chains/bridges between islands.

## 5. Canyons

1. Plateau: `elevation(mode=flatten)` or a big `place_shape(cuboid)` in a layered stand-in (`red_sandstone`).
2. Centreline with 8–15 control points, tight meanders. `draw_path(curve=catmull_rom, profile=round, radius=5,
   end_radius=7, palette=air)` with the points **at the plateau surface**: the cut is about as deep as its radius.
   Repeat 2–3 passes, each centred 4–5 blocks lower with radius 3–4, for a deep, narrow gorge.
3. Walls: `rock` along the walls, `sculpt(mode=subtract)` side alcoves, `shatter(mode=carve)` for fissures,
   `smooth(strength=1)` very lightly; keep cliffs near-vertical.
4. **Strata:** `run_lua` with the strata script from the `lua` guide (band thickness varies by noise; colours
   from the badlands palette) over the canyon box — the single most important step for a believable canyon.
5. Add talus slopes at the base: `weld(palette=red_sandstone)`, `paint_noise(palette=[red_sand, gravel, terracotta])`.
6. A thin river at the bottom (recipe 3), cacti/dead bushes on the rim, arches via `draw_path(curve=catenary,
   inverted=true, radius=2–4)` and `roughen`.

## 6. Snowy peaks

Assumes a rocky mountain (recipe 1) already exists.

1. **Snow line.** Decide the altitude (about 60–70 % of the mountain height) and vary it with noise.
2. **Snow on gentle, exposed surfaces:**
   `paint_noise(target=peak box, mask="y>=SNOWLINE & angle>=35 & above=air", palette=[snow_block 75, packed_ice 5,
   stone 20], scale_xyz=[12, 6, 12])` (write the real number for SNOWLINE). For the transition, split `y` into bands:
   `y>=SNOWLINE+10` → mostly snow (90 %), `y>=SNOWLINE-6 & y<SNOWLINE+10` → noisy mix with more stone.
3. **Cliffs stay dark:** `paint_noise(mask="y>=SNOWLINE & angle<35", palette=[deepslate 15, stone 40, andesite 25,
   tuff 20])`; a few `snow_block` streaks in cracks: `mask="angle<35 & near(1)=snow_block"`.
4. **Soft snow layer:** first lay single snow layers on the exposed tops:
   `fill(target=peak box, palette=snow, mask="block=air & below=[snow_block,stone,andesite,packed_ice] & y>=SNOWLINE-4")`,
   then `smooth_snow(target=peak box)` reshapes those layers into drifts that follow the terrain. `smooth_snow` only
   works on snow layers that are already there; run it **last**, once, over the whole cap (split big caps into boxes).
5. **Ice:** `paint_noise(mask="angle<=20 & y>=SNOWLINE & block=stone", palette=[stone 85, packed_ice 12, blue_ice 3])`
   on shaded north faces and in gullies; frozen lakes with `replace(from=[water], palette=ice, mask="above=air")` on
   the water surface.
6. **Treeline below:** spruce `stamp` with decreasing density towards the snow line; `paint` under trees with
   `podzol`/`coarse_dirt`.
7. Check: screenshots at golden hour (`time_of_day=12600`) show shadow and depth.

## 7. Forests

1. **Ground first.** `paint_noise(mask="block=grass_block", palette=[grass_block 70, moss_block 7, podzol 15,
   coarse_dirt 8], scale_xyz=[14, 4, 14])`; on slopes the ground becomes `dirt`/`stone`.
2. **Tree blueprints.** Build or load 2–4 trees per species (`import_schematic`/`load_blueprint`/`copy`), vary
   trunk height and crown shape, `save_blueprint`. Include at least one dead or leaning tree.
3. **Density map.** Pick positions from the heightmap/`get_biomes`:
   - clusters: pick 5–10 cluster centres, 8–20 trees around each, spacing 3–6 blocks,
   - clearings: leave round gaps 8–14 blocks wide,
   - avoid: slopes steeper than about 45° (keep gentle ground with the mask `angle>=45`; 90 is flat), water, paths.
4. **Stamp.** `stamp(blueprints=[{tree_a, 3}, {tree_b, 2}, {dead_tree, 0.3}], points=[[x, z], ...], random_yaw=true,
   random_flip=true, keep_existing=true, min_spacing=3)` (`[x, z]` points sit on the terrain surface;
   `extend_foundation=true` for trees on slopes — it cannot be combined with `apply_gravity`). Second pass with
   small trees/saplings.
5. **Lua alternative.** No tree blueprints ship with the server, so without your own blueprints use Lua: the tree
   example in the `lua` guide (6.8) places a whole forest from one `run_lua` call (`mode=once`), with jittered grid
   spacing, tapered crowns and varied heights; use it for quick results over 40–60 blocks radius. The branching tree
   (6.14) gives larger, irregular single trees: run it 5–10 times with different `seed`, `height` and species, save
   the best with `save_blueprint` and `stamp` them.
6. **Understory.** `list_lua_presets` → Grass and Vines are `per_block` presets: run them over a box with a `mask`.
   They act on the **air** block above the ground, so the mask must match that air position, not the grass:
   `block=air & below=grass_block`. Flowers and Leafy Bushes are `once` presets: one `run_lua` per patch or bush with
   an `anchor` on the ground (or the flower script in the `lua` guide for a whole area) (check the `mode` field of `list_lua_presets` before running any preset). Add ferns and mushrooms in damp low spots; fallen logs via
   `draw_path(profile=round, radius=1, palette=oak_log[axis=x])`.
7. **Canopy shade:** under trees the ground gets `podzol` / `moss_block` / `coarse_dirt`:
   `paint_noise(mask="block=grass_block & near(4)=#leaves", palette=[grass_block 50, moss_block 10, podzol 30,
   coarse_dirt 10])`. (`!sky` is an alternative for "covered from above", but check with `analyze_blocks` how it treats
   leaves before relying on it.)
8. Biome flavour: `paint_biome` a forest/birch/dark forest biome over the area for tint (optional).

Altitude hint: deciduous (oak, birch) below ~60 % of the mountain; spruce above; a few twisted trees at the tree line.

## 8. Paths and roads

1. Choose a route that follows the terrain: along contours, through saddles, around steep ground. Mark with
   `annotate`.
2. **Grade.** `slope(from=A, to=B, radius=4, falloff=linear)` for ramps on hillsides,
   `elevation(mode=flatten, points=[points along the route], radius=3)` to level the bed (keep cuts shallow; roads rarely climb more than 1 block per 3–4).
3. **Lay the road.** `draw_path(profile=flat)` follows the height of its points, not the ground: on uneven terrain it
   floats or digs in. For a path that hugs the ground use the path script of the `lua` guide (6.13, `run_lua`
   `mode=once` with `args.points`). On graded, even ground: `draw_path(points=route, curve=catmull_rom, profile=flat,
   radius=2 [width 5], palette=dirt_path, extend_to_ground=true)` with each point at the ground height there (read it
   from `get_heightmap`) — then fray the edge with a second pass:
   `paint_noise(mask="block=grass_block & adjacent=dirt_path", palette=[dirt_path 50, coarse_dirt 30, gravel 20])`.
4. **Stone road:** `draw_path(..., stairs_and_slabs=true, radius=2)` with `[cobblestone 40, stone_bricks 20,
   mossy_cobblestone 15, andesite 15, gravel 10]` via `paint_noise` afterwards for wear. Edge stones: a second
   `draw_path` with `radius=0, palette=stone_slab` offset ±3.
5. **Bridge over water:** `draw_path(curve=catenary, inverted=true, slack=15, profile=flat, radius=2,
   stairs_and_slabs=true, palette=stone_bricks)` for the arched deck, railings of walls or fences with a second thin
   `draw_path(radius=0)` one block higher along each edge.
6. **Furnish:** lanterns on posts every 12–16 blocks (irregular), milestones, a cart, fences along fields, signposts at
   junctions.
7. Verges with tall grass: `run_lua` with the Grass preset and `mask="block=air & below=grass_block & near(2)=dirt_path"`.

## 9. Caves

1. **Plan** an entrance on a slope, a main tunnel and 1–2 chambers. Mark with `annotate`.
2. **Tunnel.** `draw_path(points=[entrance … chamber], curve=catmull_rom, profile=round, palette=air,
   radius=3)` with per-point radii (2, 4, 3, 5 …). Keep gradients gentle (≤ 1:2) and avoid perfect tubes by wiggling the
   points by ±3 blocks.
3. **Chambers.** `place_shape(shape=sphere or supersphere, size=[14–24, 8–12, 14–24], palette=air, hollow=false)`,
   overlapping the tunnel end; add a smaller side chamber.
4. **Wall organics.** `distort(scale=6, strength=3)` and `roughen` over the cave box (they work inside and outside),
   then `shatter(mode=carve)` for cracks and side holes. `smooth(strength=1)` only where it looks too sharp.
5. **Floor and ceiling.** Floor: `paint_noise(mask="above=air & block=[stone,dirt,grass_block]",
   palette=[stone 50, gravel 20, cobblestone 15, moss_block 10, dripstone_block 5])`. Ceiling:
   `paint_noise(mask="below=air & block=stone", palette=[stone 60, tuff 20, dripstone_block 10, moss_block 10])`.
6. **Dripstone:** `run_lua(mode=per_block)` placing `pointed_dripstone` with `vertical_direction=down` under ceiling
   blocks and `up` on floor blocks (property helper `withBlockProperty`, see `lua`), a few water pools in low points
   (recipe 3 fill). Lowest fluids in caves: `floodfill` from the pool's surface level.
7. **Lush cave:** `moss_block`/`moss_carpet`, `azalea`, `cave_vines` (`run_lua`, with `withBlockProperty(blocks.cave_vines, "berries=true")` for glow berries); pools with
   `clay` bottoms.
8. **Light.** Only natural glow (`glow_lichen`, `shroomlight`, `amethyst_cluster`, lava pools). Remember cave
   builds are judged with screenshots taken from inside: place the camera in the tunnel looking down it.

## 10. Rolling meadow hills (quick landscape)

1. 6–12 hills at different sizes, overlapping. Either `place_shape(shape=sphere, size=[30–60, 16–30, 30–60],
   palette=grass_block, cutoff=0.5)` with `center` on the ground (a dome: cutoff keeps the upper half and its flat
   base lies at `center`; no `pivot_from_base`), or `place_shape(shape=sphere, size=[30–60, 8–16, 30–60],
   palette=grass_block, metaball_range=10)` with `center` a few blocks below the ground, which melds the hill into the
   terrain (`cutoff` is ignored with `metaball_range`, so the lower half goes underground).
2. `smooth(strength=3, iterations=2)` along strokes over the hills, `distort(scale=18, strength=2)` (scale 2–32) for
   large gentle waves.
3. Soften 1-block terraces left on the slopes with the step script of the `lua` guide (6.12: stairs and slabs).
4. `paint_noise(palette=[grass_block 85, moss_block 5, podzol 5, coarse_dirt 5], surface_only=true)`, flowers and tall grass via
   `run_lua` presets, a few boulders with `rock`, an isolated tree on the highest hill, a path (recipe 8).

## 11. Dunes and desert

1. `sculpt(mode=add, target={long strokes perpendicular to the wind, brush radius 10–16})`, `smooth(strength=3)`.
   Or stamp dunes with `elevation(mode=raise, heightmap=dunes/simple_50, radius=24–32, amount=6–10)`.
2. Sharpen crests: `roughen(ratio=0.1)` along the crest line, `distort(scale=20, strength=1.5)`.
3. `paint_noise(palette=[sand 75, sandstone 8, red_sand 10, terracotta 3, coarse_dirt 4], scale_xyz=[30, 4, 8])` — the
   anisotropic scale stretches the pattern along x, which reads as wind ripples.
4. Underground should be rock, not sand: `paint(mask="block=sand & y<SURFACE-3", palette=sandstone)` with the real
   surface height. Dead bushes and cacti via `run_lua`.

---

## Quality gates (apply to every landscape)

- No flat plateau wider than ~20 blocks without a reason (water, farm, plaza).
- Slopes vary: gentle, steep, vertical in the same view.
- At least three materials on every large surface; no single-block mountains.
- Water is level, contained and flowing/pooling plausibly.
- Transitions (grass→stone, sand→grass, snow→rock) are noisy bands, not lines.
- The foreground, midground and background all exist in the main screenshot.
