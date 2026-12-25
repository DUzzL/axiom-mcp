# River city: skyline, railway, suburbs and countryside (built over MCP)

Built from 2026-12-22 on in the test world, east of the first city. A region of 2048 × 3008 blocks
(x 768 to 2816, z -1712 to 1296) with a river, hills and mountains (summits above y 100), a city centre whose tallest tower reaches the build limit, a
main station with a real train shed, an elevated line and five underground lines with 36 stations, five underground car parks, a motorway ring with cloverleaves, a harbour, an airport,
industry, a theme park and several suburbs. The city is still growing.

`docs/builds/ORTE.md` (German) lists the places worth visiting with teleport commands, `HOCHHAEUSER.md` (German) the rooms
inside the towers of the centre: every storey is furnished.

**Undo:** every push went through Axiom's history, so it can be undone while the game that made it is still running.
After a restart the history is gone.

**Buildable in survival:** everything in the region can be built by a player in survival mode. There are no text or block
displays, no invisible light blocks and no creative-only blocks. Lettering is made of signs, hanging signs, banners (one
letter per banner) and letters built from blocks; cables and ropes are chains, fences and walls; light comes from
lanterns, froglights, sea lanterns and candles. The game draws signs and banners only within 64 blocks, so names that
should be read from afar (such as HAUPTBAHNHOF on the station) are built from blocks.

![Map of the region](00-map.jpg)

| Image | What it shows |
|---|---|
| `01-skyline-river.jpg` | The centre from the south bank: ferris wheel, cable-stayed bridge, the towers behind |
| `02-skyline-west.jpg` | The towers from the west with the old town in front |
| `03-skyline-from-martinsberg.jpg` | The view from the painters' square on the artists' hill |
| `04-main-station.jpg` | Station square with the entrance hall between two clock towers |
| `05-train-shed.jpg` | Platforms under the glass barrel roof |
| `06-station-hotel-lobby.jpg` | Lobby of the station hotel in the east wing |
| `07-viaduct-model-railway-club.jpg` | One of the 15 kinds of shops and clubs in the arches below the railway |
| `08-market-square.jpg` | Town hall, timber-framed houses and market stalls |
| `09-courtyard.jpg` | Courtyard of an old-town block, reached through a gateway from the street |
| `10-city-park.jpg` | City park with the lake |
| `11-underground-finanzplatz.jpg` | Underground station of the U3 with a dark vault and copper ribs |
| `12-underground-zoo.jpg` | Underground station of the U5 as a dripstone cave with glow berries |
| `13-palace-sonnenhof.jpg` | Baroque palace with terraced gardens |
| `14-canal-quarter.jpg` | Bell tower and domed church of the canal quarter |
| `15-canal-quarter-aerial.jpg` | The canal quarter from the air |
| `16-martinsberg.jpg` | The artists' hill with the white basilica |
| `17-martinsberg-great-stairs.jpg` | The great stairs seen from the carousel |
| `18-martinsberg-dusk.jpg` | The hill at dusk |
| `19-motorway-junction.jpg` | Motorway ring with a cloverleaf |
| `20-airport.jpg` | Airport terminal with car parks |
| `21-harbour.jpg` | Harbour basin with lighthouse and three-master |
| `22-container-cranes.jpg` | Below the container cranes |
| `23-power-station.jpg` | Coal power station with two cooling towers |
| `24-theme-park.jpg` | Theme park with nine rides |
| `25-theme-park-castle.jpg` | The castle on the island in the park lake |
| `26-university.jpg` | Main building of the university |
| `27-zoo.jpg` | Zoo with dome and pools |
| `28-golf-course.jpg` | Golf course with the island green |
| `29-dam.jpg` | Dam and reservoir in the mountains |
| `30-mountain-station.jpg` | Mountain station of the cable car |
| `31-waterfall-lookout.jpg` | Lookout above the waterfall in the national park |
| `32-crystal-cave.jpg` | Crystal cave |
| `33-wind-farm.jpg` | Wind farm on the northern hills |
| `34-underground-millionenstadt.jpg` | Terminus of the U2 in the lake of the first city, under glass and green copper |
| `35-car-park-under-the-park.jpg` | Car park below the city park with columns like trees |

## How it was made

- The whole region is planned in Python as arrays: river and terrain from height fields, roads and railways as curves with
  gradients that cut into the hills or bridge the valleys, then the districts on level plots.
- Every district is a generator that fills a canvas in city coordinates. The canvas is compared with a stored copy of the
  world, and only changed tiles of 64 × 64 blocks are pasted, so one house can be improved without touching the rest.
- Before a push an audit looks for windows without neighbours, doors with gaps, floating parts and water that would run
  out. A second check applies the game's placement rules to the whole plan: lanterns need a firm block above or below,
  plants need soil, sugar cane needs water, buttons, ladders and signs need a wall, both halves of beds and tall plants
  must exist, sand needs a floor and snow no lamp next to it. A third one looks for blocks a survival player cannot get.
- After a push the saved world is compared with the plan cell by cell (about 400 million cells), and pictures are taken in
  the game. Things on the border between two pasted tiles (beds, banners, buttons) can drop while the neighbour is being
  replaced; the comparison finds them and they are set again.
- Trains, cars and ships are static. The mine carts in the underground stations and the wooden coaster "Mammut" have real rails; riding
  them has not been tested with a player.
