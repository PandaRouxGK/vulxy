#!/usr/bin/env python3
"""Compare LOD water captures on the four numbers of the water report.

Usage:
  tools/waterseam.py before after [--ref]

`before` and `after` are capture labels under captures/voxy/, produced by
tools/voxywater.py. Reads <label>_pose.png and <label>_down30.png and prints:

* the colour gap between the LOD sheet and the near water, same distance;
* the largest row-to-row colour step at the seam;
* the dark pixels (r+g+b under 90) in the water regions the tool counts;
* the pale sheet pixels inside the near-water box, i.e. sheet drawn over water.
"""
import sys

from PIL import Image

#Label of the capture taken with -Dvoxy.debugPassTint=translucent: the LOD water
#is magenta there, so it gives the exact pixels the LOD sheet draws. Without it
#the sheet box also holds vanilla water near the render distance.
MASK = "r5tint"

BASE = "captures/voxy/"
#x0, x1, y0, y1. Fixed, so two sessions are comparable.
SHEET = {"pose": (600, 850, 340, 400), "down30": (350, 800, 400, 470)}
NEAR = {"pose": (600, 850, 405, 470), "down30": (640, 830, 220, 300)}
#The same regions tools/voxywater.py counts dark pixels in.
DARK = {"pose": (600, 850, 320, 400), "down30": (560, 850, 235, 345)}
SEAM_ROWS = {"pose": (380, 425), "down30": (330, 400)}


def pixels(label, view):
    return Image.open(f"{BASE}{label}_{view}.png").convert("RGB").load()


def mean(px, box):
    x0, x1, y0, y1 = box
    total = [0, 0, 0]
    n = 0
    for y in range(y0, y1):
        for x in range(x0, x1):
            c = px[x, y]
            for i in range(3):
                total[i] += c[i]
            n += 1
    return [v / n for v in total]


def report(label):
    out = {}
    for view in ("pose", "down30"):
        px = pixels(label, view)
        m_sheet = mean(px, SHEET[view])
        m_near = mean(px, NEAR[view])
        gap = sum(abs(m_sheet[i] - m_near[i]) for i in range(3)) / 3.0
        x0, x1, y0, y1 = DARK[view]
        dark = sum(1 for y in range(y0, y1) for x in range(x0, x1) if sum(px[x, y]) < 90)
        nx0, nx1, ny0, ny1 = NEAR[view]
        pale = sum(1 for y in range(ny0, ny1) for x in range(nx0, nx1)
                   if sum(px[x, y]) / 3.0 > 120)
        ya, yb = SEAM_ROWS[view]
        rows = [[sum(px[x, y][i] for x in range(SHEET[view][0], SHEET[view][1])) / (SHEET[view][1] - SHEET[view][0])
                 for i in range(3)] for y in range(ya, yb)]
        steps = [sum(abs(rows[k][i] - rows[k - 1][i]) for i in range(3)) / 3.0 for k in range(1, len(rows))]
        out[view] = {"gap": round(gap, 1), "max_row_step": round(max(steps), 1),
                     "dark": dark, "pale_over_near": pale,
                     "sheet": [round(v) for v in m_sheet], "near": [round(v) for v in m_near]}
    return out


def lod_water(label, view="pose"):
    """Mean colour of the pixels the LOD water pass itself draws.

    The mask comes from a capture taken with the translucent pass tinted magenta,
    which marks exactly those pixels. Same camera, so it applies to every label.
    """
    mask = pixels(MASK, view)
    pts = [(x, y) for y in range(300, 470, 2) for x in range(560, 850, 2)
           if mask[x, y][0] > 120 and mask[x, y][2] > 120 and mask[x, y][1] < 90]
    px = pixels(label, view)
    total = [0, 0, 0]
    for x, y in pts:
        for i in range(3):
            total[i] += px[x, y][i]
    mean_lod = [v / len(pts) for v in total]
    mean_near = mean(px, NEAR[view])
    gap = sum(abs(mean_lod[i] - mean_near[i]) for i in range(3)) / 3.0
    return len(pts), [round(v) for v in mean_lod], [round(v) for v in mean_near], round(gap, 1)


def main():
    labels = sys.argv[1:]
    if not labels:
        sys.exit(__doc__)
    result = {label: report(label) for label in labels}
    for label, views in result.items():
        for view, v in views.items():
            print(f"{label:10s} {view:7s} gap {v['gap']:5.1f} step {v['max_row_step']:4.1f} "
                  f"dark {v['dark']:4d} pale_over_near {v['pale_over_near']:4d} "
                  f"sheet {v['sheet']} near {v['near']}")
    for label in labels:
        n, lod, near, gap = lod_water(label)
        print(f"{label:10s} lod-water  {lod} near {near} gap {gap:5.1f} over {n} masked pixels")


if __name__ == "__main__":
    main()
