# Fire-breathing dragon attacking the castle (built over MCP)

Built on 2026-12-21 in the test world above the castle (`../castle/`). It took three undoable history
entries: 135 (body, wings, head), 136 (fire breath) and 137 (scorched roof of the burning tower).
`revert_to 134` removes all of it and leaves the castle as it was.

| Image | What it shows |
|---|---|
| `01-attack-at-dusk.jpg` | The approach road at dusk: the dragon dives at the gate's west tower, and the breath glows |
| `02-attack-by-day.jpg` | The same view by day |
| `03-from-the-lake.jpg` | From the lake: wings spread and the breath coming down onto the tower |
| `04-burning-tower.jpg` | The hit tower at dusk: fireball over the roof, charred roof with glowing magma |
| `05-head.jpg` | Head close-up: horns, glowing eye, teeth and the breath leaving the open jaws |
| `06-from-the-village.jpg` | Eye level on the village road, where the player was left |

## Size and placement

- **Size:** about 130 blocks from wing tip to wing tip and about 100 from snout to tail tip. For comparison, the keep
  is 37 high.
- **Position:** the dragon flies south-west over the hall and the courtyard, its chest at about (-71, 24, -99).
- **Breath:** it leaves the mouth at about (-99, 16, -77) and comes down about 33 blocks to the roof of tower F at
  the west side of the gate, around (-118, -12, -68).
- **Collisions:** none of the dragon's 14,672 blocks touches the castle; this was checked against the castle's part
  plans, whose highest block is at y 5, while the dragon's lowest block is at y 3, outside the castle's footprint. Of the breath's 2,495 blocks, 307 replace
  tower F's roof on purpose.

## How it was built

The dragon was modelled outside the game as a procedural voxel model (Python with numpy), in its own frame with x
forward, y up and z to the right. It was then rotated, tilted (8° nose down, 10° bank) and placed so that the breath
ends on the tower. The parts:

- **Body:** a Catmull-Rom spine from the tail tip over hips, chest and an S-shaped neck to the head, swept with
  ellipsoids whose radius changes along the spine (chest about 7, tail tip under 1).
  - Only a two-block shell is kept; the inside is hollow.
  - The colour follows the local surface direction: a dark nether-brick ridge on top, crimson flanks (nether wart,
    red nether bricks, red terracotta, mixed by noise), an orange terracotta seam, and a belly of smooth and cut
    sandstone bands.
- **Spikes and tail:** dorsal spikes are triangles that grow over the shoulders and shrink towards the tail. A
  blackstone blade sits at the tail tip.
- **Wings:** each wing is drawn in its own plane:
  - an arm of shoulder, elbow and wrist;
  - four long fingers and a thumb claw;
  - scalloped trailing edges between the finger tips.
  - The wings are then tilted up (18° and 32°, so the pose is not symmetric) and drooped slightly towards the tips.
  - The membrane panels are fanned from a slightly lowered centre, so they billow. The triangles are sampled densely
    and thickened along their normal, so the membrane has no see-through holes.
- **Head:** built from ellipsoid sweeps in a head frame:
  - cranium, an upper jaw tilted up 10° and a lower jaw dropped 28°;
  - calcite teeth along both jaws and a glowing throat of magma and shroomlight;
  - ochre froglight eyes under blackstone brows, nostrils, cheek horns;
  - two back-swept horns, dark at the root, bone in the middle and dark at the tip.
- **Legs:** tapered capsules. The hind legs reach forward with open claws, and the forelegs are drawn up.
- **Breath:** a quadratic curve from the mouth to the tower. Its radius grows from 1 to 6 blocks, with a fireball of
  about 8 at the end, and noise warps the tube into flame tongues.
  - The colours go from the core outward: ochre froglight and glowstone in the core, shroomlight and magma, orange and
    yellow stained glass, and thinned-out red and orange glass at the edge.
  - It is built only from blocks that do not tick. There is no real fire or lava, so nothing spreads to the wooden
    roofs, the trees or the village, and nothing falls.
- **Burning tower:** exposed roof and wall blocks near the impact turned into blackstone, coal blocks, magma and
  blackstone stairs, more of them closer to the impact.
  - Three signal campfires on hay bales sit under the burning roof (campfires do not spread fire). Their smoke is not
    visible: the roof is wrapped in stained glass, and particles behind translucent blocks are not drawn. Open roof
    cells away from the glass would be needed for real smoke.

## Process and checks

- An offline perspective renderer (numpy point splatting of terrain, castle blocks read from the world, and the
  dragon) checked proportions and composition from the later camera positions before anything was placed.
- **First version:** the wings were too small and full of holes, and the dragon read as a lizard (long thin tail,
  small head).
  - The wings were redrawn in their own plane, and the membrane changed from a plane test to dense sampling.
  - The tail got shorter, and neck and head bigger.
- **Collision check:** against the castle region read from the world (up to y 2) and against the castle's part plans
  (up to y 5). No dragon block lands on a castle block, and breath blocks land only on the targeted tower.
- **Writes:** `set_blocks` with `update_blocks:false`. The dragon's bounding box covers trees, and block updates there
  would only reshape leaves.
- **Screenshots** by day and at dusk from the road, the lake, below the dragon and next to the head.
