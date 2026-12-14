# Water status, branch `port/26.4`

Date: 14 December 2026. Branch `port/26.4`. `dev` untouched at `5bf33350`.

## The poses

Ocean pose, used for the on/off pair:

```
-992  100  -992   yaw 90   pitch -10
```

Found by command, not by eye: `/locate biome minecraft:ocean` answers
`[-992, 70, -992]`, 1402 blocks from the valley, and `/locate biome
minecraft:deep_ocean` answers `[-1088, 70, -992]`. The camera looks west, towards
the deep ocean.

Valley pose, used for the reading captures:

```
53.894  99.59598  708.445   yaw 180   pitch -10
```

Daylight is set with `/time set day`, weather with `/weather clear`, and every
capture is taken with no entities. F3 is not shown: the bridge has no key or
command that toggles the debug screen.

## The ocean pair

- `ocean_on.png`: the Voxy sea joins the horizon. Water fills the lower half of the
  frame up to the horizon line, with a landmass on it and a green shore on the
  right. Faint horizontal bands mark the seam where the vanilla water hands over to
  the LOD water.
- `ocean_off.png`: the jar removed, same pose, same hour. The water stops at the
  vanilla edge, about 12 chunks away, and fog covers what is beyond.
- 60 images per second with Voxy, 3020 MB resident, `one frame per image`.

## What works

- The LOD water is at the right height. A probe writes the corner point plus the
  section origin, and the detail-2 water quad reads **64**; the world sea level is
  **63**.
- Far water is submitted and in frame: **25 094** water vertices have `w > 256`
  and all **25 094** satisfy `|x| <= w` and `|y| <= w`.
- The translucent pass does draw water: its alpha is 0.92 and its colour is
  `(0.33, 0.41, 0.70)`.
- Looking down from `y=140` in daylight, the terrain and the river fill the frame
  edge to edge with no water boundary anywhere (`plat_30.png`, `plat_60.png`,
  `plat_90.png`).
- 60 images per second, about 3.0 GB resident, `one frame per image`.

## The seam bands

Measured on `ocean_on.png`, rows 280 to 478, mean colour of each row:

- Bright rows read `(82, 104, 176)`, which is the flat vanilla water colour.
- Dark rows read `(37, 74, 117)`, which is the LOD water's own colour.
- The bright rows sit at 379, 390, 405, 424 and 452; the spacing grows 11, 15, 19
  and 28 pixels, so the pattern follows the LOD section rings.
- The largest jump between two neighbouring rows is **138**.

Two candidates, both measured and neither kept:

- `-Dvoxy.waterBand=192` widens the border ramp from 64 to 192 blocks. On
  `band192.png` the largest jump is **139** for 36 clear bands, against 138 before.
  No gain, so it is not kept.
- `-Dvoxy.waterNoBorder=true` stops every quad from taking the flat vanilla colour.
  On `noborder.png` the largest jump falls to **109** with 60 transitions. The
  border mix therefore explains about 29 of the 138, and the rest comes from the
  tint and light of the quads themselves.   109 is far above the noise floor, so the
  flag stays off by default and the delivered jar does not carry it.
- `-Dvoxy.waterFlatLight=true` takes the per-cell light off the water quad
  (`colour.rgb /= light`). On `flatlight.png` the largest jump is **140** against
  138 before. No gain at all, so this is the third rejected candidate.

The light of a water quad does vary between neighbours (0.452 to 0.671 at the same
level), but taking it out does not move the seam. The bands therefore come from
something the colour of the quad does not carry: the passes themselves, most likely
the order and the blending of the translucent quads, not the tint or the light.

## What is still open

- The magenta probe of the LOD water stops at 158 blocks at the valley pose, while
  the sea reaches the horizon at the ocean pose. The valley view looks down a
  river corridor: the probe likely counts only the water inside that corridor. The
  number is kept as measured and is not used as a sea measurement any more.
- The horizontal bands at the water seam are measured (see above) but not fixed.
  The border ramp is not their cause; the alternation follows the LOD rings, so the
  next place to look is the per-level tint and light of the water quads.
- `FlatWaterQuads` fills its buffer during cooking and nothing draws it. The pass
  is off by default (`voxy.flatWaterPass=false`). The code is inert and should be
  removed.
- The grey plate and the orange pillar seen on the far images are distant terrain,
  not debug geometry: they disappear with the Voxy jar removed only because the
  draw distance then falls back to vanilla.

## Captures

`mods/vulxy/captures/2026-12-14/`

| file | what it shows |
| --- | --- |
| `voxy_on.png` | the pose, Voxy on, daylight |
| `voxy_off.png` | the same pose and hour, Voxy jar removed |
| `pose_mer.png` | the pose again, same session |
| `plat_30.png` / `plat_60.png` / `plat_90.png` | `y=140`, pitch `+30`, `+60`, `+90` |
| `rasante_30.png` / `rasante_60.png` | `y=140`, pitch `-30`, `-60` (upward) |
| `sousleau.png` | `y=50` |
| `dansbloc.png` | `y=25` |
| `off_plat_30.png` | `y=140`, pitch `+30`, Voxy jar removed |
| `test_toponly.png` | `-Dvoxy.waterTopOnly=true`, the plate still present |
| `ocean_on.png` | ocean pose, Voxy on: the sea joins the horizon |
| `ocean_off.png` | ocean pose, Voxy jar removed: the sea stops at the vanilla edge |

## Commits on `port/26.4`

- `869817b7` count far water vertices and how many land in frame
- `924a18d8` read the pre-MVP corner point of a water quad
- `6542e472` same-session capture set with the water height confirmed
- `9bf4c820` look straight down from y=140
- `4a10a2a8` look down from y=140 in daylight
- `5bcf5782` real voxy_off pair for the demo
- `869817b7` count far water vertices and how many land in frame
- `30d7a58f` the top-only water filter does not remove the plate
- `b8700b50` docs: water status for the 26.4 demo

## How to reproduce

```
cd mods/vulxy && JAVA_HOME=<repo>/tools/jdk-25 ./gradlew build -q
tools/launch-ip.sh water-test          # no -Dvoxy flags
```

Probe flags, all off by default: `-Dvoxy.debugFluidMarker=true` turns on the
counters, the colour readback and the 3x3 texel grid.
