# Production builds: changing an existing site

Built over MCP (no manual edits) in the test world on 2026-12-21. The starting point was the timber-frame house that an
earlier model run had built (`01-house-before.jpg`). The aim was to check that a model can work with what already exists:
read it, restyle it, extend it, move parts of it and reshape the land around it without damaging anything else.

| Image | What it shows |
|---|---|
| `01-house-before.jpg` | The house before any change |
| `02-overview-after.jpg` | Watchtower, house with deepslate roof, worn yard |
| `03-annex-garden-lake.jpg` | North annex (lean-to workshop) between house and garden, lake in the back |
| `04-tower-house.jpg` | Tower and house from the north-east, raised chimney |
| `05-annex-inner-door.jpg` | Inside the annex: the new door into the house |
| `06-after-smooth-overview.jpg` | Second run: tower and house after the masked `smooth` with `fill_palette` |
| `07-after-smooth-northwest.jpg` | Second run: house, garden and lake from the north-west |
| `08-annex-sign.jpg` | Second run: the "Werkstatt" sign written with `set_blocks` nbt next to the annex door |

## What was done (coordinates in the world)

1. **Roof restyle** — `replace` with `type_replace` over the roof box (144,-45,111)-(157,-39,127): 180 spruce/dark oak
   stairs and slabs became deepslate tile / cobbled deepslate. Every `facing`, `half` and `shape` was kept (0 property
   differences).
2. **Weathering** — `replace` `from: stone_bricks` with a stone/mossy/cracked mix on the ground floor walls (28 blocks).
3. **Annex** — workshop on the north side, x146..153, z108..113: foundation, floor, walls, a lean-to deepslate roof rising
   to the house, gable walls, windows, door, steps, crafting table, anvil, barrel, grindstone, lanterns, and a door cut into
   the house wall at (148,-54,114).
4. **Chimney** — the existing cap (campfire and slabs) was cut, the stack raised by 3 blocks and the cap pasted back on top.
5. **Yard** — `paint` with `surface_only` and the mask `block=grass_block & above=air & near(2)=<foundation blocks>`:
   109 grass blocks around the foundations became dirt path / coarse dirt / gravel; nothing else in the 16,929 positions
   of the box changed.
6. **Tree moved** — magic `select` (`compare=non_air`, mask `block=[birch_log,birch_leaves]`) selected a whole birch
   (102 blocks), `copy` with `cut` and `paste` with `anchor=bottom_center` and `snap_to_ground` replanted it south-east of
   the house; the old spot was empty afterwards.
7. **Watchtower** — x163..171, z116..124: plinth with `extend_to_ground`, tube shaft, platform, parapet, roof posts,
   hollow cone roof, door, ladder, slit windows, lanterns.
8. **Path** — 68 planned cells from the annex steps to the tower door, following `get_heightmap`, plants cleared first;
   57 were written (the mask allowed only grass and dirt ground).

## Checks and what they found

- Undo of everything (`revert_to -1`) restored the house box cell for cell, except one glass pane that the block updates
  had connected to a new neighbour. Redo of everything gave the built state again, but with raw states: four panes were
  unconnected and a lantern that the block updates had dropped (it had no support) was back, floating.
- A masked `smooth` next to the buildings changed no building block, but it copied fence and log material into the
  ground it grew, and undoing it left 16 dirt_path and grass cells turned into dirt (block updates under the briefly
  grown blocks).
- The annex foundation replaced four posts of the garden fence next to it: the footprint had not been read in full.

These findings led to server improvements: `block_update_changes` in every edit result, redo repeating the block
updates, block entity data in `set_blocks`, `fill_palette` for the terrain tools, the `teleport` tool, `description` for
copy and paste, and the guide section and prompt for working with existing builds.

## Second run with the fixes

The game was restarted with the updated mod. The site was unchanged after the restart (only 19 dirt cells had grown grass
again, vanilla regrowth); Axiom's history from before the restart is gone, as expected.

1. **Teleport** — `teleport` to (158,-59,136): the result gave the previous position and 81 of 81 chunks loaded, so all
   later reads covered the whole site.
2. **Block entity data** — one history entry ("annex: sign and filled barrel"): a wall sign with "Werkstatt" at
   (149,-54,107) and the existing barrel at (147,-54,110) filled in place (12 iron ingots, 32 oak planks, 5 bread).
   `read_blocks` returned both, the barrel contents read on the integrated server.
3. **Terrain next to the buildings** — masked `smooth` with `fill_palette` dirt/coarse dirt: 154 blocks changed, every
   grown block was dirt or coarse dirt (no fence or log material any more), and the house and tower boxes were unchanged
   except one fence reshape. **But** a diff of the whole site (x138..172, z100..136) against the snapshot taken before
   the restart showed damage outside those boxes: the smooth had grown blocks onto 16 cells of the yard path, and the
   block updates turned them into dirt. The result had reported `replaced: 16` with a warning, but its 8 examples did not
   name every cell. In addition, 56 grass blocks under grown blocks had died (random ticks, which no report sees).
4. **Repair** — `revert_to 0` undid the smooth and the grass replace; the 72 changed cells and the fence were written
   back from the snapshot with `set_blocks` `update_blocks:false`. Then the smooth was run again with the mask extended
   by `!below=dirt_path`: 138 blocks changed, `replaced: 0`. A `replace` with the mask `above=air & sky` turned the
   exposed dirt into grass (86 blocks). The whole-site diff then showed only intended changes, natural grass regrowth
   and the sign.

As a result, `block_update_changes` now lists every replaced block with its old state (`replaced_blocks`,
up to 256), so a model can write them back from the result alone, and the guides recommend `!below=dirt_path` for
terrain next to paths. Images 06-08 show the repaired state.
