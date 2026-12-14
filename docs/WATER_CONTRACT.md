# Water contract, branch `port/26.4`

What a LOD water pixel must be. Every experiment is judged against this file and
nothing else, so a candidate is never rejected "on sight" twice.

## The rule

A LOD water pixel stands in for a vanilla water pixel that the player cannot see
because it is past the vanilla render distance. So it must read like the vanilla
water at **the same distance from the camera**, not like the water at the camera.

Vanilla water, measured on `port/26.4`, render distance 16, clear weather, day:

| where | colour |
| --- | --- |
| near water, about 40 blocks, bed visible | `(34, 48, 109)` |
| far water, about 250 blocks | `(84, 104, 179)` |
| sprite colour alone, no blend | `(84, 105, 180)` |

The far water reads as the sprite colour alone. That is the whole target: at LOD
range the bed is 30 blocks down, so the sheet is the sprite colour and little
else.

## Cases

1. **The seam, 256 blocks.** The last vanilla water and the first LOD water meet
   on one line. The LOD colour there must be the vanilla colour at 256 blocks, to
   within 2/255 per channel.
2. **Just behind the seam, 256 to 320 blocks.** Same rule as case 1. No step
   bigger than 2/255 between two neighbouring rows.
3. **Open sea, past 320 blocks.** The sheet is the sprite colour, tinted by the
   biome. The bed may show only where it is shallower than the water column.
4. **A bank shallower than the column.** The bed must show through, dark, the way
   vanilla shows it. A flat sheet over a bank is a fault.
5. **Every water pixel** must be drawn by the translucent pass. Hole count at the
   eye-level pose: 2 dark pixels, from above: 0. These are the reference numbers
   of the port and must not grow.

## What the water may not do

- No synthetic alpha that replaces the sprite alpha without a reason written
  here. `quads.frag` used `WATER_LINE_ALPHA 0.92`, `WATER_SEE_ALPHA 0.55`,
  `WATER_DEEP_ALPHA 0.95` and a floor of `0.90`; at 0.92 to 0.95 the sheet is
  nearly opaque, so it hides the bed and reads pale. That is what a player sees
  as "water that covers the sea".
- No border colour mixed in over a band of blocks. It trades one step for another.
- No fog on the LOD water while the vanilla water next to it has none.

## What was wrong, 2026-12-14

The water was blue and opaque. Two faults, both found and fixed:

1. **The water was drawn twice.** `voxy.waterInOpaque` defaulted to `true`, so
   every water section also went out as a plain opaque command, and the opaque
   shader forces `colour.a = 1.0`. That copy hid the translucent one, the bed
   included. Measured: with the copy on, the frame did not change when the
   translucent pass drew the water at alpha 0. The default is now `false`.
2. **The synthetic alpha replaced the sprite alpha.** The ramp 0.92 to 0.95 read
   as nearly opaque. The sprite alpha (180/255 = 0.706) is now the default, and
   `-Dvoxy.waterVanilla=false` brings the ramp back.

With those two fixed the water was translucent, but a grid of tiles showed on
it. Cause: every water quad grows `FLUID_EDGE_EPSILON` cells past its own cells
to close the cracks, so two quads overlap on that band and the band blended
twice. The depth compare cannot separate them, they land within one depth unit
of each other. The translucent pass now uses the stencil to allow one blend per
pixel: the first fragment of a pixel turns the stencil from 1 to 2, later
fragments fail. The growth stays, so the cracks stay closed.

Known limit of that fix: two water sheets one behind the other (a fall behind a
surface) can show only the first one drawn.

## The surface height, 2026-12-14

Two more faults, both from the same code, and both confirmed fixed in game:

1. **The surface height followed the quad span.** `getQuadCornerPos` read the
   quad's size bits as four corner heights and applied `(height-1)*lodScale`.
   Those bits hold the merged length and width, so the surface moved with the
   size of each merged quad: the sheet stepped from cell to cell.
2. **The side faces were stretched.** The same line applied `lodScale` to the
   height, so a water wall at a far level grew by up to 7 blocks. At the horizon
   those stretched walls read as dark stripes.

The surface is now dropped by a fixed distance in blocks, never scaled:
`FLUID_SURFACE_DROP_NEAR` 0.125 at the nearest level, `FLUID_SURFACE_DROP_FAR`
1.125 above it. Both land on y 62.875 for a sea at block 62, so the sheet is flat
and continuous across every LOD ring. The top edge of a side face uses the same
drop, so the wall meets the sheet.

Known limit: the far drop assumes the surface cell tops out at 64, which is true
for a sea at 62. Water at an odd block height keeps its true height at the
nearest level, and can sit one block off farther out. It stays flat, with no
step between two far rings.

## The one experiment that decides

`-Dvoxy.waterVanilla=true` (in `quads.frag`, define set by `VkTerrainRenderer`)
draws the LOD water with the sprite colour and the sprite alpha, and nothing
else: no synthetic alpha, no depth tint, no border colour.

Read the result against the cases above.

| what you see | what it means | next step |
| --- | --- | --- |
| the sea reads like the vanilla water, seam gone | the synthetic alpha and tint were the fault | delete them, keep the sprite path |
| the sea is darker and banded, seam still there | the sheet has no bed behind it at LOD range | mesh the bed, or keep a floor and accept the cost |
| the frame does not change at all | the shader block is not reached by the pixels you look at | find the pass that draws those pixels first |

The test is only valid if the frame changes. A build where the picture is the
same with and without the switch answers nothing, so check the log line
`Voxy water: vanilla reference, sprite colour and sprite alpha` first.

## Branches

`port/26.4` is the only water branch. `port/26.4-eau-base` is tagged
`archive/26.4-eau-base`: its 14 commits are the first water attempts, and
`port/26.4` already carries them in another form (the fluid mesher, the bakery
null-check, the translucent target). Nothing is merged from it.

## Switches

All read once at startup.

| switch | default | what it does |
| --- | --- | --- |
| `voxy.waterVanilla` | `true` | sprite colour and sprite alpha only. `false` brings the synthetic ramp back |
| `voxy.waterInOpaque` | `false` | `true` adds the plain opaque water command back, which draws the water opaque |
| `voxy.waterOnce` | `true` | `false` drops the stencil one-blend-per-pixel test, and the grid of tiles comes back |
| `voxy.waterDepthEqual` | `false` | `true` uses the equal depth compare instead of the strict one |
| `voxy.debug` | `false` | `/voxyresize` and `/voxyleave`, for a headless session |
| `voxy.debugFluid` | `false` | the bake and mesh lines for a report |

A switch is added only with a row in this table and a measurement that says what
it changed.
