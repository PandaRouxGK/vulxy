"""Compare the water fade captures: where the band is, its colour step, dark pixels."""
import json
import sys

from PIL import Image

OLD = "final"      # no fade
NEW = sys.argv[1] if len(sys.argv) > 1 else "fade3"
BASE = "captures/voxy/"


def load(name, view):
    return Image.open(f"{BASE}{name}_{view}.png").convert("RGB")


def band(old, new, view):
    """Bounding box of the pixels the fade changed, so the band is measured where it is."""
    a, b = load(old, view).load(), load(new, view).load()
    w, h = load(old, view).size
    xs, ys, n = [], [], 0
    for y in range(h):
        for x in range(w):
            ca, cb = a[x, y], b[x, y]
            d = sum(abs(ca[i] - cb[i]) for i in range(3)) / 3.0
            if d > 2.0:
                xs.append(x)
                ys.append(y)
                n += 1
    if not n:
        return None, 0
    return (min(xs), max(xs), min(ys), max(ys)), n


def gradient(path, region):
    px = Image.open(path).convert("RGB").load()
    x0, x1, y0, y1 = region
    biggest = total = 0.0
    cnt = 0
    for y in range(y0 + 1, y1):
        for x in range(x0 + 1, x1):
            c = px[x, y]
            dx = sum(abs(c[i] - px[x - 1, y][i]) for i in range(3)) / 3.0
            dy = sum(abs(c[i] - px[x, y - 1][i]) for i in range(3)) / 3.0
            g = max(dx, dy)
            biggest = max(biggest, g)
            total += g
            cnt += 1
    return round(biggest, 2), round(total / cnt, 2)


def darks(path, region):
    px = Image.open(path).convert("RGB").load()
    x0, x1, y0, y1 = region
    n = 0
    for y in range(y0, y1):
        for x in range(x0, x1):
            if sum(px[x, y]) < 90:
                n += 1
    return n


for view in ("pose", "down30"):
    box, n = band(OLD, NEW, view)
    print(f"== {view}: {n} pixels changed by the fade")
    if box:
        print("   band", box)
        pad = (max(box[0] - 20, 0), min(box[1] + 20, 853), max(box[2] - 20, 0), min(box[3] + 20, 479))
        print("   region", pad)
        for name in (OLD, NEW):
            g = gradient(f"{BASE}{name}_{view}.png", pad)
            print(f"   {name}: max step {g[0]} mean step {g[1]} dark {darks(f'{BASE}{name}_{view}.png', pad)}")
