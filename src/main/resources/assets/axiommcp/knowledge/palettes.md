# Palettes and gradient ramps

Ready-made block mixes for the `palette` argument of `fill`, `paint`, `paint_noise`, `replace`, `place_shape` and
friends, plus dark→light ramps for `autoshade` and `paint_gradient`. Block ids are plain Minecraft ids (`minecraft:`
prefix optional). Weights are relative: `stone 40, andesite 20` means two parts stone, one part andesite.

## How to pass a palette

A palette is either a single block or a weighted list; per-block choices are made with seeded noise, so the same
`seed` gives the same result.

```json
{ "palette": [ {"block": "stone", "weight": 40}, {"block": "andesite", "weight": 20}, {"block": "tuff", "weight": 10} ] }
```

A plain list gives every block the same share, and strings and weighted objects can be mixed:
`["stone", "andesite", {"block": "tuff", "weight": 0.5}]`. The lists below are written `block weight, ...` for
short.

For noise-driven painting, `paint_noise` uses the same list but distributes the blocks in noise **patches** (large
`scale`) instead of per-block randomness. The list order is the noise order, so blocks next to each other in the
list meet at patch borders: sort them by colour (dark to light) for soft transitions — that is what makes a hillside look natural instead of speckled. Use plain
weighted palettes for fine grain (a stone wall), and `paint_noise` for regions (a mountain flank).

## How to build your own palette

- **One base (50–70 %)**, one or two secondaries close in colour (15–25 % each), one or two accents (≤ 10 %).
- Neighbouring blocks should have similar brightness but slightly different hue or texture. Strong contrasts only for
  deliberate accents (trim, ores, flowers).
- Check unknown blocks with `block_info` (colour, family members, tags) and `find_blocks_by_color` (nearest blocks to
  a colour). `make_gradient` builds a ramp between two blocks or colours automatically.
- Avoid glazed terracotta, ores, command blocks, and anything with a block entity or a strongly patterned texture in
  large surfaces: it looks noisy.
- Stairs, slabs, walls and fences of the same family tie a building together; use `type_replace` to swap a whole
  family at once.

---

## Natural terrain

### Stone and mountains
- **Stone cliff** — general grey rock faces.
  `stone 40, andesite 22, tuff 14, cobblestone 10, gravel 5, diorite 4, deepslate 5`
- **Warm granite** — reddish mountain rock, canyon rims.
  `granite 35, stone 25, andesite 15, dripstone_block 10, coarse_dirt 8, tuff 7`
- **Dark rock / high alpine** — storm-grey summits, steep north faces.
  `deepslate 30, stone 25, tuff 20, andesite 15, blackstone 5, cobbled_deepslate 5`
- **Scree and talus** — slopes of broken rock at cliff bases.
  `gravel 35, cobblestone 25, andesite 20, stone 15, coarse_dirt 5`
- **Mossy rock** — damp rock in forests and near water.
  `stone 40, mossy_cobblestone 25, moss_block 15, andesite 10, cobblestone 10`
- **Limestone / chalk cliff** — pale white cliffs by the sea.
  `calcite 30, diorite 25, andesite 20, stone 15, white_terracotta 10`

### Snow and ice
- **Snowy peak** — snow cap with a little exposed rock.
  `snow_block 70, packed_ice 6, stone 12, andesite 8, calcite 4`
- **Snowfield / tundra ground** — flat cold ground.
  `snow_block 55, podzol 15, coarse_dirt 10, gravel 10, stone 10`
- **Glacier** — blue ice with white streaks.
  `packed_ice 40, snow_block 25, ice 15, blue_ice 15, calcite 5`

### Sand, desert and badlands
- **Beach** — gentle shore band.
  `sand 82, gravel 8, sandstone 6, clay 4`
- **Desert sand** — dunes and flats.
  `sand 75, red_sand 8, sandstone 8, coarse_dirt 4, terracotta 5`
- **Red desert** — mesa tops and red dunes.
  `red_sand 55, red_sandstone 20, terracotta 10, orange_terracotta 10, coarse_dirt 5`
- **Desert rock** — canyon and mesa faces, under dunes.
  `sandstone 40, cut_sandstone 15, smooth_sandstone 10, red_sandstone 20, terracotta 15`
- **Badlands strata** — stack as horizontal layers 2–4 blocks thick (see the Lua strata script in `lua`).
  `terracotta, orange_terracotta, terracotta, yellow_terracotta, brown_terracotta, white_terracotta, red_terracotta,
  light_gray_terracotta`

### Soils and vegetation
- **Meadow** — open grass with tiny variation.
  `grass_block 92, moss_block 4, coarse_dirt 4`
- **Forest floor** — under oaks and spruces.
  `grass_block 50, podzol 22, coarse_dirt 10, moss_block 8, rooted_dirt 6, dirt 4`
- **Taiga** — cold spruce forest.
  `podzol 45, grass_block 25, coarse_dirt 12, snow_block 8, gravel 5, moss_block 5`
- **Savanna** — dry grassland, acacia country.
  `grass_block 55, coarse_dirt 25, dirt 8, sand 6, gravel 6`
- **Jungle** — dense and wet.
  `grass_block 38, moss_block 22, podzol 16, rooted_dirt 10, mud 6, mossy_cobblestone 4, coarse_dirt 4`
- **Swamp** — soggy ground around dark water.
  `mud 28, moss_block 20, grass_block 25, clay 10, muddy_mangrove_roots 10, dirt 7`
- **Dead / burnt ground** — wasteland, battlefield, burnt forest.
  `coarse_dirt 40, podzol 15, gravel 15, mud 10, cobblestone 10, coal_block 5, blackstone 5`
- **Mushroom fields** — fantasy soil.
  `mycelium 65, podzol 15, coarse_dirt 10, red_mushroom_block 5, brown_mushroom_block 5`
- **Cherry grove** — pink forest floor (leaves and logs below under "wood").
  `grass_block 78, moss_block 12, coarse_dirt 6, podzol 4`

### Paths and roads
- **Dirt path** — country lane; mix into the edges with grass.
  `dirt_path 55, coarse_dirt 25, gravel 12, dirt 8`
- **Cobbled road** — worn town road.
  `cobblestone 35, stone 25, andesite 15, mossy_cobblestone 10, gravel 10, stone_bricks 5`
- **Gravel track** — river banks, mines.
  `gravel 60, coarse_dirt 15, andesite 15, cobblestone 10`

### Water, caves and special terrain
- **Ocean floor** — beyond the beach.
  `sand 48, gravel 25, clay 12, dirt 8, cobblestone 4, prismarine 3`
- **Coral reef** — warm shallow water; add sea grass and kelp with scripts.
  `tube_coral_block 14, brain_coral_block 14, bubble_coral_block 14, fire_coral_block 14, horn_coral_block 14, sand 30`
- **River bed** — carved channel.
  `sand 35, gravel 30, clay 15, dirt 12, mud 8`
- **Lush cave** — moss, clay pools, drips.
  `moss_block 38, stone 28, clay 10, dripstone_block 10, rooted_dirt 6, tuff 8`
- **Dripstone cave** — dry, brown and grey.
  `dripstone_block 40, stone 25, tuff 15, calcite 10, granite 10`
- **Volcanic** — dark slopes around a crater.
  `basalt 30, blackstone 25, smooth_basalt 15, magma_block 10, obsidian 8, tuff 7, cobbled_deepslate 5`
- **Lava crust** — the glowing surface just around lava.
  `magma_block 35, blackstone 35, basalt 20, obsidian 10`
- **Amethyst geode** — layers from the outside in (apply as nested shells, not as a mix):
  `smooth_basalt` → `calcite` → `amethyst_block` (some `budding_amethyst`) → air.

### Other dimensions
- **Nether wastes** — `netherrack 78, soul_sand 8, soul_soil 6, magma_block 4, blackstone 4`
- **Crimson forest** — `crimson_nylium 55, netherrack 25, nether_wart_block 15, shroomlight 5`
- **Warped forest** — `warped_nylium 55, netherrack 20, warped_wart_block 20, shroomlight 5`
- **Basalt deltas** — `basalt 40, smooth_basalt 25, blackstone 20, magma_block 8, soul_soil 7`
- **End island** — `end_stone 90, end_stone_bricks 6, purpur_block 4`
- **End city** — `purpur_block 50, purpur_pillar 15, end_stone_bricks 30, magenta_terracotta 5`

---

## Buildings

### Stone masonry
- **Medieval stone base** — plinth and castle walls.
  `stone_bricks 45, cobblestone 22, mossy_stone_bricks 10, cracked_stone_bricks 10, andesite 8, stone 5`
- **Ruined castle** — heavily weathered: also try the weathering Lua script in `lua`.
  `mossy_stone_bricks 30, cracked_stone_bricks 22, stone_bricks 18, mossy_cobblestone 15, cobblestone 10, moss_block 5`
- **Mossy ruins** — overgrown temple floors and walls.
  `mossy_cobblestone 30, cobblestone 22, mossy_stone_bricks 20, stone_bricks 10, cracked_stone_bricks 10, moss_block 8`
- **Cottage foundation** — rough field-stone base.
  `cobblestone 40, mossy_cobblestone 18, stone 20, andesite 12, gravel 10`
- **Gothic cathedral** — pale, polished and dark trim.
  `stone_bricks 40, polished_andesite 22, calcite 14, smooth_stone 12, deepslate_bricks 12`
- **Deepslate dungeon** — dark halls and crypts.
  `deepslate_bricks 35, cracked_deepslate_bricks 18, deepslate_tiles 20, polished_deepslate 12, cobbled_deepslate 10, tuff 5`
- **Blackstone keep** — villain's fortress, nether bastions.
  `polished_blackstone_bricks 40, blackstone 25, cracked_polished_blackstone_bricks 15, basalt 10, gilded_blackstone 2, deepslate 8`
- **Desert city** — sun-baked walls.
  `sandstone 30, smooth_sandstone 28, cut_sandstone 20, white_terracotta 10, orange_terracotta 6, light_gray_terracotta 6`
- **Prismarine ruin** — drowned temple.
  `prismarine_bricks 42, prismarine 30, dark_prismarine 20, moss_block 5, sea_lantern 3`

### Timber, plaster and wood
- **Timber-frame infill** (the panels between frame beams) — `white_terracotta 60, calcite 22, diorite 18`
- **Timber-frame beams** — `stripped_dark_oak_log 70, dark_oak_log 20, dark_oak_planks 10` (place beams as lines with `draw_path`
  or `fill`, then infill panels).
- **Rustic cottage walls** — `oak_planks 45, spruce_planks 20, birch_planks 10, stripped_spruce_log 15, oak_log 10`
- **Dark gothic wood** — `dark_oak_planks 45, spruce_planks 25, stripped_dark_oak_log 20, blackstone 10`
- **Cherry cottage** — `cherry_planks 50, stripped_cherry_log 25, bamboo_planks 10, white_terracotta 10, cherry_log 5`
- **Cherry canopy** — leaves for trees (also `pink_petals` on the floor as decoration): `cherry_leaves 100`
- **Bamboo pavilion** — `bamboo_planks 45, bamboo_mosaic 20, stripped_bamboo_block 20, spruce_planks 15`
- **Mangrove stilts** — `mangrove_planks 45, mangrove_log 25, stripped_mangrove_log 20, muddy_mangrove_roots 10`
- **Oak leaves mix** (so leaf crowns are not one flat green) — `oak_leaves 60, azalea_leaves 10, flowering_azalea_leaves 5, jungle_leaves 15, birch_leaves 10`

### Roofs
- **Red tile roof** — `bricks 60, red_terracotta 18, brown_terracotta 12, terracotta 10`
- **Slate roof** — `deepslate_tiles 45, deepslate_bricks 22, polished_deepslate 18, cracked_deepslate_tiles 10, tuff 5`
- **Wooden shingle** — `dark_oak_planks 50, spruce_planks 30, stripped_dark_oak_log 10, oak_planks 10`
- **Thatch** — `hay_block 80, dried_kelp_block 12, moss_block 8`
- **Fantasy copper roof** — `oxidized_cut_copper 40, weathered_cut_copper 30, exposed_cut_copper 15, cut_copper 5, warped_planks 10`
- **Fantasy purple roof** — `purpur_block 35, purple_terracotta 25, amethyst_block 15, magenta_terracotta 15, crying_obsidian 5, purple_concrete 5`
- **Snow-covered roof** — `snow_block 70, calcite 15, spruce_planks 15` (just the top rows)
- **Modern roof / slab** — `gray_concrete 60, light_gray_concrete 25, stone 15`

### Modern and quartz
- **Modern white** — `white_concrete 40, light_gray_concrete 22, smooth_quartz 20, calcite 10, gray_concrete 8`
- **Modern concrete grey** — `light_gray_concrete 45, gray_concrete 30, stone 15, smooth_basalt 10`
- **Modern accent** — `black_concrete 50, deepslate 20, blackstone 20, gray_concrete 10`

---

## Gradient ramps (dark → light)

Use for `autoshade` custom palettes (dark → light along the shade direction) and for `paint_gradient` (first entry at
`from`, last at `to`). Keep 5–9 blocks, adjacent entries close in colour. These are starting points: run
`make_gradient` between the end blocks to get a perceptually even ramp and compare, then drop entries that stick out.

- **Neutral stone** — `blackstone, deepslate, tuff, stone, andesite, diorite, calcite, white_concrete`
- **Warm stone** — `blackstone, deepslate, granite, stone, andesite, polished_andesite, diorite`
- **Sand and sandstone** — `terracotta, red_sand, sandstone, sand, smooth_sandstone, end_stone`
- **Badlands warm** — `brown_terracotta, red_terracotta, orange_terracotta, yellow_terracotta, white_terracotta`
- **Grassland shade** — `green_terracotta, moss_block, grass_block, lime_terracotta, lime_concrete_powder`
- **Frost and snow shade** — `light_gray_terracotta, light_gray_concrete, calcite, packed_ice, snow_block, white_concrete`
- **Timber** — `dark_oak_planks, spruce_planks, oak_planks, birch_planks, stripped_birch_log`
- **Copper patina** (hue, not brightness) — `cut_copper, exposed_cut_copper, weathered_cut_copper, oxidized_cut_copper`
- **Dusk sky / fantasy** — `black_concrete, purple_concrete, magenta_concrete, pink_concrete, white_concrete`
- **Lava glow** — `blackstone, red_nether_bricks, netherrack, magma_block, orange_terracotta, shroomlight`
- **Deep ocean to shallow** — `deepslate, dark_prismarine, prismarine, sand, sandstone` (floors seen through water)
- **Cherry blossom** — `pink_terracotta, pink_concrete, pink_wool, pink_concrete_powder, white_wool`

### Ramp tips
- **Dither** (`linear` or `bezier` dithering in `paint_gradient`) blends the borders between two steps with noise; use it
  for natural surfaces. `nearest` gives hard bands, good for stylised art.
- For vertical gradients on a build (light at the top, dark at the base) use a planar gradient with `from` at the foot
  and `to` at the roof; for a glowing orb, use the spherical mode with the orb's centre.
- `autoshade` wants the **darkest first** and benefits from the same material family: shaded stone to lit stone.
- For terrain, ramps work best when combined with a mask: gradient only on `block = stone & angle < 50` so grass and
  flat tops stay untouched.
