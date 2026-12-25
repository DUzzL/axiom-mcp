# Mask expressions

A **mask** is a small boolean expression that is evaluated at every block position an edit would touch. The edit only
changes positions where the mask is true. Every block-writing tool accepts it as the `mask` option; `select` and
`modify_selection` use it too. It is the cheapest way to say "only the flat, exposed stone", "only next to water" or
"never touch logs and leaves" without transferring any block data.

Masks look at the world as it is **before** the edit. Use `dry_run=true` to see how many blocks a mask matches before
committing, and `analyze_blocks(mask=...)` to count them.

## 1. Syntax at a glance

| Expression | Meaning |
| --- | --- |
| `block = stone` | the block at the position is stone |
| `block != [stone, dirt]` | it is neither stone nor dirt |
| `above = air` | the block one higher (y+1) is air |
| `below = grass_block` | the block one lower (y-1) is grass |
| `adjacent = water` | any of the 4 horizontal neighbours is water |
| `neighbor = air` | any of the 6 face neighbours is air |
| `near(3) = water` | any block within a sphere of radius 3 is water |
| `biome = [plains, meadow]` | the biome is plains or meadow |
| `y < 62`, `x >= 100`, `z != 0` | coordinate comparisons |
| `angle >= 60` | surface slope comparison (see below) |
| `sky`, `surface`, `selected` | stand-alone conditions (see below) |
| `offset(0, 2, 0) { block = air }` | evaluate the inner mask two blocks higher |
| `!(block = water)` | not water (negation of a whole mask) |
| `(block = stone \| block = andesite) & above = air` | stone or andesite with air above |

- Case does not matter (input is lowercased). Whitespace is ignored.
- Block ids may be written with or without `minecraft:`. Use a namespace for other mods.
- Operators for blocks and biomes: `=` and `!=`. For numbers: `=`, `!=`, `<`, `<=`, `>`, `>=`.
- Combine with `&` (also `&&`, `and`), `|` (also `||`, `or`), `!` (not), and parentheses.

### Precedence
`( )` binds tightest, then `!`, then `&`, then `|`. **Add parentheses whenever you mix `&` and `|`**; it costs
nothing and removes any doubt.

## 2. Conditions in detail

### Block conditions
`<function> = <match>` or `<function> != <match>`.

| Function | Looks at |
| --- | --- |
| `block` | the position itself |
| `above` | `(x, y+1, z)` |
| `below` | `(x, y-1, z)` |
| `adjacent` | any of the 4 horizontal neighbours `(±1, 0, 0)` and `(0, 0, ±1)` — **not** up or down |
| `neighbor` | any of the 6 face neighbours (4 horizontal + above + below) |
| `near` / `near(r)` | any block in a **sphere** of radius `r` (default 1). Cost grows with `r`; keep it ≤ 8 on big areas |

For `block`, `above` and `below`, `!=` means "none of the listed blocks". For `adjacent`, `neighbor` and `near` the
quantifier is "any": `neighbor = air` is true if at least one face neighbour is air. To say "no neighbour is air",
write the negation explicitly: `!(neighbor = air)`. Avoid `!=` together with these three functions, since it is easy
to misread; check with `dry_run` if you do use it.

A **match** is one of:
- a block id: `stone`, `minecraft:oak_stairs` (any state of that block),
- a block with states: `oak_stairs[facing=east,half=top]`, `water[level=0]`, `snow[layers=1]`,
- a tag: `#logs`, `#minecraft:leaves`, `#base_stone_overworld` (tag ids from the game; a bare tag name is looked up
  in the vanilla tags, then in Axiom's own `axiom:`, `color:`, `material:` tags),
- a list in square brackets mixing all of those: `[stone, andesite, #logs, oak_stairs[half=top]]`.

Special blocks: `air` is ordinary air only. `cave_air` and `void_air` are separate block ids, so write
`[air, cave_air, void_air]` when you need every kind. `water` matches source and flowing water; add `[level=0]` for
source blocks only.

### Numeric conditions
`x`, `y`, `z` compare a world coordinate. `angle` compares the **slope** of the surface at the position:

| `angle` | Meaning |
| --- | --- |
| `+90` | perfectly flat floor — a surface facing straight up |
| `+45` | a 45° slope facing up |
| `0` | vertical wall |
| `-45` | overhang facing down |
| `-90` | flat ceiling — a surface facing straight down |

The angle is estimated from the solid blocks in a small neighbourhood (5×5×5) around the position, so it smooths
over single-block steps. Where that neighbourhood is empty or perfectly symmetric (open air far from any surface,
the middle of a solid mass) there is no direction and the comparison is **false**. Always combine `angle` with a
block condition or `surface`, so you know which blocks it is judged on.

Numeric expressions on the right-hand side are constants: integers, unary `-`, `+ - * /`, powers and parentheses —
`y < 60 + 4*3`, `angle >= -30`. They can not refer to other coordinates (`y > x` does not work). Division by zero
gives 0.

### Environment conditions
- `sky` — true when the position is at or above the highest block of its column, as computed by the mask engine's
  per-column height lookup. On open ground it is true; under a roof it should be false. How that lookup treats
  leaves and water is not guaranteed, so test a mask that depends on it (`analyze_blocks`, `dry_run`) before relying
  on it for foliage or shallow water.
- `surface` — the block has collision and at least one of its 6 neighbours has none. It is the "outer shell" of
  anything solid (including cave walls).
- `selected` — meant as "inside the user's current Axiom selection", but Axiom answers true for every position while
  its editor screen is closed (and when nothing is selected). Do not rely on it: use `target={"selection":true}`
  instead, which tests the real selection.
- `biome = plains`, `biome != [desert, badlands]`.

### offset
`offset(dx, dy, dz) { <mask> }` evaluates the inner mask at a shifted position. `dx/dy/dz` are constant numeric
expressions. Braces are required.
- `offset(0, 2, 0) { block = air }` — two blocks of headroom (together with `above = air`),
- `offset(0, 1, 0) { near(2) = water }` — the block above is close to water,
- `offset(1, 0, 1) { block = stone }` — a specific diagonal neighbour.

## 3. Practical examples

Each line is a complete value for the `mask` option. Heights assume the default overworld (sea surface block at
y = 62, ground around 64): replace them with the levels of your world from `get_context` and `get_heightmap`.

**Surfaces and exposure**
1. Snow on flat exposed tops: `angle >= 60 & sky`
2. Snow on gentle slopes too: `angle >= 35 & sky & block != [water, ice]`
3. Only the outer shell of a build: `surface`
4. Only solid blocks with air above (a top face): `above = air & block != air`
5. Only grass that can see the sky: `block = grass_block & sky`
6. Grass in shade (under roofs or overhangs; verify how it treats leaves): `block = grass_block & !sky`
7. Only cliffs (steep but not overhanging): `block = stone & angle > -20 & angle < 40`
8. Only overhangs and ceilings: `angle <= -30 & surface`
9. Only vertical-ish stone walls for vines or moss: `block = stone & angle >= -10 & angle <= 20 & adjacent = air`

**Materials and protection**
10. Never touch logs or leaves in a mixed area: `block != [#logs, #leaves]`
11. Everything except foliage and water: `block != [#logs, #leaves, water, air]`
12. Weather only stone-type blocks: `block = [stone_bricks, stone, cobblestone] & above = air`
13. Don't paint over what the user built from planks or wool: `block != [#planks, #wool, glass]`
14. Only blocks that are exactly this stair: `block = oak_stairs[facing=north,half=bottom]`

**Neighbours, water, moss**
15. Moss near water: `block = [stone, cobblestone, dirt] & near(3) = water`
16. Wet band just above the waterline: `block != air & y >= 62 & y <= 64 & near(2) = water & surface`
17. Sand only at the shore: `block = grass_block & y <= 65 & near(4) = water`
18. Lichen on ceilings of caves: `below = air & block = stone & y < 50`
19. Vines go where there is air next to a wall: `block = air & adjacent = [stone, mossy_stone_bricks] & y > 50`
20. The air spot on top of grass, where flowers or grass tufts go: `block = air & below = grass_block`
21. Edge of a path (the grass touching a path block): `block = grass_block & adjacent = dirt_path`
22. Avoid places next to fluids: `!(neighbor = [water, lava])`

**Altitude and coordinates**
23. Below sea level only: `y < 62`
24. Snow only high up on exposed slopes: `y >= 90 & angle >= 35 & sky`
25. Layered strata band of 8 blocks: `y >= 40 & y < 48`
26. A half-space (everything east of x=100): `x >= 100`
27. Inside a rectangle, without making a box: `x >= 10 & x <= 40 & z >= -20 & z <= 20`

**Selections and biomes** (with `target={"selection":true}` instead of the unreliable `selected` term)
28. Only the surface of the selection: `surface`
29. Rock only in dry biomes: `block = stone & biome = [desert, badlands, savanna]`
30. Only forest biomes: `biome = [forest, birch_forest, dark_forest]`
31. Tops in the selection that face the sky: `sky & above = air`

**Compound recipes**
32. "Mossy ruins": `block = [stone_bricks, cobblestone] & (near(2) = water | !sky | below = moss_block)`
33. "Snow cap with exposed rock on steep faces": snow `angle >= 45 & sky`; rock `angle < 45 & y >= 90`
34. "Erosion at the cliff base": `block = stone & y <= 66 & angle < 50 & neighbor = air`

## 4. Tips and gotchas

- **Test first.** `analyze_blocks(target, mask)` or `dry_run=true` tell you how many blocks match. A zero is usually a
  wrong block id or an `angle` used where there is no surface.
- **`angle` needs context.** On very thin features (a 1-block wall, a single leaf) the estimate is noisy. Combine with
  `surface` or a block condition.
- **`sky` depends on a per-column height lookup.** Do not assume how it treats leaves or water; confirm with a quick
  `analyze_blocks` count before painting a whole forest or sea floor with it.
- **`near(r)` is spherical, `adjacent` horizontal only.** For "next to a wall on any side" use `neighbor` or
  `near(1)`.
- **Which blocks are tested.** The mask is tested at the position being edited **before** the edit: with `fill` that is
  usually air in the target, with `paint`/`replace` it is the existing block. Choose `block = ...` accordingly.
- **Tags.** `#logs`, `#leaves`, `#planks`, `#wool`, `#flowers`, `#sand`, `#stone_bricks`, `#base_stone_overworld`,
  `#dirt` exist in vanilla; prefer tags over long lists. A misspelled tag may be rejected with an error.
- **Combine with edit options.** `keep_existing` and `replace_only` are applied in addition to the mask.
- **Errors.** A syntax error is reported with the offending position. Write `=` (not `==`) and `!=` (not `<>`).
- **Lua masks.** For logic that the expression language can not express (noise, strata, distances), do it in
  `run_lua` (see `lua`) instead of a mask.
