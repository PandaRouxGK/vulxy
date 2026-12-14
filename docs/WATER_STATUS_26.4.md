# Water status, branch `port/26.4`

Date: 14 December 2026. Branch `port/26.4`. `dev` untouched at `5bf33350`.

## The pose

```
53.894  99.59598  708.445   yaw 180   pitch -10
```

At this position the view holds a desert valley and a river, not an open ocean.
No closer ocean pose was confirmed in the time available, so every capture in this
note uses this pose. Daylight is set with `/time set day`, weather with
`/weather clear`, and every capture is taken with no entities.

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

## What is still open

- The sea is not measured at the grazing pose. The magenta probe of the LOD water
  stops at 158 blocks in that view, while the same water is continuous when looked
  at from above. The two facts are not yet reconciled.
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

## Commits on `port/26.4`

- `869817b7` count far water vertices and how many land in frame
- `924a18d8` read the pre-MVP corner point of a water quad
- `6542e472` same-session capture set with the water height confirmed
- `9bf4c820` look straight down from y=140
- `4a10a2a8` look down from y=140 in daylight
- `5bcf5782` real voxy_off pair for the demo
- `30d7a58f` the top-only water filter does not remove the plate

## How to reproduce

```
cd mods/vulxy && JAVA_HOME=<repo>/tools/jdk-25 ./gradlew build -q
tools/launch-ip.sh water-test          # no -Dvoxy flags
```

Probe flags, all off by default: `-Dvoxy.debugFluidMarker=true` turns on the
counters, the colour readback and the 3x3 texel grid.
