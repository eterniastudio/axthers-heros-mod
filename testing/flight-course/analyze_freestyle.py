"""Summarises a freestyle trace: how often the sustained clip changes, quick back-and-forth flips, and frame-to-frame
body rotation (spikes and reversals that read as jitter)."""
import math
import sys
from collections import defaultdict

run = sys.argv[1] if len(sys.argv) > 1 else "run"
ticks = [l.rstrip("\n").split("\t") for l in open(f"{run}/freestyle-trace.tsv", encoding="utf8")]
frames = [l.rstrip("\n").split("\t") for l in open(f"{run}/freestyle-frames.tsv", encoding="utf8")]

by_leg = defaultdict(list)
for r in ticks:
    by_leg[r[0]].append(r)

print("== sustained clip (main controller) per leg ==")
for leg, rows in by_leg.items():
    mains = [r[5].split("|")[0] if r[5] else "" for r in rows]
    changes = [(int(rows[i][1]), mains[i - 1], mains[i]) for i in range(1, len(mains)) if mains[i] != mains[i - 1]]
    flips = 0
    for i in range(2, len(changes)):
        if changes[i][2] == changes[i - 2][2] and changes[i][0] - changes[i - 2][0] <= 20:
            flips += 1
    inv = sum(1 for i in range(1, len(rows)) if (rows[i][4] == "loop_inverted") != (rows[i - 1][4] == "loop_inverted"))
    loops = sorted({r[4] for r in rows})
    modes = defaultdict(int)
    for r in rows:
        modes[r[2]] += 1
    print(f"{leg}: {len(changes)} changes in {len(rows)} ticks, {flips} back-and-forth within 1 s, loop clips {loops}, modes {dict(modes)}")
    for c in changes[:40]:
        print(f"   t={c[0]:3d} {c[1]} -> {c[2]}")

print()
print("== body attitude per frame ==")
fl = defaultdict(list)
for r in frames:
    fl[r[0]].append(r)
for leg, rows in fl.items():
    steps, rates, rev = [], [], 0
    prev_axis = None
    for i in range(1, len(rows)):
        a, b = rows[i - 1], rows[i]
        dt = (int(b[2]) - int(a[2])) / 1e6
        if dt <= 0:
            continue
        ua, ub = [float(x) for x in a[3:6]], [float(x) for x in b[3:6]]
        fa, fb = [float(x) for x in a[6:9]], [float(x) for x in b[6:9]]
        def ang(u, v):
            d = max(-1.0, min(1.0, sum(x * y for x, y in zip(u, v))))
            return math.degrees(math.acos(d))
        step = max(ang(ua, ub), ang(fa, fb))
        steps.append((step, int(b[1])))
        rates.append(step / dt)
        # rotation axis of the up vector's step; a reversal is a step against the previous one
        axis = [ua[1] * ub[2] - ua[2] * ub[1], ua[2] * ub[0] - ua[0] * ub[2], ua[0] * ub[1] - ua[1] * ub[0]]
        n = math.sqrt(sum(x * x for x in axis))
        if n > math.sin(math.radians(1.5)):
            axis = [x / n for x in axis]
            if prev_axis is not None and sum(x * y for x, y in zip(axis, prev_axis)) < -0.5:
                rev += 1
            prev_axis = axis
    steps_sorted = sorted(s for s, _ in steps)
    big = [(s, t) for s, t in steps if s > 6]
    rolls = [abs(float(r[10])) for r in rows]
    print(f"{leg}: {len(rows)} frames, step p50 {steps_sorted[len(steps_sorted)//2]:.2f} p99 {steps_sorted[int(len(steps_sorted)*.99)]:.2f} "
          f"max {steps_sorted[-1]:.1f} deg, frames >6 deg: {len(big)} (ticks {sorted({t for _, t in big})[:30]}), "
          f"reversals of >1.5 deg steps: {rev}, camera roll max {max(rolls):.1f}")
