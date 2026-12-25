# Gorge bridge between two mountains (built over MCP)

Built on 2026-12-21 in the test world, on the flat land south of the castle (x -530 to 30, z 370-740):

- two mountain massifs up to y 120;
- a gorge 92 blocks deep between them, with a river and a waterfall;
- a stone arch bridge with a 120-block main arch;
- a gatehouse with two round towers at each end, each leading into a tunnel in the rock.

Everything was designed for this site, about 2 million blocks in all. It took history entries 20-59 of that session;
entries 0-19 belonged to the city's last round.

**Undo:** no longer possible. The game was closed afterwards, which cleared Axiom's history. The entry numbers are kept
here only as a record of the order:

- 20-47: mountains and gorge.
- 48-49: bridge, gates and tunnels.
- 50-54: forests, meadows and boulders.
- 55: river and waterfall.
- 56-59: fixes and lanterns.

The player was left on the deck in the middle of the bridge at (-250, 31, 550), looking east towards the gatehouse.

| Image | What it shows |
|---|---|
| `01-from-the-south.jpg` | The main view: the river winds out of the gorge towards the camera, through the arch, the waterfall behind it |
| `02-arch-from-the-river.jpg` | From the river bank below the arch: the open spandrel arcades and the gate towers on the rims |
| `03-aerial.jpg` | Aerial view from the south-east: both massifs, the gorge, the river and the lake |
| `04-on-the-deck.jpg` | On the deck: parapet posts with lanterns and the east gatehouse at the end |
| `05-gatehouse.jpg` | The east gatehouse with its two towers and a bartizan above the springing |
| `06-waterfall.jpg` | The waterfall from the east wall next to the bridge |
| `07-under-the-arch.jpg` | Looking up under the arch: the dark hood moulding and the voussoir rhythm |
| `08-turret-door.jpg` | A bartizan's door to the deck, through a gap in the parapet |
| `09-tunnel.jpg` | Inside a tunnel: the vault, hanging lanterns and the portcullis at its end |
| `10-dusk.jpg` | The main view at dusk |
| `11-night.jpg` | At night: deck lanterns, lanterns in the spandrel arches, lit tower windows |

## Layout

The bridge runs east-west along z 550 across the gorge; the gorge's centre line is x -250.

- **Gorge:** the cross-section is fixed at the bridge and wanders north and south of it.
  - A valley floor 44 blocks wide at y -61.
  - Talus slopes up to the arch springings at y -40, 60 blocks from the centre.
  - Near-vertical cliffs up to the rims at deck level (y 30), 80 blocks from the centre.
  - Behind the rims, the mountain flanks.
- **Massifs:** ten conical peaks with soft-summed shoulders so they form ridges.
  - A ridged-noise texture and fine noise on top.
  - Cliff ribs, ledges and buttresses on the gorge walls away from the bridge.
  - Fading towards the edges of the site, so nothing is cut off.
- **Rock and soil:**
  - Rock in strata of stone, andesite and tuff, with cobblestone, and mossy cobblestone at the foot of the cliffs. The
    first version also had diorite strata; they looked like straight white bands from afar and were replaced later (see
    `../archipelago/`).
  - Grass, podzol and coarse dirt where the slope allows.
  - Snow on gentle slopes above about y 92-102.
- **River:** a waterfall falls 100 blocks into a pool north of the bridge, from a cave mouth at y 40 on the east wall.
  The river runs from the pool under the arch and out of the gorge to a lake on the plain in the south.
- **Vegetation and boulders:**
  - About 1,650 trees, almost all tiered spruces on the slopes, with birch and oak near the valley floor.
  - A meadow with flowers along the river, which is kept free of trees.
  - 40 boulders on the valley floor.

## The bridge

Its silhouette is one huge semicircular arch with open arcades above it, carried from rim to rim, and towers at both
ends. That shape reads from 300 blocks away.

**Main arch:**
- A semicircle with a 120-block span (inner radius 60, outer radius 66). It springs at y -40 and its crown is at y 20,
  60 blocks above the river.
- The ring is 13 blocks wide. On both faces the voussoirs alternate stone bricks and polished andesite in 4.5°
  steps, with a chiseled keystone that rises above the ring.
- The outermost course is a dark hood moulding of polished deepslate that projects one block from both faces.
- Deepslate-brick plinths key the arch into the rock at the springings.

**Spandrels:**
- Piers every 12 blocks carry the deck. Between them, arched openings run through the whole width, so the sky shows
  through.
- Near the springings, where the openings would be up to 38 blocks tall, a second, lower arch splits them into two
  tiers.
- Near the crown the spandrel stays solid.
- The piers project as pilasters from both faces.
- Hanging lanterns light the arcades at night.

**Deck:**
- 15 blocks wide including the parapets, with its top at y 30.
- A cornice runs on stair corbels below it.
- Paving of polished andesite with andesite, stone bricks and cobblestone.
- A parapet capped with slabs, with posts and lanterns over every pier.
- Blue banners hang under the cornice at the crown and over two piers on each side.

**Bartizans:** four small turrets corbel out of the faces above the springings.
- Each has a copper cone roof and a lightning rod.
- Each has dark slit windows and a small room with a hanging lantern.
- A door opens onto the deck through a gap in the parapet.

**Gatehouses:** one at each end, on a platform cut into the rim at deck level.
- 11 blocks deep, with a 7-block arched passage.
- A chiseled frame around the gate, portcullis teeth of iron bars and crenellations.
- Red banners beside the gate.

**Gate towers:** two round towers flank each gatehouse.
- Radius 6, with a battered deepslate foot.
- A crenellated parapet on stair corbels at y 66.
- Copper cone roofs up to y 83.
- Dark slit windows, about half of them with a lit room behind.

**Tunnels:**
- Behind each gatehouse a portal with a chiseled and deepslate frame opens into a vaulted stone-brick tunnel 26
  blocks deep, lit by hanging lanterns.
- It ends at a portcullis in front of a dark, 4-block dead end, so it reads as a passage that goes on into the
  mountain.

**Inside the mountains:**
- The massifs are shells: each column is filled from its surface down 10 blocks, or down to its lowest neighbour on
  cliffs, so every visible face is solid.
- The inside is empty. That cannot be seen from outside, but digging into a mountain finds a hollow.
- The tunnels have solid stone around them.

## Process and checks

- **Generator:** the scene was generated outside the game in Python (numpy): a heightmap, terrain materials, the
  bridge, the gates, the tunnels, the water and the vegetation.
- **Offline previews:** it was checked first with the point-splat renderer used for the dragon. That led to three
  changes:
  - The first peaks were thin "witch hats"; they became broader massifs with shoulders that rise right behind the
    gorge.
  - The waterfall moved north of the bridge, so the river runs under the arch towards the main view.
  - The valley floor got a tree-free meadow along the river.
- **Site check:** the site was confirmed loaded and empty first: no unloaded cells and no block between y -60 and -40
  in the whole site.
- **Writes:**
  - The player was teleported into the middle of the site, so all of it was inside the render distance.
  - Order: terrain (`update_blocks:false`), then the bridge (with block updates, so stairs, walls and bars take their
    shapes), then the vegetation and the water (`update_blocks:false`).
  - Requests were split at 60,000 entries.
- **Fixes after looking at it in the game:**
  - Four hanging lanterns in the bartizans dropped because nothing was above them; they now hang from the roof.
  - The bartizan doors faced the parapet; the parapet now has a gap in front of each door.
  - The waterfall was 3 blocks wide and read as a thin line from afar; it is now 7 wide, with a wider cave mouth.
- **Check:** the whole site was read back after the last change: 38.5 million cells including air, from bedrock to
  above the tower tips. The plan matches except:
  - 1,962 grass blocks that turned to dirt under trees and rock.
  - About 1,400 water cells. The fix push sent block updates into the waterfall, so it now follows the game's water
    physics: it runs down the rock steps as flowing water and spreads a little on the meadow at its foot. That is
    1,149 cells of flowing water where the plan has air, 230 that flow instead of falling, 19 falling cells that
    drained and 7 flowers washed away.
- **Iron bars audit:** all 172 bars of the portcullises have full blocks or bars on both sides in their plane, and no
  bars stand directly in front of a solid block.
- There are no glass panes and no doors; windows are full black stained glass blocks.

## Gaps found

None that blocked the work. Notes for the next large build:

- `read_blocks` in layers format leaves out trailing air at the end of a row; readers must treat a missing cell inside
  the box as air.
- Writing a waterfall as falling water with `update_blocks:false` only lasts until the first block update next to it.
  After that the game's water physics take over.
