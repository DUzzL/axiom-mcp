# Drachenfels, the castle under the dragon (built over MCP)

On 2026-12-23 the first castle (below) was replaced by a much larger and more detailed one on the same place
(x -192 to 0, z -240 to 16). The dragon of 2026-12-21 stayed and now holds on to the great tower.

- **Crag** with soot scars, a gorge with drawbridge, a cave, a lake and terraced fields.
- **Castle:** barbican, three wards, great tower with armoury and map hall, chapel with coloured windows, crypt with the
  refuge of the villagers, king's house, garden, star tower with throne hall, library, alchemist's kitchen and observatory,
  dungeon, cistern, kitchens, forge, bakery, sickroom.
- **The attack:** the breath of the dragon has broken the roof of the knights' hall, the wall has a breach with a barricade
  of barrels, artillery and bucket chain are at work.
- **Village:** 14 half-timbered houses (three of them burnt), market with a linden tree, church, mill, smithy, inn.

187 covered spaces, 80 doors; all of it can be built in Survival. The places are in `docs/builds/ORTE.md` (German) under
"Drachenmark: Burg Drachenfels".

| | |
|---|---|
| ![Dragon over the castle](21-drachenfels-dragon-attack.jpg) Dragon over the castle | ![View from the arrival place](22-drachenfels-arrival.jpg) View from the arrival place |
| ![Below the great tower](23-drachenfels-keep.jpg) Below the great tower | ![Castle chapel](24-drachenfels-chapel.jpg) Castle chapel |
| ![Throne hall in the star tower](25-drachenfels-throne-hall.jpg) Throne hall in the star tower | ![From the east](26-drachenfels-from-the-east.jpg) From the east |
| ![Attack at night](27-drachenfels-night.jpg) Attack at night | ![The burning hall](28-drachenfels-burning-hall.jpg) The burning hall |

---

# First version: castle on a hill

The rest of this page describes the first castle of 2026-12-21. It does not stand any more; pictures 01 to 10 show it.


Built on 2026-12-21 in the test world, on an empty part of
the superflat plain north-west of spawn. Everything was placed through the MCP server: about 120 undoable history
entries, from index 4 (first terrain tile) to 129 (last fix), and 130-134 and 138 for the follow-up rework. Nothing was edited by hand.

| Image | What it shows |
|---|---|
| `01-hero-dusk.jpg` | Approach road, castle hill and lake at dusk |
| `02-from-the-lake.jpg` | The west cliff above the river and lake |
| `03-village-road.jpg` | The village at the foot of the hill, road up to the gate |
| `04-courtyard-from-the-gatehouse.jpg` | Courtyard seen from the gatehouse roof: chapel, keep, great hall, garden |
| `05-gate.jpg` | Gate with frame, lanterns and raised portcullis |
| `06-map.jpg` | `top_down_map` of the whole site (x -178..-2, z -178..-2) |
| `07-details.jpg` | Village, great hall (before the window fix), keep, gate front |
| `08-great-hall.jpg` | Great hall: throne on the dais, tables, banners, windows in the wall plane |
| `09-doors-after-review.jpg` | After rework: keep portal, hall double door, hall windows, keep doors from inside |
| `10-village-after-review.jpg` | After rework: village house with symmetric timber framing |

## Layout (world coordinates)

- **Hill:** plateau top at y -41, about 100 blocks wide, centre (-97,-100). Rock cliffs fall about 16 blocks to the
  north and west, and the south-east slope is gentle with spurs. A river runs from a spring in the north-west along
  the foot of the west cliff into a lake at (-133,-30); the water surface is at y -60.
- **Curtain wall:** a heptagon with corners at (-126,-122), (-98,-134), (-68,-124), (-64,-90), (-76,-68), (-118,-68)
  and (-130,-90).
  - The wall is 3 thick, with a battered plinth, a corbelled string course, a wall walk at y -30 and crenellations.
  - Seven round towers stand at the corners (radius 4-5, 19-25 high). They have corbelled parapets, dark deepslate
    cone roofs, floors every 5 blocks, ladders, arrow slits, a door to the courtyard and two-wide doors to the wall walk on both sides.
- **Gatehouse:** at the middle of the south wall (x -97). It has two flanking towers, a vaulted passage 3 blocks wide,
  a raised portcullis, a gate room at wall-walk level (the walk passes through it) and a framed arch with lanterns.
  The two front towers of the gatehouse are closed shells.
- **Keep (focal point):** x -104..-92, z -120..-108.
  - 37 high, with six storeys, windows on all faces and a double door to the courtyard.
  - Four corner bartizans and a steep copper pyramid roof with a spire; the top is at about y +7.
- **Great hall:** x -91..-74, z -118..-107.
  - Buttresses and tall windows; inside are a carpet, two long tables with benches and candles, a throne on a dais,
    a fireplace and lanterns. The upper storey of the hall has no stairs yet.
  - A slender round tower with a tall copper spire stands at its south-east corner.
- **Chapel:** x -122..-110, z -111..-103, with lancet windows, a rose window, an east door and a bell turret.
- **Courtyard:** paths from the gate to the keep, chapel and hall, a well, a stable with hay, three market stalls, a
  walled garden with two trees and flowers, lamp posts, barrels, and stairs up to the wall walk east of the gatehouse.
- **Around the castle:**
  - A road (y -58 to -41) runs from the village at (-14,-14) up the south-east slope to the gate: earth path below,
    cobbles with slabs for half steps above, and five lantern posts.
  - The village has five timber-framed houses with chimneys.
  - There are 174 procedurally grown trees (oak, birch, spruce; 183 placed, 9 cleared again in front of the gate), grass and flower patches, bushes, cliff outcrops and
    boulders.

## How it was built

- **Terrain:** a heightfield computed outside the game (domain-warped plateau, cliff profile to the north and west,
  spurs to the south-east, foothills, river and lake beds) was written with `set_blocks` in tiles.
  - Materials were chosen by slope: grass and dirt, rock mixes on steep cells, sand and gravel on the banks, and
    sand, gravel, clay and mud on the beds.
  - Axiom's `rock` tool added cliff outcrops and boulders, and `replace` with `above=air & sky` grassed the exposed
    dirt.
  - The first heightfield looked like a terraced cake. `smooth` changed little on the gentle slope and `distort` made
    holes, so both were undone and a warped heightfield was written as a column diff.
- **Castle:** each part (curtain, towers, gatehouse, keep, hall, chapel) was generated as a block dict.
  - Before anything was placed, a top view and a south elevation were rendered to check clearances and proportions;
    the keep was raised by 6 blocks after that check.
  - Each part was then pushed as its own history entry with `update_blocks`, so stairs, walls, panes and fences
    connect.
  - Weathering: two `paint_noise` passes, with mossier walls low down and a light mix higher up. The `Vines` Lua
    preset added vines in small spheres.
- **Landscape life:** procedural trees went in as one entry. The `Grass`, `Flowers` and `Leafy Bushes` Lua presets
  added ground cover, and `clear` with the mask `block=[#minecraft:logs,#minecraft:leaves]` freed the view of the gate.
- **Checks:**
  - Screenshots after each phase.
  - `read_blocks` along the walking route: road → gate → courtyard → keep door has no obstacle.
  - A flood fill over the wall-walk level from the top of the wall stairs first reached only 59 of 612 walkable cells
    and one tower. On the slanted wall segments the open strip touched only at corners, and the tower doors were one
    cell wide.
    - The strip was widened to two cells and the tower doors cut two wide.
    - The gate room was raised to walk level and opened on both sides.
    - After that the walk reaches all seven wall segments, every wall tower (with ladders to all floors and the roof)
      and the gate room: 634 of 779 cells; the rest lie inside towers on other floors.
  - The hall and chapel windows had their panes one block inside the room (the window helper assumed 2-thick walls,
    as in the keep). They were moved into the wall plane. That fix first erased three throne blocks and a door leaf;
    both were placed again and read back.
  - The follow-up report (`block_update_changes`) after every edit found what lost its support:
    - Ladders whose wall had an arrow slit got a backing block and were placed again.
    - Banners in front of keep windows moved to the pilasters.
    - Lanterns without a ceiling hang under the tower roofs and the new hall ceiling now.
    - The chapel bell stands on the turret floor.
    - Seven village flowers that floated one block too high were put on the ground.

## Follow-up rework (history 130-134, 138)

Visual inspection revealed odd-looking window panes, a strange castle door and double timber posts on the village houses.
- **Pane audit:** `read_blocks` over the castle and the village, checking every pane's connection states. 35 of 546
  panes were not a straight run, and 10 panes had a solid block directly in front of or behind them.
  - The top row of the hall windows still hung one block inside the room, behind the arch stairs. Those panes moved
    into the wall plane, and drip moulds of upside-down stairs one block out replaced the arches.
  - The hall's west windows and several keep east windows looked straight into the neighbouring wall or roof, so they
    were walled up. The gatehouse niche panes in front of solid wall were walled up as well.
  - A hall window touched the slender tower's base ring of stairs, which now has a full block there.
  - The window behind the throne was walled up below the throne's height.
  - After the fixes: 522 panes, all straight between full blocks or panes, none blind.
- **Doors:**
  - The keep portal had been cut through two windows, and its open leaves stood across the passage. It was rebuilt
    with full jambs, an arch and a keystone, and the open leaves now lie flat against the jambs. The ground-storey
    windows sit symmetric to the portal.
  - The hall double door had its hinges in the middle, so the handles sat at the outer edges. The hinges were swapped.
  - The chapel door had an air gap above it, which was filled.
- **Village:**
  - The "post every 3 blocks from one corner" rule gave a double post at one corner of the 5-deep house and uneven bays
    elsewhere. Posts are now mirror-symmetric from both corners (5: 0,4; 6: 0,5; 7: 0,3,6; 9: 0,4,8).
  - Upper windows are centred in the bays. Lower windows are mirrored about the door and keep off the door column.
  - Chimneys stand behind the middle post of the back wall, so no window looks onto them.
  - The flowers under the lower windows were written one block too high again and dropped. They were placed on the
    ground in a separate entry (138).
- These rules are now in the building guide (`axiommcp://guide/building`, section 5 and the checklist), so models
  using the server see them.

## Server improvements from this build

All four issues found during this build were fixed afterwards: the default request size is 16 MiB and a too large request
gets a readable 413; `block_info` answers per item; leaf distance updates are counted as `leaf_distance_updates`; an
edit that buries the player adds a warning with a `teleport` target.

1. `set_blocks` accepts up to 100,000 entries, but the default `server.maxRequestBytes` (1 MiB) only fits about 20,000
   short entries (fewer with long states such as leaves). A bigger request ended in a broken pipe on the client
   instead of a readable 413, because the server answers before reading the body. Worked around by splitting
   requests at 900 kB.
2. `block_info` rejects the whole batch when one id is unknown (`chain` is `iron_chain` in 26.4); a per-item error
   would let a model check a material list in one call.
3. Leaf `distance` updates after placing trees count as thousands of "reshaped" changes in `block_update_changes`.
   That is harmless, but it is noise that can hide real reshapes.
4. A terrain edit can bury the player (here the player stood inside the raised hill); nothing warns about it.
