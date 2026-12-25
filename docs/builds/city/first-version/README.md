# Metropolis with a skyline (built over MCP)

Built on 2026-12-21 in the test world, on the flat land east of the castle: a waterfront city of 63 blocks with
about 165 buildings, from five-storey brick blocks to a 300-block twisted glass tower. The first version took history
entries 0-128, followed by four refinement passes on the facades, park and streets.

**Undo:** no longer possible. Axiom keeps its history only while the game runs, and the game has been restarted since.
History numbers below are a record of the order.

| Image | What it shows |
|---|---|
| `01-skyline-from-the-bay.jpg` | The skyline seen from above the bay, along the central boulevard |
| `02-skyline-at-dusk.jpg` | The same view at dusk: lit offices up to the top floors of the supertall towers |
| `03-aerial-over-the-park.jpg` | Aerial view over the central park towards the downtown towers |
| `04-aerial-at-night.jpg` | The same view at night, with lit offices and aviation lights |
| `05-central-park.jpg` | The park lake with its island, the stone footbridge and the woods around it |
| `06-park-skyline.jpg` | From the park's south edge up to the towers on its north side |
| `07-boulevard.jpg` | Street level on the boulevard: median with trees, arm lamps, cars, shop fronts with signs |
| `08-cbd-night.jpg` | Looking straight up between the downtown towers at night |
| `09-harbour-and-ferry.jpg` | The ferry at the east pier, the pier shelter and the quay |
| `10-aerial-southeast.jpg` | From the south-east over the bay, the waterfront and the wooded ridge |
| `11-west-faces-night.jpg` | West faces of downtown towers at night: the lit offices sit behind the glass |
| `12-park-woods.jpg` | Inside the park's woodland: tall trees, ferns, bushes and flowers |
| `13-crossing.jpg` | A crossing: traffic signal, zebra crossings, arm lamps, bins, a car with glass cabin and wheels |
| `14-crossing-night.jpg` | The same crossing at night: glowing signal head, lit lobbies and shop ceilings |
| `15-art-deco-setbacks.jpg` | Setback terraces of the art-deco tower with floodlights and crown lights |
| `16-rooftops.jpg` | Brick roofs: bulkheads, chimneys, air-conditioning units, skylights and roof gardens |
| `17-aerial-northwest.jpg` | From the north-west: the ridge around the city with its frayed edge and lone trees |

## Layout

- **Site:** x 320-759 and z -320 to 99, which is 440 × 420 blocks. A stone podium lifts the street level to y -57.
- **Grid:**
  - Eight north-south avenues run every 60 blocks, each with 8 blocks of asphalt and 3-block sidewalks.
  - The middle avenue is the boulevard at x 570: 16 blocks of asphalt with a grass median and trees.
  - Nine east-west streets run every 44 blocks.
  - Avenues have yellow double centre lines and streets dashed white lines; every crossing has zebra crosswalks.
- **Central park:** x 397-558 and z -174 to -55.
  - A lake with an island, which an arched stone footbridge connects to the shore.
  - A looping path with organic edges and spokes to eight entrances, and a fountain.
  - Lawns, and woodland zones with dense, tall oak, birch, dark oak and cherry trees on podzol and coarse dirt.
  - Bushes, ferns, tall grass, flower patches, lily pads, reeds and shore rocks.
- **Waterfront:** a stone-brick quay with railing, lamps, benches and irregular trees along z 88-99, and two piers out
  to the bay. At the east pier lie a 9 × 27 ferry and a pier shelter, and three sailboats with jibs float in the bay.
- **Greenbelt:** a wooded ridge up to 16 blocks high wraps the city on the north, west and east and hides the flat
  plain. Its outer edge wanders (width 50-80 blocks), it fades out irregularly towards the bay, and single trees stand
  on the plain beyond it.
- **Squares:** two green squares with fountains, and a paved plaza around every landmark tower.

## Skyline

The heights follow two clusters, so the skyline has a downtown and a midtown instead of one cone:

- **Downtown:** around (665, -205), the larger cluster.
- **Midtown:** around (385, -250).
- **Park edge:** a ridge of towers along the park's north edge.
- **Waterfront:** low buildings.

Generic blocks become:

- above 110 blocks: a podium with one tower;
- 55-110: two towers;
- below 55: a perimeter block of 4-6 brick, grid or glass buildings.

Landmarks (height of the roof above the street, plus the spire):

| Block | Kind | Height |
|---|---|---|
| Downtown centre | Twisted glass tower, rotating 95° and tapering towards the top | 268 + 34 spire |
| Downtown north-east | Tapered tower with setbacks | 238 + 44 spire |
| Downtown east | Art-deco tower in smooth sandstone with gold accents | 226 + 40 spire |
| Downtown north | Glass tower with setbacks | 212 |
| Downtown south | Glass cylinder | 205 |
| Boulevard | Glass tower | 196 |
| North of the park, by the boulevard | Pencil tower in tinted glass and quartz | 182 |
| Midtown west | Cyan glass cylinder | 176 + 26 spire |
| Midtown | Tapered tower | 168 + 20 spire |

## Facades and roofs

Every tower uses the same kit. The shell follows the footprint's outline, which can be a rectangle with setbacks, a
circle, or a rotated, shrinking square for the twisted tower. Floor plates come every 4 blocks around a concrete core.

**Depth.** Facade cells can be recessed: the wall function returns the outer plane and the cell one block inside, so
windows sit behind the frame instead of flush with it.

**Glass towers:**
- Vertical fins in front of recessed glass, or ribbons of glass with dark spandrels.
- Dark mechanical floors every 20-24 floors.
- Lit crowns.
- Setbacks with a stone band, a roof terrace and floodlights.

**Grid and art-deco buildings:**
- Recessed windows.
- Art-deco piers stand proud of the windows, with brown terracotta spandrels and copper bands.

**Brick buildings, ground floor:**
- Shop fronts with coloured terracotta sign fascias.
- Goods displayed behind the glass, lit shop ceilings and trapdoor awnings over the sidewalk.

**Brick buildings, upper floors:** paired recessed windows with sills and lintels, and stone piers on some
buildings.

**Lobbies:** recessed glass behind columns, an open entrance in the middle with a canopy, and lit ceilings.

**Roofs:**
- Mottled tuff patches.
- Machine boxes with lightning rods.
- On brick buildings: stair bulkheads, chimneys, air-conditioning units, skylights and roof gardens.
- Wooden water towers on some blocks.
- Podium roofs carry moss beds, azaleas and skylights.

**Lights:**
- Office lights: about 100,000 light blocks (pearlescent and ochre froglights, sea lanterns) sit one block behind
  clustered window cells, recessed or flush, so whole office strips glow at night.
  - Above 110 blocks the share of lit strips rises from 40 % to 52 %, so the supertall towers stay bright at dusk.
- Aviation lights: lit redstone lamps on spire tips and on the roof corners of towers above 150 blocks.

**No panes or doors:** the city has no glass panes and no doors. Windows are full glass blocks, so the
pane-connection and door-hinge rules from the building guide (`axiommcp://guide/building`) do not apply.

## Street furniture

- **Lamps:** arm lamps on the kerb row (stone foot, iron-bar pole and arm, hanging lantern); short post lamps in the
  park and on the quay.
- **Traffic signals:** at every crossing, an iron-bar pole and arm with a glowing head (magma block, ochre and verdant
  froglight) 4 blocks above the road.
- **Cars:** about 450 cars of 5 × 2 blocks. Each has a glass cabin, button wheels on both sides and end-rod
  headlights.
- **Other:** bins (cauldrons), hydrants, and weathered asphalt patches.

## Refinement passes

After the initial version, four iterative passes refined the city based on screenshots from fixed camera positions:

- Deeper recessed facades, denser park woodland and richer street furniture.
- Redesigned traffic signals, brighter street lighting, lit lobbies and shop fronts.
- Updated car shapes with glass cabins, a feathered forest ridge edge and brighter upper floors on the supertall towers
  at dusk (history 0-19 in the final pass).

## Process and checks

- **Generator:** the city is generated outside the game in Python: a layout, the buildings, the street level and the
  lights. Each pass regenerates everything and pushes only the difference to the world as it was. Where a
  position leaves the plan it becomes air, or stays water in the bay.
- **Preview:** the first version was checked with the offline point-splat renderer. That led to the second, lower
  midtown cluster.
- **Render distance:** 28 chunks, so the whole city can be seen from inside it. Before every push the player was
  teleported near the work, because pushes into chunks the client has not loaded are refused.
- **Mistakes and their fixes:**
  - **Lights:** the first light pass put about 36,000 lights outside west- and north-facing glass; they were
    recomputed from the footprint outline.
  - **Lost light backup:** in a later pass the light plan was overwritten before its backup was taken, so one
    diff used a wrong "old" state, leaving about 12,000 lights missing and 3,600 stray. The old light set was rebuilt
    from the earlier generator, and a reconciliation diff was pushed and read back.
  - **Falling powder:** grey concrete powder used as weathering on single-layer roofs fell into the buildings
    (concrete powder has gravity). 2,279 roof cells got tuff instead, and about 1,500 fallen blocks were removed; a
    scan found no powder above street level afterwards.
  - **Other fixes:**
    - Awnings had appeared in narrow gaps and courtyards; they now only go over sidewalks and plazas.
    - Park bushes had turned path blocks under them into dirt; they now avoid paths, and the paths were restored.
    - Street lamps and trees that stood against facades moved to the kerb row.
    - Lamp footings on park paths became stone.
  - **Hostile mobs:** they spawned in the dark streets at night, so the world was set to peaceful.
  - **Weather:** it rained. It is now clear for 1,000,000 ticks, and the weather cycle is off (`advance_weather`
    false via `set_world_conditions`).
- **Checks of the final pass:**
  - **Changed cells:** all 1,002,834 changed cells were read back. The only differences are 85 grass blocks that
    became dirt under new blocks.
  - **Greenbelt:** the whole greenbelt region was read back in full: 9.2 million cells, including air. It matches
    the plan except about 27,000 grass blocks under the ridge and trees that turned to dirt. The roughly 5,600
    plants that block updates dropped while the ridge was rebuilt were all old plants that the plan removes anyway.
  - **Car redesign:** all 2,305 cells were read back with no difference.
  - **Earlier passes:** each was read back the same way. The largest check covered more than 1 million cells; it
    found only grass that turned to dirt and a few plants and lightning rods changed by the game itself.

## Server behaviour checked during the build

The following MCP server features were exercised live in this world:

- `set_blocks` with two unknown ids lists both, with close matches, and writes nothing.
- `block_info` answers per item.
- 60,000 entries (2.5 MB) went through in one request; a 20 MB body got a readable HTTP 413 JSON-RPC error.
- `set_world_conditions` set the weather and refused the old name `doWeatherCycle` with a pointer to
  `advance_weather`.
- The buried-player warning appeared for a test edit (undone).
- `leaf_distance_updates` counted the leaf recalculations after placing trees separately from real reshapes.
- A `set_blocks` description over 100 characters is refused with a clear message.
