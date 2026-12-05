"""Draws the power glyphs (original art) used on the wheel, the hotbar, the charge meter and the wheel's tabs.

Each glyph is the silhouette of what its power does to the world (a seam cut on a slant, a level cut through posts, a
mushroom, a crown of ejecta, a sun on the horizon...), so the symbol on the HUD matches the shape on screen. Drawn at
eight times size and reduced to a pixel grid with a hard alpha edge and a one-pixel dark outline, so it stays crisp at
1x and 2x in the GUI. Writes <id>.png (32 px) and <id>_small.png (16 px) for every power, plus tab_powers.png,
tab_ultimates.png and lock.png, into src/main/resources/assets/axthers_heros/textures/gui/power/.

Run from anywhere: python art/powers/make_icons.py
"""
import math
import pathlib

from PIL import Image, ImageDraw, ImageFilter

OUT = pathlib.Path(__file__).resolve().parents[2] / "src/main/resources/assets/axthers_heros/textures/gui/power"
S = 256
C = S / 2
INK = (18, 12, 26, 255)


def rgb(h, a=255):
    return ((h >> 16) & 255, (h >> 8) & 255, h & 255, a)


def light(h, k=0.55):
    r, g, b, _ = rgb(h)
    return (int(r + (255 - r) * k), int(g + (255 - g) * k), int(b + (255 - b) * k), 255)


def dark(h, k=0.45):
    r, g, b, _ = rgb(h)
    return (int(r * (1 - k)), int(g * (1 - k)), int(b * (1 - k)), 255)


def polar(r, a, c=(C, C)):
    return (c[0] + r * math.cos(a), c[1] + r * math.sin(a))


def layer():
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


def pixel(img, size):
    """Reduces to a size x size grid with a hard alpha edge and a dark one-pixel outline."""
    small = img.resize((size, size), Image.BOX)
    px = small.load()
    for y in range(size):
        for x in range(size):
            r, g, b, a = px[x, y]
            if a < 110:
                px[x, y] = (0, 0, 0, 0)
            else:
                # undo the premultiplied darkening of edge pixels
                k = 255 / max(a, 1)
                px[x, y] = (min(255, int(r * k)) if a < 255 else r, min(255, int(g * k)) if a < 255 else g,
                            min(255, int(b * k)) if a < 255 else b, 255)
    alpha = small.split()[3]
    grown = alpha.filter(ImageFilter.MaxFilter(3))
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    outline = Image.new("RGBA", (size, size), INK)
    out.paste(outline, (0, 0), grown)
    out.alpha_composite(small)
    return out


def save(name, img):
    OUT.mkdir(parents=True, exist_ok=True)
    pixel(img, 32).save(OUT / f"{name}.png")
    pixel(img, 16).save(OUT / f"{name}_small.png")


# ---------------------------------------------------------------- the glyphs

def telekinesis(col):
    img, d = layer()
    # a block held still, four brackets pinched shut round it
    d.polygon([(C, 92), (C + 34, 110), (C, 128), (C - 34, 110)], fill=light(col, 0.7))
    d.polygon([(C - 34, 110), (C, 128), (C, 166), (C - 34, 148)], fill=rgb(col))
    d.polygon([(C + 34, 110), (C, 128), (C, 166), (C + 34, 148)], fill=dark(col, 0.3))
    w = 16
    for sx, sy in ((-1, -1), (1, -1), (-1, 1), (1, 1)):
        x, y = C + sx * 86, C + sy * 86
        d.line([(x, y), (x - sx * 52, y)], fill=light(col, 0.4), width=w)
        d.line([(x, y), (x, y - sy * 52)], fill=light(col, 0.4), width=w)
    return img


def ember(col):
    img, d = layer()
    # a bolt's seed opening into five petals
    for k in range(5):
        a = -math.pi / 2 + k * math.tau / 5
        tip = polar(108, a)
        l, r = polar(44, a - 0.62), polar(44, a + 0.62)
        d.polygon([l, tip, r, polar(20, a)], fill=rgb(0xFF6A1C))
        d.polygon([polar(52, a - 0.3), polar(92, a), polar(52, a + 0.3)], fill=rgb(0xFFB040))
    d.ellipse((C - 30, C - 30, C + 30, C + 30), fill=rgb(0x2A0E06))
    d.ellipse((C - 14, C - 14, C + 14, C + 14), fill=rgb(0xFFF0B0))
    return img


def frost(col):
    img, d = layer()
    # rime branching across a fan: a trunk, then needles
    o = (40, 210)
    for a in (-1.05, -0.72, -0.40):
        end = polar(196, a, o)
        d.line([o, end], fill=light(col, 0.5), width=16)
        for f in (0.38, 0.62, 0.84):
            p = (o[0] + (end[0] - o[0]) * f, o[1] + (end[1] - o[1]) * f)
            for side in (-1, 1):
                q = polar(44 * (1.1 - f * 0.5), a + side * 0.75, p)
                d.line([p, q], fill=rgb(col), width=10)
    d.ellipse((o[0] - 18, o[1] - 18, o[0] + 18, o[1] + 18), fill=rgb(0xFFFFFF))
    return img


def crimson_rift(col):
    img, d = layer()
    # one hairline seam on a slant, with registration marks at its two ends
    a, b = (56, 206), (200, 50)
    d.polygon([(a[0] - 10, a[1] - 8), (b[0] - 8, b[1] - 12), (b[0] + 10, b[1] + 8), (a[0] + 8, a[1] + 12)], fill=rgb(col))
    d.line([a, b], fill=rgb(0xFFFFFF), width=10)
    for (x, y) in ((40, 222), (216, 34)):
        d.line([(x - 26, y), (x + 26, y)], fill=light(col, 0.3), width=10)
        d.line([(x, y - 26), (x, y + 26)], fill=light(col, 0.3), width=10)
    return img


def black_sun(col):
    img, d = layer()
    # an eclipse high over a thin crimson horizon, its dark ring lying on the ground below
    d.ellipse((C - 64, 26, C + 64, 154), fill=rgb(col))
    d.ellipse((C - 52, 38, C + 52, 142), fill=(0, 0, 0, 255))
    d.line([(14, 176), (S - 14, 176)], fill=rgb(col), width=8)
    d.ellipse((34, 196, S - 34, 236), outline=dark(col, 0.1), width=14)
    for k in range(5):
        x = 70 + k * 29
        d.line([(x, 168), (x, 150 - (k % 2) * 18)], fill=light(col, 0.5), width=7)
    return img


def detonation(col):
    img, d = layer()
    # the mushroom: a column, a boiling cap and a condensation collar
    d.polygon([(C - 20, 228), (C + 20, 228), (C + 14, 118), (C - 14, 118)], fill=rgb(0xC85A20))
    d.ellipse((C - 92, 40, C + 92, 140), fill=rgb(0xFF8A30))
    d.ellipse((C - 64, 52, C + 22, 112), fill=rgb(0xFFC870))
    d.ellipse((C - 70, 150, C + 70, 176), outline=light(col, 0.6), width=10)
    d.ellipse((C - 96, 214, C + 96, 244), fill=rgb(0xFF6A20))
    return img


def singularity(col):
    img, d = layer()
    # debris sliding round and in, to one bright point
    pts = []
    for k in range(220):
        t = k / 220
        a = t * math.tau * 2.3
        r = 108 * (1 - t) ** 1.2 + 6
        pts.append(polar(r, a))
    for i in range(len(pts) - 1):
        w = int(4 + 16 * (1 - i / len(pts)))
        d.line([pts[i], pts[i + 1]], fill=rgb(col) if i % 40 < 30 else light(col, 0.5), width=w)
    d.ellipse((C - 12, C - 12, C + 12, C + 12), fill=rgb(0xFFFFFF))
    return img


def tempest(col):
    img, d = layer()
    # the funnel, its foot skipping along the ground
    for k in range(7):
        y = 40 + k * 26
        w = 104 - k * 13
        x = C + math.sin(k * 0.9) * 12
        d.arc((x - w, y - 14, x + w, y + 14), 10, 330, fill=rgb(0xE8EEF8), width=12)
    for k in range(4):
        d.ellipse((60 + k * 34, 222 - k * 4, 74 + k * 34, 236 - k * 4), fill=dark(col, 0.3))
    return img


def rewind(col):
    img, d = layer()
    # a clock whose hand turns back
    d.ellipse((C - 86, C - 86, C + 86, C + 86), outline=rgb(col), width=14)
    for k in range(12):
        a = k * math.tau / 12
        d.line([polar(62, a), polar(74, a)], fill=rgb(col), width=8)
    d.line([(C, C), polar(56, -math.pi / 2)], fill=rgb(0xFFF4D0), width=14)
    d.line([(C, C), polar(44, -math.pi * 0.95)], fill=rgb(0xFFF4D0), width=14)
    d.arc((C - 112, C - 112, C + 112, C + 112), 200, 300, fill=rgb(0xFFF4D0), width=12)
    d.polygon([polar(112, math.radians(196)), polar(88, math.radians(214)), polar(134, math.radians(220))], fill=rgb(0xFFF4D0))
    return img


def stasis(col):
    img, d = layer()
    # a faceted pane, an arrow stopped in it
    hexa = [polar(106, math.radians(30 + 60 * k)) for k in range(6)]
    d.polygon(hexa, fill=(*rgb(col)[:3], 255))
    inner = [polar(82, math.radians(30 + 60 * k)) for k in range(6)]
    d.polygon(inner, fill=dark(col, 0.55))
    for k in range(6):
        d.line([(C, C), hexa[k]], fill=light(col, 0.4), width=6)
    d.line([(64, C + 26), (172, C - 26)], fill=rgb(0xFFFFFF), width=12)
    d.polygon([(172, C - 26), (150, C - 34), (164, C - 8)], fill=rgb(0xFFFFFF))
    return img


def horizon_cleave(col):
    img, d = layer()
    # one level cut through three posts, their tops slid aside
    for i, x in enumerate((60, C, 196)):
        d.rectangle((x - 18, 130, x + 18, 236), fill=rgb(0xD8D0C0))
        off = 10 + i * 8
        d.rectangle((x - 18 + off, 40 + i * 6, x + 18 + off, 116 + i * 6), fill=rgb(0xB8B0A0))
    d.line([(8, 124), (S - 8, 124)], fill=rgb(0xFFFFFF), width=12)
    d.line([(8, 124), (S - 8, 124)], fill=rgb(col), width=4)
    return img


def starfall(col):
    img, d = layer()
    # a dark mass, its leading face burning, and the broken crown it raises
    rock = [(92, 40), (150, 30), (184, 70), (172, 118), (116, 128), (80, 92)]
    d.polygon(rock, fill=rgb(0x4A3A34))
    d.line([(116, 128), (172, 118), (184, 70)], fill=rgb(0xFF8A30), width=12)
    d.line([(14, 214), (S - 14, 214)], fill=rgb(0x6A5040), width=10)
    for k, (x, h) in enumerate(((40, 52), (78, 78), (112, 40), (150, 92), (190, 60), (222, 34))):
        d.polygon([(x - 14, 214), (x + 4 * (1 if k % 2 else -1), 214 - h), (x + 14, 214)], fill=rgb(0x7A6050))
    return img


def zenith(col):
    img, d = layer()
    # a second sun sitting on the horizon, arches of plasma round it
    d.pieslice((C - 84, 92, C + 84, 260), 180, 360, fill=rgb(0xFF9A10))
    d.pieslice((C - 60, 116, C + 60, 236), 180, 360, fill=rgb(0xFFE070))
    d.line([(6, 176), (S - 6, 176)], fill=rgb(0xFFF4D0), width=10)
    for a0, r in ((200, 110), (290, 122)):
        d.arc((C - r, 176 - r, C + r, 176 + r), a0, a0 + 50, fill=rgb(col), width=12)
    return img


POWERS = [
    ("telekinesis", 0xB57BFF, telekinesis), ("ember", 0xFF7A2E, ember), ("frost", 0x8FE3FF, frost),
    ("crimson_rift", 0xFF1E3C, crimson_rift), ("black_sun", 0xFF2A6A, black_sun), ("detonation", 0xFFB347, detonation),
    ("singularity", 0xA24BFF, singularity), ("tempest", 0xC9D6E8, tempest), ("rewind", 0xFFD66B, rewind),
    ("stasis", 0x9C7BFF, stasis), ("horizon_cleave", 0xFFF1C9, horizon_cleave), ("starfall", 0xFF8A3D, starfall),
    ("zenith", 0xFFC233, zenith),
]


# ---------------------------------------------------------------- tab marks and the lock

def tab_powers():
    img, d = layer()
    # a bracket with three notches: three powers
    d.line([(40, 40), (40, 216)], fill=rgb(0xFFFFFF), width=26)
    d.line([(40, 40), (96, 40)], fill=rgb(0xFFFFFF), width=26)
    d.line([(40, 216), (96, 216)], fill=rgb(0xFFFFFF), width=26)
    for y in (76, 128, 180):
        d.rectangle((96, y - 14, 216, y + 14), fill=rgb(0xFFFFFF))
    return img


def tab_ultimates():
    img, d = layer()
    # a crown split down its middle
    d.polygon([(20, 210), (20, 70), (78, 130), (118, 40), (118, 210)], fill=rgb(0xFFFFFF))
    d.polygon([(138, 210), (138, 40), (178, 130), (236, 70), (236, 210)], fill=rgb(0xFFFFFF))
    return img


def lock():
    img, d = layer()
    d.arc((70, 24, 186, 150), 180, 360, fill=rgb(0xFFFFFF), width=28)
    d.line([(84, 88), (84, 120)], fill=rgb(0xFFFFFF), width=28)
    d.line([(172, 88), (172, 120)], fill=rgb(0xFFFFFF), width=28)
    d.rectangle((46, 118, 210, 232), fill=rgb(0xFFFFFF))
    d.rectangle((118, 150, 138, 200), fill=(0, 0, 0, 0))
    return img


if __name__ == "__main__":
    for name, color, draw in POWERS:
        save(name, draw(color))
    save("tab_powers", tab_powers())
    save("tab_ultimates", tab_ultimates())
    save("lock", lock())
    print("wrote", len(POWERS), "power glyphs and 3 marks to", OUT)
