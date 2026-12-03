"""Turns the course's frame sequences (run/screenshots/seq/<name>-NNN.png) into animated WebP clips in proof/video/.

Frames are captured every few game ticks at 1920x1080 and played back at that real-time spacing, scaled to 960x540.
Usage: python testing/flight-course/make_video.py
"""
import collections
import pathlib
import re

from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
SEQ = HERE / "run/screenshots/seq"
OUT = HERE.parents[1] / "proof/video"
# ticks between frames for each sequence (must match FlightCourse.sequence calls)
SPACING = {"skim-boost": 2, "dive": 2, "loop-and-tricks": 3, "landing-stone": 2}


def main():
    groups = collections.defaultdict(list)
    for f in sorted(SEQ.glob("*.png")):
        m = re.fullmatch(r"(.+)-(\d{3})\.png", f.name)
        if m:
            groups[m.group(1)].append(f)
    OUT.mkdir(parents=True, exist_ok=True)
    for name, files in sorted(groups.items()):
        frames = [Image.open(f).convert("RGB").resize((960, 540), Image.LANCZOS) for f in files]
        ms = SPACING.get(name, 2) * 50
        target = OUT / f"{name}.webp"
        frames[0].save(target, save_all=True, append_images=frames[1:], duration=ms, loop=0, quality=80, method=4)
        print(f"{target.relative_to(HERE.parents[1])}: {len(frames)} frames, {len(frames) * ms / 1000:.1f} s real time")


if __name__ == "__main__":
    main()
