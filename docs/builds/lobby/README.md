# Sky lobby: a server lobby on a floating island (built over MCP)

Built on 2026-12-21 and 2026-12-22 in the test world, around x 448, z 2000: a floating island above a sea of
clouds, made as a server lobby with things to do. All labels in the world are in German.

About 886,000 planned blocks for the lobby and 1.3 million for the clouds. History entries 330-579 and the repairs after
them, of the session that also holds the archipelago (0-329).

**Undo:** possible only until the game is closed, because that clears Axiom's history.

The player spawns at (448, 131, 2009), looking north at the portals. Every portal back to the lobby leads to this point.

## What there is to do

| Place | Position (x, y, z) | What it is |
|---|---|---|
| Portals | plaza, north side | Five themed gates: city, gorge bridge, castle and dragon, archipelago, a free building plot |
| Jump and run | start arch 515, 131, 2000 | Four stages with 54 jumps: mushrooms, crystals, ruins, star path. Goal deck at 466, 178, 1938. A stream below each stage carries fallen players back to its checkpoint |
| Crystal cave | entrance 459, 131, 1959 | Cave in the mountain with a bubble lift up to the temple |
| Elytra course | temple 448, 178, 1932 | Barrels with elytra and rockets, nine rings, landing target at 408, 131, 2017 |
| Ice boat race | pit deck 356, 108, 2002 | 736 blocks of ice around the island, barrels with boats; stairs down from the west shore |
| Dropper | 498, 131, 1960 | Five barriers with gaps, a lake to land in, a bubble lift back up |
| Arena | 448, 129, 2128 | Colosseum on its own island, barrels with swords, shields and armour |
| Maze | entrance 477, 131, 2033 | Hedge maze with a treasure in the pavilion, 111 blocks by the shortest way |
| Archery | 388, 131, 1967 | Five lanes with target blocks, barrels with bows |
| Bouncy castle | 408, 132, 1948 | Slime floor |
| Lagoon | pier 382, 131, 2010 | Fishing, rowing boats |
| Village | tavern 420, 132, 2053 | Five houses, a furnished tavern, market stalls, a well |
| Star hunt | everywhere | Ten hidden stars |

Whoever falls off the island lands in powder snow on the clouds and finds one of 27 rescue portals back to the spawn.

## Images

| Image | What it shows |
|---|---|
| `01-spawn.jpg` | The view after joining |
| `02-overview-day.jpg`, `03-overview-night.jpg`, `04-overview-from-the-east.jpg` | The whole island |
| `05-portals.jpg`, `06-avenue.jpg`, `07-plaza-night.jpg` | Plaza with the armillary sphere, portals and the cherry avenue |
| `08-jump-and-run-mushrooms.jpg`, `09-jump-and-run-crystals.jpg`, `10-jump-and-run-ruins.jpg` | Stages one to three |
| `11-ice-boat-race.jpg`, `12-arena.jpg`, `13-temple-and-elytra-start.jpg` | Race start, colosseum, temple |
| `14-crystal-cave-lift.jpg`, `15-dropper-from-below.jpg`, `16-maze.jpg` | Lift, dropper, maze |
| `17-west-shore.jpg`, `18-lagoon.jpg`, `19-village.jpg`, `20-tavern.jpg` | West shore, lagoon, village, inside the tavern |

| `21-world-gates-island.jpg`, `22-relief-map-of-the-world.jpg`, `23-gate-dragon-land.jpg`, `24-crystal-cave-below-the-island.jpg`, `25-world-gates-night.jpg`, `26-signpost-at-the-spawn.jpg` | The island of the world gates |
| `27-winter-island.jpg`, `28-winter-gate.jpg`, `29-relief-map-and-gates.jpg` | The winter island and the relief map with the newer lands |
| `30-lumeria-gate.jpg`, `31-lumeria-island.jpg`, `32-lumeria-gate-night.jpg` | The island of lights with the gate to Lumeria |

## Island of the world gates (added on 2026-12-23)

A second floating island south east of the first one (centre world 548, 2106), reached over a white bridge from the
avenue. Six gates in the style of their lands lead to the river city, the old town, the Kronland, the Ferne Reiche, the
Drachenmark and the Sagenland; each land has a small portal back to the spawn. In the middle lies a walk-on relief map
of the whole world, one block for 80 blocks. There are an inn, a rose garden, a hot spring, a lookout with a telescope
and a crystal cave below the island. About 270,000 blocks.

On the evening of 2026-12-23 a small snow island was added behind it (centre world 640, 2178), reached through an arch of
candy canes and over a bridge of ice: a gate of ice between two nutcrackers leads to the winter land; there are a cocoa
hut, an ice rink and a snowflake workshop. The relief map now also shows the new archipelago and the winter land.

The eighth gate stands on the island of lights (arrive at world 487, 137, 2176): a peacock's wheel of green copper and
gold above the portal to Lumeria, a square with a star, a merry-go-round, a café in the clouds, the terminus of a metro
line and a workshop of lamps. About 75,000 blocks. The relief map now shows Lumeria too.

## Notes for use

- **Not possible in survival:** the portals. Everything else on the island can be built by a survival player.
- **Portals** are vanilla `end_gateway` blocks with exact targets. There are no command blocks in the lobby, so there
  are no timers, best times or automatic checkpoints.
- **Changed elsewhere:** a small return portal was placed at the city, the bridge, the castle and the archipelago, and a
  building plot of 51 x 61 blocks was marked at (1000, -60, 980).
- **Export:** `axiommcp/exports/himmelslobby.schem` in the game directory holds the island from y 67 up, without the
  clouds. The same is in Axiom's blueprint browser as "Himmelslobby". Portal targets are absolute coordinates: pasted
  anywhere else, they have to be set again.

## How it was built

Generated in Python as one plan per part (terrain, plaza, mountain, jump course, race, arena, village, planting, night
light), previewed offline and pushed as differences with `set_blocks`.

- The jump course comes from a simulation of the game's movement: each jump is checked for sprinting players, with all
  blocks of the finished lobby in place.
- The streams were calculated with the game's water rules, so they stay as they are after a block update.
- Lanterns, froglights and candles keep the island bright at night. (The first version had 1,526 invisible light blocks and
  floating texts; on 2026-12-22 they were replaced by real lamps, signs and banners.)

## Checks

- All 54 jumps are possible in the simulation, and the dropper from all four sides.
- All nine elytra rings and the landing target can be reached without rockets in a flight simulation.
- A walking search from the spawn reaches all 24 checked places. It found that the race deck and the arena seats were
  cut off; both were fixed.
- In the game, a real player was carried back by all four streams, rode both lifts and used all 27 rescue portals.
- Static audit (panes, floating plants, doors) without findings; 2.2 million cells read back with 0 differences.
- The exported file was compared with the plan: 47 of 860,177 cells differ, all grass that turned to dirt or back.

## Not tested

Nobody has jumped the whole course, driven a full race lap or flown all rings by hand. These were only simulated.
