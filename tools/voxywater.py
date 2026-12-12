#!/usr/bin/env python3
"""Reproducible water measurement on the voxy-test instance.

The dark-pixel count on the LOD water moves a lot between sessions when the LOD is
still streaming. This script removes that: it fixes the camera, the time, the
weather and the clouds, waits until the mesher stops producing water quads, then
captures and counts. Two runs with the same jar should give close numbers; run it
three times to prove the reference exists.

Usage:
  tools/voxywater.py --label base                 # one run, stops the client
  tools/voxywater.py --label marker --flag -Dvoxy.debugWaterOnly=true
  tools/voxywater.py --label base --keep          # leave the client running

It writes captures/<label>_pose.png, captures/<label>_down30.png and
captures/<label>.json, and prints the same numbers on stdout.
"""

import argparse
import base64
import json
import os
import re
import subprocess
import sys
import time

ROOT = "/home/pandaroux/Documents/Games/Minecraft/26.4Fabric"
INSTANCE = "voxy-test"
CFG = os.path.join(ROOT, INSTANCE, "config", "mcpfabric.config.json")
LOG = os.path.join(ROOT, INSTANCE, "logs", "latest.log")
CAPTURES = os.path.join(ROOT, "captures")
CLIENT_PATTERN = "KnotClient.*gameDir " + ROOT + "/voxy-tes[t]"

#Fixed camera. These are the only two views the script measures.
POSE = ("53.894 99.59598 708.445 180 -10", "pose")
DOWN = ("53.894 250 708.445 180 30", "down30")
#Counting regions: x0, x1, y0, y1. Left of the HUD, inside the far water sheet.
REGIONS = {
    "pose": (600, 850, 320, 400),
    "down30": (560, 850, 235, 345),
}
DARK_SUM = 90   #a pixel counts as a dark join when r+g+b is under this


def sh(cmd, **kw):
    return subprocess.run(cmd, shell=isinstance(cmd, str), capture_output=True, text=True, **kw)


def rpc(method, params=None):
    env = dict(os.environ, IP_CFG=CFG)
    out = sh([os.path.join(ROOT, "tools/iprpc.sh"), method, json.dumps(params or {})], env=env)
    raw = out.stdout
    start = raw.find("{")
    if start < 0:
        return None
    try:
        return json.loads(raw[start:])
    except json.JSONDecodeError:
        return None


def stop_client():
    sh(["pkill", "-9", "-f", CLIENT_PATTERN])


def set_option(key, value):
    """Set one key in options.txt, so the picture does not move between runs."""
    path = os.path.join(ROOT, INSTANCE, "options.txt")
    with open(path, "r", encoding="utf-8") as fp:
        lines = fp.read().splitlines()
    out, seen = [], False
    for line in lines:
        if line.startswith(key + ":"):
            out.append(key + ":" + value)
            seen = True
        else:
            out.append(line)
    if not seen:
        out.append(key + ":" + value)
    with open(path, "w", encoding="utf-8") as fp:
        fp.write("\n".join(out) + "\n")


def launch(flags):
    stop_client()
    time.sleep(3)
    cmd = [os.path.join(ROOT, "tools/launch-ip.sh"), INSTANCE] + flags
    subprocess.Popen(cmd, cwd=ROOT, stdout=open("/tmp/voxywater-launch.log", "w"),
                     stderr=subprocess.STDOUT, start_new_session=True)
    #Wait for the bridge line, then for the session to accept us.
    deadline = time.time() + 300
    while time.time() < deadline:
        if os.path.exists(LOG) and "HTTP bridge" in open(LOG, "r", errors="ignore").read():
            break
        time.sleep(3)
    else:
        sys.exit("client did not open its bridge in 300 s, see /tmp/voxywater-launch.log")
    time.sleep(10)
    for _ in range(6):
        res = rpc("session.join", {"worldId": "sp:seedtest"})
        if res and res.get("ok"):
            break
        time.sleep(12)
    else:
        sys.exit("could not join the session")
    for _ in range(40):
        res = rpc("info.status", {})
        if res and (res.get("result") or {}).get("serverPresent"):
            break
        time.sleep(4)
    else:
        sys.exit("server never became present")


def command(text):
    rpc("command.run", {"command": text})


def fluid_counters():
    """Last (quads, meshedSections) the fluid stats printed, or None."""
    try:
        with open(LOG, "r", errors="ignore") as fp:
            lines = [l for l in fp.read().splitlines() if "Voxy fluid:" in l]
    except OSError:
        return None
    if not lines:
        return None
    line = lines[-1]
    quads = re.search(r"quads=(\d+)", line)
    sections = re.search(r"meshedSections=(\d+)", line)
    if not quads or not sections:
        return None
    return (int(quads.group(1)), int(sections.group(1)))


def wait_for_lod(stable_seconds, min_wait, timeout=240):
    """Wait until the mesher stops adding water quads and sections."""
    start = time.time()
    last, last_change = None, time.time()
    while time.time() - start < timeout:
        now = fluid_counters()
        if now != last:
            last, last_change = now, time.time()
        if (time.time() - start >= min_wait) and (time.time() - last_change >= stable_seconds):
            return now, round(time.time() - start, 1)
        time.sleep(2)
    return last, round(time.time() - start, 1)


def shot(name):
    res = rpc("vision.screenshot", {})
    data = (res or {}).get("result") or {}
    if not data.get("base64"):
        sys.exit("screenshot failed: " + json.dumps(res)[:300])
    path = os.path.join(CAPTURES, name + ".png")
    with open(path, "wb") as fp:
        fp.write(base64.b64decode(data["base64"]))
    return path


def count(path, region):
    from PIL import Image
    im = Image.open(path).convert("RGB")
    px = im.load()
    x0, x1, y0, y1 = region
    dark = marked = 0
    total = [0, 0, 0]
    n = 0
    for y in range(y0, y1):
        for x in range(x0, x1):
            r, g, b = px[x, y]
            if r + g + b < DARK_SUM:
                dark += 1
            if g > 200 and r < 80 and 30 <= b <= 90:
                marked += 1
            total[0] += r
            total[1] += g
            total[2] += b
            n += 1
    return {
        "dark": dark,
        "marked": marked,
        "mean": [round(v / n, 1) for v in total],
        "size": list(im.size),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--label", required=True)
    ap.add_argument("--flag", action="append", default=[], help="JVM flag, repeatable")
    ap.add_argument("--stable", type=float, default=15.0, help="seconds the counters must not move")
    ap.add_argument("--min-wait", type=float, default=25.0, help="seconds to wait after the teleport")
    ap.add_argument("--keep", action="store_true", help="leave the client running")
    args = ap.parse_args()

    os.makedirs(CAPTURES, exist_ok=True)
    #Clouds drift on their own clock and they cross the water in the view from
    #above, so they are the first thing to freeze.
    set_option("renderClouds", '"false"')
    set_option("maxFps", "60")
    set_option("renderDistance", "16")

    launch(args.flag)
    command("gamemode spectator Dev")
    command("gamerule doDaylightCycle false")
    command("weather clear")
    command("time set noon")

    result = {"label": args.label, "flags": args.flag, "views": {}}
    for target, name in (POSE, DOWN):
        command("tp Dev " + target)
        counters, waited = wait_for_lod(args.stable, args.min_wait)
        #Teleport again with the same numbers: the camera must be identical in
        #every run, and one last teleport costs nothing.
        command("tp Dev " + target)
        time.sleep(3)
        path = shot(args.label + "_" + name)
        region = REGIONS[name]
        m = count(path, region)
        m.update({"region": region, "fluid_quads": counters[0] if counters else None,
                  "meshed_sections": counters[1] if counters else None,
                  "settle_seconds": waited})
        result["views"][name] = m

    with open(os.path.join(CAPTURES, args.label + ".json"), "w") as fp:
        json.dump(result, fp, indent=2)
    print(json.dumps(result, indent=2))
    if not args.keep:
        stop_client()


if __name__ == "__main__":
    main()
