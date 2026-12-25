# Old town (built over MCP)

A walled medieval town of about 500 × 640 blocks (x 256 to 768, z -1072 to -432) in the test world, between the
first city and the river city. About 390 houses stand on a plan of crooked lanes, squares and yards inside a town wall with
gates; the brook Mühlbach runs through it to the lake. Every house has furnished rooms, shops have goods and signs, and
the yards behind the houses can be entered.

Roads: the east gate leads through the quarry district to the river city, a country road crosses the wooded ridge to the
first city, and the bridge in the north leads to the [land of castles](../castles/README.md) beyond the lake.

`docs/builds/ORTE.md` (German) lists about 160 places in the old town with teleport commands.

| Image | What it shows |
|---|---|
| `01-aerial.jpg` | The town with the castle, the cathedral and the quarry behind it |
| `02-bridge-street.jpg` | The main street from the bridge gate |
| `03-market-and-town-hall.jpg` | Market with the red sandstone town hall |
| `04-castle.jpg` | The imperial castle on its rock |
| `05-castle-courtyard.jpg` | Inner courtyard of the castle with the old lime tree |
| `06-cathedral.jpg` | West front of the cathedral with three portals |
| `07-view-from-the-cathedral-tower.jpg` | View from the gallery of the north tower |
| `08-quay.jpg` | Quay with cogs and fishing boats |
| `09-mill-brook.jpg` | The brook between the houses with one of its bridges |
| `10-castle-waterfall.jpg` | Waterfall below the castle |
| `11-vineyard.jpg` | Vineyard on the castle hill |
| `12-town-hall-square.jpg` | Corn house and fish fountain |

Generated in Python as separate modules (houses, shops and yards, cathedral, castle, wall and quay, town hall and markets,
monastery and hospital) on one plan, checked offline (floating parts, doors, panes, plants, blocks a survival player cannot
place, walking search) and pushed as differences per 64 × 64 tile through Axiom's history. Buildable in survival.
