"""Assembles the power identity pass's proof sheets from the course's screenshots (real in-engine captures).

  sheet-01-powers.jpg           one labelled frame per power (13), from the cast legs
  sheet-02-witness.jpg          each witness station before, at its moment, after, and rewound
  sheet-03-witness-gray.jpg     the witness "after" frames in grayscale, unlabelled (name the power from the damage)
  sheet-04-tap-full.jpg         every chargeable power tapped and fully charged, at the same moments
  sheet-05-wheel.jpg            both pages, compact, GUI scale 2, ultimates switched off, night
  sheet-06-low-effects.jpg      reduced effects with the post pipeline off
  sheet-07-baseline.jpg         the same witness stations on 0.14.1 (build/baseline-0141) and now
  sheet-08-multiplayer.jpg      the multiplayer host's frames (a distant front on the horizon)

Usage: python testing/flight-course/assemble_power_pass.py [screenshots dir] [out dir]
"""
import pathlib
import sys

from PIL import Image, ImageDraw, ImageFont, ImageOps

ROOT = pathlib.Path(__file__).resolve().parents[2]
SHOTS = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "testing/flight-course/run/screenshots"
OUT = pathlib.Path(sys.argv[2]) if len(sys.argv) > 2 else ROOT / "proof/power-pass"
BASE = ROOT / "build/baseline-0141"
MP = ROOT / "testing/multiplayer/run/host/screenshots"
W, H = 480, 270

try:
    FONT = ImageFont.truetype("arial.ttf", 18)
    SMALL = ImageFont.truetype("arial.ttf", 14)
except OSError:
    FONT = SMALL = ImageFont.load_default()


def tile(path, label=None, gray=False):
    if path is None or not path.exists():
        im = Image.new("RGB", (W, H), (40, 40, 48))
        ImageDraw.Draw(im).text((10, H // 2 - 10), "missing: " + (path.name if path else "?"), fill=(200, 120, 120), font=SMALL)
        return im
    im = Image.open(path).convert("RGB").resize((W, H), Image.LANCZOS)
    if gray:
        im = ImageOps.grayscale(im).convert("RGB")
    if label:
        d = ImageDraw.Draw(im)
        d.rectangle((0, 0, W, 26), fill=(0, 0, 0))
        d.text((8, 3), label, fill=(255, 255, 255), font=FONT)
    return im


def sheet(name, rows, title):
    cols = max(len(r) for r in rows)
    out = Image.new("RGB", (cols * W, len(rows) * H + 34), (16, 14, 22))
    ImageDraw.Draw(out).text((10, 7), title, fill=(255, 230, 160), font=FONT)
    for y, row in enumerate(rows):
        for x, im in enumerate(row):
            out.paste(im, (x * W, 34 + y * H))
    OUT.mkdir(parents=True, exist_ok=True)
    out.save(OUT / name, quality=86)
    print("wrote", OUT / name, out.size)


def first(*names):
    for n in names:
        p = SHOTS / n
        if p.exists():
            return p
    return SHOTS / names[0]


POWERS = [("telekinesis", 3, ["p01-telekinesis-hold.png", "p02-telekinesis-throw.png"]),
          ("ember", 4, ["p04-ember-009.png", "p04-ember-014.png"]),
          ("frost", 5, ["p05-frost-020.png", "p05-frost-008.png", "p05-frost-003.png"]),
          ("crimson_rift", 6, ["p06-crimson_rift-054.png", "p06-crimson_rift-046.png"]),
          ("black_sun", 7, ["p07-black_sun-100.png", "p07-black_sun-060.png"]),
          ("detonation", 8, ["p08-detonation-080.png", "p08-detonation-110.png"]),
          ("singularity", 9, ["p09-singularity-070.png", "p09-singularity-101.png"]),
          ("tempest", 10, ["p10-tempest-110.png", "p10-tempest-050.png"]),
          ("rewind", 11, ["p11-rewind-034.png"]),
          ("stasis", 12, ["p12-stasis-030.png"]),
          ("horizon_cleave", 13, ["p13-horizon_cleave-024.png", "p13-horizon_cleave-019.png"]),
          ("starfall", 14, ["p14-starfall-160.png", "p14-starfall-200.png"]),
          ("zenith", 15, ["p15-zenith-210.png", "p15-zenith-240.png"])]

STATIONS = [("crimson_rift", "041"), ("horizon_cleave", "024"), ("frost", "006"), ("black_sun", "114"), ("starfall", "126"),
            ("detonation", "036"), ("singularity", "101"), ("zenith", "172"), ("ember", "009")]


def main():
    rows, row = [], []
    for name, _, files in POWERS:
        row.append(tile(first(*files), name.replace("_", " ").title()))
        if len(row) == 4:
            rows.append(row)
            row = []
    if row:
        rows.append(row)
    sheet("sheet-01-powers.jpg", rows, "Super Human Era 0.15.0: the thirteen powers (in-engine, hidden window)")

    rows = []
    for name, moment in STATIONS:
        rows.append([tile(SHOTS / f"w-{name}-0-before.png", f"{name}: before"), tile(SHOTS / f"w-{name}-1-{moment}.png", f"{name}: {moment}"),
                     tile(SHOTS / f"w-{name}-2-after.png", f"{name}: after"), tile(SHOTS / f"w-{name}-4-rewound.png", f"{name}: rewound (gold block stays)")])
    sheet("sheet-02-witness.jpg", rows, "Witness wall: one station per power, the same camera, HUD hidden")

    rows, row = [], []
    for name, _ in STATIONS:
        row.append(tile(SHOTS / f"w-{name}-2-after.png", gray=True))
        if len(row) == 3:
            rows.append(row)
            row = []
    if row:
        rows.append(row)
    sheet("sheet-03-witness-gray.jpg", rows, "Witness wall afterwards, grayscale and unlabelled (order: Rift, Cleave, Frost / Black Sun, Starfall, Detonation / Singularity, Zenith, Ember)")

    rows = []
    for power, ages in [("ember", (4, 9, 16)), ("crimson_rift", (36, 41, 50)), ("black_sun", (90, 112, 122)), ("detonation", (30, 37, 90)),
                        ("singularity", (80, 99, 106)), ("starfall", (115, 128, 150)), ("zenith", (150, 176, 210))]:
        a = ages[1]
        rows.append([tile(SHOTS / f"c-{power}-tap-{a:03d}.png", f"{power} tap, {a}"), tile(SHOTS / f"c-{power}-full-{a:03d}.png", f"{power} full charge, {a}"),
                     tile(SHOTS / f"c-{power}-full-{ages[2]:03d}.png", f"{power} full charge, {ages[2]}")])
    sheet("sheet-04-tap-full.jpg", rows, "Tap against full charge, destruction off (as on a protected server)")

    sheet("sheet-05-wheel.jpg", [[tile(SHOTS / "p00-wheel-powers.png", "Powers page"), tile(SHOTS / "p00-wheel-ultimates.png", "Ultimates page"),
                                  tile(SHOTS / "p00-wheel-compact.png", "compact")],
                                 [tile(SHOTS / "p00-wheel-guiscale2.png", "GUI scale 2"), tile(SHOTS / "p00-wheel-ultimates-off.png", "ultimates off on the server"),
                                  tile(SHOTS / "p00-wheel-night.png", "night")]], "The power wheel")

    rows = []
    for power, ages in [("crimson_rift", (38, 42, 50)), ("horizon_cleave", (18, 24, 34)), ("black_sun", (80, 112, 125)), ("singularity", (80, 99, 104))]:
        rows.append([tile(SHOTS / f"l-{power}-{a:03d}.png", f"{power} {a}") for a in ages])
    sheet("sheet-06-low-effects.jpg", rows, "Reduced effects, post pipeline off: the shapes alone")

    rows = []
    for name, moment in STATIONS:
        rows.append([tile(BASE / f"w-{name}-2-after.png", f"0.14.1 {name}: after"), tile(SHOTS / f"w-{name}-2-after.png", f"0.15.0 {name}: after")])
    sheet("sheet-07-baseline.jpg", rows, "Before (0.14.1, wider camera) and now: the same station after each power")

    mp = sorted(MP.glob("mp-power-*.png")) if MP.exists() else []
    if mp:
        sheet("sheet-08-multiplayer.jpg", [[tile(p, p.stem) for p in mp[:4]]], "Multiplayer host: the guest's powers, close and far")


if __name__ == "__main__":
    main()
