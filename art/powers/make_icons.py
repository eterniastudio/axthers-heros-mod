"""Draws the power wheel's icons (original art): a dark disc with a coloured rim and a symbol for each power.
Rendered at 256 px and reduced to 64 px. Run from anywhere: writes into src/main/resources/assets/axthers_heros/textures/gui/power/."""
import math
import pathlib

from PIL import Image, ImageDraw, ImageFilter

OUT = pathlib.Path(__file__).resolve().parents[2] / "src/main/resources/assets/axthers_heros/textures/gui/power"
S = 256
C = S / 2


def rgb(h, a=255):
    return ((h >> 16) & 255, (h >> 8) & 255, h & 255, a)


def base(color):
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.ellipse((8, 8, S - 8, S - 8), fill=(14, 11, 20, 235))
    d.ellipse((8, 8, S - 8, S - 8), outline=rgb(color), width=10)
    return img, d


def glow(img, color, radius=10):
    """Adds a soft glow of the symbol's own light under it."""
    layer = img.copy().filter(ImageFilter.GaussianBlur(radius))
    out = Image.alpha_composite(layer, img)
    return out


def polar(r, a):
    return (C + r * math.cos(a), C + r * math.sin(a))


def symbol_layer():
    return Image.new("RGBA", (S, S), (0, 0, 0, 0))


def finish(name, color, sym):
    img, _ = base(color)
    sym = glow(sym, color, 8)
    img = Image.alpha_composite(img, sym)
    img = img.resize((64, 64), Image.LANCZOS)
    OUT.mkdir(parents=True, exist_ok=True)
    img.save(OUT / f"{name}.png")


def telekinesis(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    # a floating block held in three arcs of force
    d.polygon([(128, 84), (168, 106), (128, 128), (88, 106)], fill=(214, 190, 255, 255))
    d.polygon([(88, 106), (128, 128), (128, 172), (88, 150)], fill=(160, 120, 230, 255))
    d.polygon([(168, 106), (128, 128), (128, 172), (168, 150)], fill=(120, 80, 200, 255))
    for i, r in enumerate((70, 86, 100)):
        a0 = 200 + i * 12
        d.arc((C - r, C - r, C + r, C + r), a0, a0 + 70, fill=rgb(col), width=8)
        d.arc((C - r, C - r, C + r, C + r), a0 + 180, a0 + 250, fill=rgb(col), width=8)
    return s


def ember(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    pts = []
    for k in range(60):
        t = k / 60 * math.tau
        r = 46 * (1 + 0.6 * max(0, -math.sin(t)) ** 2)
        pts.append((C + 0.9 * r * math.cos(t) - 10, C + r * math.sin(t) * (1.4 if math.sin(t) < 0 else 1) + 18))
    d.polygon(pts, fill=rgb(0xFF5A14))
    d.ellipse((C - 40, C - 6, C + 22, C + 56), fill=rgb(0xFFB040))
    d.ellipse((C - 24, C + 12, C + 6, C + 42), fill=rgb(0xFFF0B0))
    return s


def frost(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    for k in range(6):
        a = k * math.pi / 3 - math.pi / 2
        d.line([polar(0, a), polar(92, a)], fill=rgb(0xDFF8FF), width=12)
        for f in (46, 70):
            for side in (-1, 1):
                p0 = polar(f, a)
                p1 = (p0[0] + 24 * math.cos(a + side * 0.8), p0[1] + 24 * math.sin(a + side * 0.8))
                d.line([p0, p1], fill=rgb(col), width=9)
    d.ellipse((C - 14, C - 14, C + 14, C + 14), fill=rgb(0xFFFFFF))
    return s


def crimson_rift(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.ellipse((C - 84, C - 84, C + 84, C + 84), outline=rgb(col), width=8)
    d.ellipse((C - 64, C - 64, C + 64, C + 64), outline=rgb(0x801020), width=5)
    for k in range(12):
        a = k * math.tau / 12
        d.line([polar(66, a), polar(82, a + 0.12)], fill=rgb(col), width=5)
    d.line([(52, 206), (204, 50)], fill=rgb(0xFFFFFF), width=10)
    d.line([(46, 212), (210, 44)], fill=rgb(0xFF4050, 160), width=20)
    return s


def black_sun(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.ellipse((24, C - 6, S - 24, C + 6), fill=rgb(col, 200))
    d.ellipse((C - 66, C - 66, C + 66, C + 66), fill=rgb(0xFFB0C8))
    d.ellipse((C - 58, C - 58, C + 58, C + 58), fill=(0, 0, 0, 255))
    return s


def detonation(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.rectangle((C - 16, C, C + 16, C + 76), fill=rgb(0xC85A20))
    d.ellipse((C - 80, C - 74, C + 80, C + 22), fill=rgb(0xFF8A30))
    d.ellipse((C - 52, C - 60, C + 52, C + 4), fill=rgb(0xFFC870))
    d.ellipse((C - 70, C + 58, C + 70, C + 88), fill=rgb(0xFF6A20))
    return s


def singularity(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.ellipse((C - 100, C - 40, C + 100, C + 40), fill=rgb(col))
    d.ellipse((C - 80, C - 28, C + 80, C + 28), fill=rgb(0xE0C0FF))
    d.ellipse((C - 34, C - 34, C + 34, C + 34), fill=(0, 0, 0, 255))
    d.ellipse((C - 40, C - 40, C + 40, C + 40), outline=rgb(0xFFFFFF), width=4)
    return s


def tempest(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    for k in range(7):
        y = 60 + k * 22
        w = 96 - k * 12
        x = C + math.sin(k * 0.9) * 10
        d.arc((x - w, y - 12, x + w, y + 12), 10, 330, fill=rgb(0xE8EEF8), width=10)
    return s


def rewind(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.ellipse((C - 78, C - 78, C + 78, C + 78), outline=rgb(col), width=10)
    for k in range(12):
        a = k * math.tau / 12
        d.line([polar(62, a), polar(74, a)], fill=rgb(col), width=6)
    d.line([(C, C), polar(50, -math.pi / 2)], fill=rgb(0xFFF4D0), width=10)
    d.line([(C, C), polar(36, math.pi * 0.85)], fill=rgb(0xFFF4D0), width=10)
    d.arc((C - 98, C - 98, C + 98, C + 98), 200, 320, fill=rgb(0xFFF4D0), width=8)
    d.polygon([polar(98, math.radians(196)), polar(78, math.radians(214)), polar(116, math.radians(220))], fill=rgb(0xFFF4D0))
    return s


def stasis(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.rectangle((C - 60, 52, C + 60, 64), fill=rgb(0xE8DCFF))
    d.rectangle((C - 60, 192, C + 60, 204), fill=rgb(0xE8DCFF))
    d.polygon([(C - 48, 64), (C + 48, 64), (C + 8, C), (C + 48, 192), (C - 48, 192), (C - 8, C)], fill=rgb(col))
    d.polygon([(C - 30, 172), (C + 30, 172), (C, 140)], fill=rgb(0xFFFFFF))
    return s


def horizon_cleave(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.ellipse((24, C - 34, S - 24, C + 34), outline=rgb(0xFFFFFF), width=8)
    for k in range(24):
        a = k * math.tau / 24
        x, y = C + 104 * math.cos(a), C + 34 * math.sin(a)
        x2, y2 = C + 90 * math.cos(a), C + 26 * math.sin(a)
        d.line([(x, y), (x2, y2)], fill=rgb(col), width=4)
    d.line([(20, C + 2), (S - 20, C - 2)], fill=rgb(0xFFF8E0), width=6)
    return s


def starfall(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    d.polygon([(200, 40), (150, 110), (120, 92)], fill=rgb(0xFF7A2A, 200))
    d.polygon([(214, 60), (160, 128), (140, 100)], fill=rgb(0xFFB060, 180))
    rock = [(96, 112), (140, 104), (164, 140), (150, 182), (104, 190), (78, 156)]
    d.polygon(rock, fill=rgb(0x4A3A34))
    d.line([(100, 130), (130, 150), (120, 176)], fill=rgb(0xFF8A30), width=6)
    d.line([(140, 120), (128, 148)], fill=rgb(0xFF8A30), width=5)
    return s


def zenith(col):
    s = symbol_layer(); d = ImageDraw.Draw(s)
    for k in range(16):
        a = k * math.tau / 16
        r1 = 98 if k % 2 == 0 else 84
        d.polygon([polar(58, a - 0.12), polar(r1, a), polar(58, a + 0.12)], fill=rgb(0xFFD040))
    d.ellipse((C - 56, C - 56, C + 56, C + 56), fill=rgb(0xFF9A10))
    d.ellipse((C - 40, C - 40, C + 40, C + 40), fill=rgb(0xFFE070))
    return s


POWERS = [
    ("telekinesis", 0xB57BFF, telekinesis), ("ember", 0xFF7A2E, ember), ("frost", 0x8FE3FF, frost),
    ("crimson_rift", 0xFF1E3C, crimson_rift), ("black_sun", 0xFF2A6A, black_sun), ("detonation", 0xFFB347, detonation),
    ("singularity", 0xA24BFF, singularity), ("tempest", 0xC9D6E8, tempest), ("rewind", 0xFFD66B, rewind),
    ("stasis", 0x9C7BFF, stasis), ("horizon_cleave", 0xFFF1C9, horizon_cleave), ("starfall", 0xFF8A3D, starfall),
    ("zenith", 0xFFC233, zenith),
]

if __name__ == "__main__":
    for name, color, draw in POWERS:
        finish(name, color, draw(color))
    print("wrote", len(POWERS), "icons to", OUT)
