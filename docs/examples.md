# Worked examples

Six complete sessions, written as the tool calls an MCP client sends, in order. Each code block is one
`tools/call`: `tool` is the tool name and `arguments` its arguments. The coordinates assume flat-ish ground around
y = 64 near the player; in a real session take them from `get_context` and `get_heightmap`. Every call here is checked
against the real tool schemas by the unit tests.

Results are not shown. Every edit answers with `changed_blocks`, `bounds` and `history_index`; note the first
`history_index` of a session, because `revert_to` with it undoes the whole session.

## 1. A mountain with a snowy peak

Goal: a main peak with a sub-peak and a ridge, gullies, rock colours by altitude and a snow cap. Area about 120 × 120 blocks around [200, 64, -120].

Check readiness and limits, then where the player is:

```json
{"tool": "server_info", "arguments": {}}
```

```json
{"tool": "get_context", "arguments": {}}
```

Look at the site from above (every 4th column, ignoring trees):

```json
{
  "tool": "get_heightmap",
  "arguments": {
    "area": {"min": [140, -180], "max": [260, -60]},
    "step": 4,
    "ignore": ["leaves", "foliage"]
  }
}
```

Before pictures from two diagonals (`wait_seconds` returns the image in the same answer):

```json
{
  "tool": "screenshot",
  "arguments": {
    "poses": [{"position": [130, 110, -190], "look_at": [200, 80, -120], "label": "before NW"}, {"position": [270, 100, -50], "look_at": [200, 80, -120], "label": "before SE"}],
    "contact_sheet": true,
    "wait_seconds": 30
  }
}
```

Main mass in the stand-in block `stone`, melded into the ground (with `metaball_range` the box padded by 4 × range per axis may hold at most 1,000,000 blocks, so this size allows a range of 5 at most):

```json
{
  "tool": "place_shape",
  "arguments": {
    "shape": "cone",
    "center": [200, 64, -120],
    "size": [90, 60, 90],
    "pivot_from_base": true,
    "metaball_range": 4,
    "palette": "stone"
  }
}
```

A lower sub-peak, a different shape and size:

```json
{
  "tool": "place_shape",
  "arguments": {
    "shape": "supersphere",
    "center": [230, 64, -98],
    "size": [50, 38, 46],
    "exponent": 2.4,
    "pivot_from_base": true,
    "metaball_range": 6,
    "palette": "stone"
  }
}
```

A ridge connecting the peaks:

```json
{
  "tool": "draw_path",
  "arguments": {
    "points": [{"pos": [200, 118, -120]}, {"pos": [214, 104, -110]}, {"pos": [230, 98, -98]}],
    "curve": "catmull_rom",
    "profile": "round",
    "radius": 5,
    "end_radius": 3,
    "palette": "stone"
  }
}
```

A gully down the north-west flank (repeat with other strokes that fork and merge):

```json
{
  "tool": "sculpt",
  "arguments": {
    "target": {"stroke": {"points": [[178, 104, -138], [171, 94, -145], [165, 84, -151], [158, 74, -157]], "brush": {"shape": "sphere", "radius": 4}}},
    "mode": "subtract",
    "strength": 0.7
  }
}
```

Smooth along a stroke (smooth brushes go up to radius 32):

```json
{
  "tool": "smooth",
  "arguments": {
    "target": {"stroke": {"points": [[182, 92, -138], [200, 104, -120], [216, 96, -108], [232, 86, -96]], "brush": {"shape": "sphere", "radius": 24}}},
    "strength": 2,
    "fix_edges": true,
    "iterations": 2
  }
}
```

Break up the putty look near the top:

```json
{
  "tool": "roughen",
  "arguments": {
    "target": {"stroke": {"points": [[192, 112, -126], [204, 114, -116], [214, 104, -110]], "brush": {"shape": "sphere", "radius": 12}}},
    "ratio": 0.2
  }
}
```

Remove geometric regularity with a large, gentle warp:

```json
{
  "tool": "distort",
  "arguments": {
    "target": {"stroke": {"points": [[180, 80, -140], [200, 90, -120], [222, 82, -100]], "brush": {"shape": "sphere", "radius": 30}}},
    "scale": 16,
    "strength": 2,
    "iterations": 2
  }
}
```

Rock colours in patches (palette sorted dark to light, so neighbours in the noise are similar):

```json
{
  "tool": "paint_noise",
  "arguments": {
    "target": {"box": {"min": [148, 60, -172], "max": [254, 126, -66]}},
    "mask": "block=stone",
    "palette": [{"block": "deepslate", "weight": 8}, {"block": "tuff", "weight": 15}, {"block": "stone", "weight": 50}, {"block": "andesite", "weight": 20}, {"block": "cobblestone", "weight": 7}],
    "scale_xyz": [10, 14, 10],
    "surface_only": true,
    "seed": 7
  }
}
```

Grass on the gentle lower slopes (angle 90 = flat):

```json
{
  "tool": "replace",
  "arguments": {
    "target": {"box": {"min": [148, 60, -172], "max": [254, 88, -66]}},
    "from": ["#minecraft:base_stone_overworld"],
    "palette": "grass_block",
    "mask": "above=air & angle>=60"
  }
}
```

Snow layers on the exposed flat tops above y = 98:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [170, 98, -150], "max": [240, 126, -84]}},
    "palette": "snow",
    "mask": "block=air & below=[stone,andesite,tuff,cobblestone,deepslate] & angle>=50"
  }
}
```

Reshape those layers into drifts:

```json
{
  "tool": "smooth_snow",
  "arguments": {
    "target": {"box": {"min": [170, 97, -150], "max": [240, 126, -84]}}
  }
}
```

Look at the result in low evening light and compare with the before pictures:

```json
{
  "tool": "screenshot",
  "arguments": {
    "poses": [{"position": [130, 110, -190], "look_at": [200, 80, -120], "label": "after NW"}, {"position": [270, 100, -50], "look_at": [200, 80, -120], "label": "after SE"}, {"position": [120, 70, -120], "look_at": [200, 90, -120], "label": "eye level W"}],
    "contact_sheet": true,
    "time_of_day": 12600,
    "wait_seconds": 30
  }
}
```

## 2. A stone bridge over a river

Goal: an arched stone bridge with wall railings across a river that runs north-south at x = 300..324, road at y = 66.

Find the banks and the river bed:

```json
{
  "tool": "get_heightmap",
  "arguments": {
    "area": {"min": [290, 30], "max": [334, 50]},
    "step": 1,
    "ignore": ["fluids"]
  }
}
```

Abutments on both banks:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [296, 60, 38], "max": [300, 65, 42]}},
    "palette": [{"block": "stone_bricks", "weight": 6}, {"block": "mossy_stone_bricks", "weight": 1}],
    "seed": 1
  }
}
```

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [324, 60, 38], "max": [328, 65, 42]}},
    "palette": [{"block": "stone_bricks", "weight": 6}, {"block": "mossy_stone_bricks", "weight": 1}],
    "seed": 2
  }
}
```

The arched deck, five blocks wide (flat profile, radius 2), with stairs and slabs for a smooth slope:

```json
{
  "tool": "draw_path",
  "arguments": {
    "points": [{"pos": [300, 66, 40]}, {"pos": [324, 66, 40]}],
    "curve": "catenary",
    "inverted": true,
    "slack": 15,
    "profile": "flat",
    "radius": 2,
    "stairs_and_slabs": true,
    "palette": [{"block": "stone_bricks", "weight": 6}, {"block": "cracked_stone_bricks", "weight": 1}, {"block": "mossy_stone_bricks", "weight": 1}],
    "seed": 3
  }
}
```

Railings: the same curve one block higher along both edges (walls connect thanks to update_blocks):

```json
{
  "tool": "draw_path",
  "arguments": {
    "points": [{"pos": [300, 67, 38]}, {"pos": [324, 67, 38]}],
    "curve": "catenary",
    "inverted": true,
    "slack": 15,
    "radius": 0,
    "palette": "stone_brick_wall",
    "keep_existing": true
  }
}
```

```json
{
  "tool": "draw_path",
  "arguments": {
    "points": [{"pos": [300, 67, 42]}, {"pos": [324, 67, 42]}],
    "curve": "catenary",
    "inverted": true,
    "slack": 15,
    "radius": 0,
    "palette": "stone_brick_wall",
    "keep_existing": true
  }
}
```

Lanterns on the end posts:

```json
{
  "tool": "set_blocks",
  "arguments": {
    "blocks": [{"pos": [300, 68, 38], "block": "lantern"}, {"pos": [300, 68, 42], "block": "lantern"}, {"pos": [324, 68, 38], "block": "lantern"}, {"pos": [324, 68, 42], "block": "lantern"}]
  }
}
```

A worn path leading to the bridge:

```json
{
  "tool": "draw_path",
  "arguments": {
    "points": [{"pos": [270, 65, 40]}, {"pos": [285, 65, 41]}, {"pos": [296, 66, 40]}],
    "curve": "catmull_rom",
    "profile": "flat",
    "radius": 1,
    "extend_to_ground": true,
    "palette": [{"block": "dirt_path", "weight": 5}, {"block": "coarse_dirt", "weight": 2}, {"block": "gravel", "weight": 1}],
    "seed": 4
  }
}
```

```json
{
  "tool": "screenshot",
  "arguments": {
    "poses": [{"position": [312, 64, 10], "look_at": [312, 68, 40], "label": "from river"}, {"position": [280, 80, 60], "look_at": [312, 66, 40], "label": "3/4 view"}],
    "contact_sheet": true,
    "wait_seconds": 30
  }
}
```

## 3. A small timber house with a hipped roof, and a turned copy

Goal: a 9 × 7 timber-framed cottage on a stone plinth at x = 400..408, z = 0..6 (ground y = 63), then a second one rotated and placed nearby with `copy`/`paste`.

Check that the plot is level:

```json
{
  "tool": "get_heightmap",
  "arguments": {
    "area": {"min": [396, -4], "max": [412, 10]}
  }
}
```

Mark the footprint (the result contains the annotation's `uuid`; keep it for the clean-up):

```json
{
  "tool": "annotate",
  "arguments": {
    "kind": "box",
    "min": [400, 63, 0],
    "max": [408, 63, 6],
    "color": "#ffaa00"
  }
}
```

Stone plinth (a plain list gives equal shares; repeat a block to weight it):

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [400, 63, 0], "max": [408, 63, 6]}},
    "palette": ["cobblestone", "cobblestone", "mossy_cobblestone", "stone"],
    "seed": 5
  }
}
```

Walls of plaster infill:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [400, 64, 0], "max": [408, 68, 6]}},
    "mode": "walls",
    "palette": "white_terracotta"
  }
}
```

One corner post, then `array` copies it to the other corners:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [400, 64, 0], "max": [400, 68, 0]}},
    "palette": "stripped_oak_log"
  }
}
```

```json
{
  "tool": "array",
  "arguments": {
    "target": {"box": {"min": [400, 64, 0], "max": [400, 68, 0]}},
    "mode": "translate",
    "count": 1,
    "step": [8, 0, 0]
  }
}
```

```json
{
  "tool": "array",
  "arguments": {
    "target": {"box": {"min": [400, 64, 0], "max": [408, 68, 0]}},
    "mode": "translate",
    "count": 1,
    "step": [0, 0, 6],
    "mask": "block=air | block=white_terracotta"
  }
}
```

A horizontal beam on the long sides under the eaves:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [400, 68, 0], "max": [408, 68, 6]}},
    "mode": "walls",
    "palette": "stripped_oak_log[axis=x]",
    "mask": "z=0 | z=6"
  }
}
```

Floor:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [401, 63, 1], "max": [407, 63, 5]}},
    "palette": "spruce_planks"
  }
}
```

Door (both halves), windows and window sills:

```json
{
  "tool": "set_blocks",
  "arguments": {
    "blocks": [{"pos": [404, 64, 0], "block": "spruce_door[facing=north,half=lower]"}, {"pos": [404, 65, 0], "block": "spruce_door[facing=north,half=upper]"}, {"pos": [402, 66, 0], "block": "glass_pane"}, {"pos": [406, 66, 0], "block": "glass_pane"}, {"pos": [402, 66, 6], "block": "glass_pane"}, {"pos": [406, 66, 6], "block": "glass_pane"}, {"pos": [400, 66, 3], "block": "glass_pane"}, {"pos": [408, 66, 3], "block": "glass_pane"}, {"pos": [402, 65, -1], "block": "spruce_trapdoor[facing=north,half=top]"}, {"pos": [406, 65, -1], "block": "spruce_trapdoor[facing=north,half=top]"}]
  }
}
```

A hipped roof with a one-block overhang on every side:

```json
{
  "tool": "place_shape",
  "arguments": {
    "shape": "pyramid",
    "center": [404, 69, 3],
    "size": [11, 6, 9],
    "pivot_from_base": true,
    "hollow": true,
    "palette": [{"block": "dark_oak_planks", "weight": 3}, {"block": "spruce_planks", "weight": 2}],
    "seed": 6
  }
}
```

A chimney that stands above the roof:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [406, 66, 4], "max": [406, 74, 4]}},
    "palette": ["bricks", "bricks", "mud_bricks"]
  }
}
```

```json
{
  "tool": "set_blocks",
  "arguments": {
    "blocks": [{"pos": [406, 75, 4], "block": "campfire[lit=true,signal_fire=false]"}]
  }
}
```

Remove the footprint marker by the `uuid` `annotate` returned (without a UUID it would also delete the user's own annotations):

```json
{
  "tool": "clear_annotations",
  "arguments": {
    "uuid": "3f2b8c1e-5d4a-4e7b-9c6f-1a2b3c4d5e6f"
  }
}
```

Copy the house (solid blocks only) and paste a second one, turned a quarter, standing on the ground:

```json
{
  "tool": "copy",
  "arguments": {
    "target": {"box": {"min": [399, 63, -1], "max": [409, 76, 7]}},
    "name": "Timber cottage"
  }
}
```

```json
{
  "tool": "paste",
  "arguments": {
    "position": [424, 64, 10],
    "anchor": "bottom_center",
    "rotate": 90,
    "snap_to_ground": true,
    "keep_existing": true
  }
}
```

Keep it in the blueprint library for later:

```json
{
  "tool": "save_blueprint",
  "arguments": {
    "name": "Timber cottage",
    "file": "examples/timber_cottage",
    "tags": ["house", "medieval"]
  }
}
```

```json
{
  "tool": "screenshot",
  "arguments": {
    "poses": [{"position": [390, 72, -14], "look_at": [404, 67, 3], "label": "front 3/4"}, {"position": [404, 65, -12], "look_at": [404, 66, 0], "label": "eye level"}],
    "contact_sheet": true,
    "wait_seconds": 30
  }
}
```

## 4. Scattering trees, boulders and grass

Goal: a light oak grove with boulders and grass tufts on a meadow around [540, 64, 20]. One tree is built, saved as a blueprint and stamped many times.

Build one tree at a free spot: trunk, then a leaf crown that melds into a slightly squashed ball:

```json
{
  "tool": "fill",
  "arguments": {
    "target": {"box": {"min": [500, 64, 0], "max": [500, 69, 0]}},
    "palette": "oak_log"
  }
}
```

```json
{
  "tool": "place_shape",
  "arguments": {
    "shape": "sphere",
    "center": [500, 71, 0],
    "size": [7, 6, 7],
    "palette": "oak_leaves[persistent=true]",
    "keep_existing": true
  }
}
```

```json
{
  "tool": "set_blocks",
  "arguments": {
    "blocks": [{"pos": [500, 70, 0], "block": "oak_log"}, {"pos": [501, 69, 0], "block": "oak_log[axis=x]"}, {"pos": [502, 70, 0], "block": "oak_log"}]
  }
}
```

Save it as a blueprint and remove the original. Saves always go into the library's `Axiom MCP/` folder, so the
result's `file` is `Axiom MCP/examples/round_oak.bp`:

```json
{
  "tool": "copy",
  "arguments": {
    "target": {"box": {"min": [496, 64, -4], "max": [504, 74, 4]}},
    "name": "Round oak"
  }
}
```

```json
{
  "tool": "save_blueprint",
  "arguments": {
    "name": "Round oak",
    "file": "examples/round_oak",
    "tags": ["tree", "oak"]
  }
}
```

```json
{
  "tool": "clear",
  "arguments": {
    "target": {"box": {"min": [496, 64, -4], "max": [504, 74, 4]}},
    "only": ["oak_log", "oak_leaves"]
  }
}
```

Check the scatter first (clustered points on the terrain surface, a dry run counts the blocks):

```json
{
  "tool": "stamp",
  "arguments": {
    "blueprints": [{"file": "Axiom MCP/examples/round_oak.bp", "weight": 1}],
    "points": [[528, 8], [532, 13], [526, 16], [535, 19], [529, 23], [548, 30], [552, 34], [546, 37], [560, 12]],
    "random_yaw": true,
    "random_flip": true,
    "min_spacing": 4,
    "keep_existing": true,
    "seed": 11,
    "dry_run": true
  }
}
```

Then stamp for real (one history entry for all trees):

```json
{
  "tool": "stamp",
  "arguments": {
    "blueprints": [{"file": "Axiom MCP/examples/round_oak.bp", "weight": 1}],
    "points": [[528, 8], [532, 13], [526, 16], [535, 19], [529, 23], [548, 30], [552, 34], [546, 37], [560, 12]],
    "random_yaw": true,
    "random_flip": true,
    "min_spacing": 4,
    "keep_existing": true,
    "seed": 11
  }
}
```

A group of boulders (repeat with radius 2 and 4 nearby, an odd number in total):

```json
{
  "tool": "rock",
  "arguments": {
    "target": {"stroke": {"points": [[540, 65, 26], [542, 65, 27]], "brush": {"shape": "sphere", "radius": 3}}},
    "palette": [{"block": "stone", "weight": 5}, {"block": "andesite", "weight": 3}, {"block": "mossy_cobblestone", "weight": 1}],
    "noisiness": 0.6,
    "extend_to_ground": true,
    "seed": 2
  }
}
```

Grass tufts with Axiom's own preset. It is a `per_block` preset (see `mode` in `list_lua_presets`) that works on the air above the grass, hence the mask. Flowers and Leafy Bushes are `once` presets and take an `anchor` instead:

```json
{
  "tool": "run_lua",
  "arguments": {
    "preset": "Grass",
    "target": {"box": {"min": [520, 64, 0], "max": [565, 66, 45]}},
    "mask": "block=air & below=grass_block"
  }
}
```

Check the layout from above: clusters and clearings, no rows:

```json
{
  "tool": "top_down_map",
  "arguments": {
    "center": [540, 20],
    "radius": 40,
    "grid_step": 8,
    "ignore_leaves": false
  }
}
```

## 5. Lua: badlands strata and a spiral staircase

Goal: colour a canyon wall in wobbly terracotta bands (the strata script from the Lua guide), then add a spiral staircase with `mode: once`.

Try it on a small box first (dry run: counts only, printed output is returned):

```json
{
  "tool": "run_lua",
  "arguments": {
    "mode": "per_block",
    "target": {"box": {"min": [600, 50, 0], "max": [616, 56, 16]}},
    "script": "local bands = { blocks.terracotta, blocks.orange_terracotta, blocks.terracotta, blocks.yellow_terracotta,\n  blocks.brown_terracotta, blocks.white_terracotta, blocks.white_terracotta, blocks.red_terracotta,\n  blocks.terracotta, blocks.light_gray_terracotta }\nif not isSolid(getBlock(x, y, z)) then return nil end\nlocal wobble = getSimplexNoise(x * 0.02, 0, z * 0.02, 5) * 8\nlocal grain = getSimplexNoise(x * 0.06, y * 0.35, z * 0.06, 9)\nlocal band = math.floor((y + wobble) / 2.5 + grain * 0.9)\nreturn bands[band % #bands + 1]\n",
    "dry_run": true
  }
}
```

Then on the whole wall, only on visible surface blocks:

```json
{
  "tool": "run_lua",
  "arguments": {
    "mode": "per_block",
    "target": {"box": {"min": [600, 40, 0], "max": [660, 90, 60]}},
    "script": "local bands = { blocks.terracotta, blocks.orange_terracotta, blocks.terracotta, blocks.yellow_terracotta,\n  blocks.brown_terracotta, blocks.white_terracotta, blocks.white_terracotta, blocks.red_terracotta,\n  blocks.terracotta, blocks.light_gray_terracotta }\nif not isSolid(getBlock(x, y, z)) then return nil end\nlocal wobble = getSimplexNoise(x * 0.02, 0, z * 0.02, 5) * 8\nlocal grain = getSimplexNoise(x * 0.06, y * 0.35, z * 0.06, 9)\nlocal band = math.floor((y + wobble) / 2.5 + grain * 0.9)\nreturn bands[band % #bands + 1]\n",
    "mask": "surface",
    "description": "badlands strata"
  }
}
```

Free the stair shaft, then run the staircase script at an anchor with arguments:

```json
{
  "tool": "clear",
  "arguments": {
    "target": {"cylinder": {"center": [640, 64, 30], "radius": 5, "height": 26}}
  }
}
```

```json
{
  "tool": "run_lua",
  "arguments": {
    "mode": "once",
    "anchor": [640, 64, 30],
    "script": "local radius = args.radius or 4\nlocal steps = args.steps or 24\nlocal perTurn = args.perTurn or 14\nfor i = 0, steps - 1 do\n  local a = i * 2 * math.pi / perTurn\n  setBlock(x, y + i, z, blocks.stripped_oak_log)\n  for r = 1, radius do\n    setBlock(x + math.floor(r * math.cos(a) + 0.5), y + i, z + math.floor(r * math.sin(a) + 0.5), blocks.oak_planks)\n  end\nend\nprint('steps placed: ' .. steps)\n",
    "args": {"radius": 4, "steps": 24, "perTurn": 14},
    "max_seconds": 10
  }
}
```

## 6. Reviewing and undoing

Goal: the user dislikes the last two steps. Look at the history, undo, and jump back to a known state.

What was done, newest first (`by` tells the AI's entries from the user's):

```json
{
  "tool": "list_history",
  "arguments": {
    "limit": 10
  }
}
```

Undo the two newest entries:

```json
{
  "tool": "undo",
  "arguments": {
    "steps": 2
  }
}
```

Bring one back:

```json
{
  "tool": "redo",
  "arguments": {
    "steps": 1
  }
}
```

Or jump to the state right after entry 12 (an index from an earlier edit result):

```json
{
  "tool": "revert_to",
  "arguments": {
    "history_index": 12
  }
}
```

Verify: how much bare stone stand-in is left on the mountain's surface?

```json
{
  "tool": "analyze_blocks",
  "arguments": {
    "target": {"box": {"min": [148, 60, -172], "max": [254, 126, -66]}},
    "mask": "block=stone & above=air",
    "top": 10
  }
}
```

Where it is (clusters with bounds), to fix it with a masked `paint_noise`:

```json
{
  "tool": "find_blocks",
  "arguments": {
    "blocks": ["stone"],
    "box": {"min": [148, 60, -172], "max": [254, 126, -66]},
    "limit": 20
  }
}
```
