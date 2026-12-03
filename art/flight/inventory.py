"""Writes docs/ANIMATIONS.md: every clip in the runtime animation file, its trigger and how it was verified.

Usage: python art/flight/inventory.py
"""
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANIM = ROOT / "src/main/resources/assets/axthers_heros/animations/hero_flight.animation.json"
OUT = ROOT / "docs/ANIMATIONS.md"
# Clips the hidden-window course recorded the avatar playing (written by testing/flight-course at the end of a run).
OBSERVED = ROOT / "proof/course-clips.txt"

COURSE = "course"
HARNESS = "earlier harness (fluent-flight-check)"
MANUAL = "not automated"

HERO = {
    "anime_hover": ("Hover", "Hovering (mode HOVER)", COURSE),
    "anime_rush": ("Travel", "Forward flight at cruise, no recent acceleration", COURSE),
    "afterimage_drive": ("Travel", "Accelerating (speed rising faster than 0.028 b/t per tick), lingers 9 ticks", COURSE),
    "afterimage_drift": ("Travel", "Coasting: forward released (local) or slowing (observers)", HARNESS),
    "afterimage_mach": ("Travel", "Faster than the second sonic band", COURSE),
    "afterimage_dive": ("Travel", "Path more than 25 deg below level", COURSE),
    "afterimage_climb": ("Travel", "Path more than 23 deg above level", HARNESS),
    "afterimage_pullout": ("Travel", "Climbing out of a remembered dive (13 ticks)", HARNESS),
    "afterimage_carve_left": ("Travel", "Bank past 22 deg left (exits under 13)", HARNESS),
    "afterimage_carve_right": ("Travel", "Bank past 22 deg right (exits under 13)", HARNESS),
    "afterimage_backflight": ("Travel", "Flying backward (S)", COURSE),
    "afterimage_skim": ("Water", "Skimming at cruise speed: the relaxed low pass", COURSE),
    "afterimage_skim_fast": ("Water", "Skimming above 2.4 b/t (surge or boost)", COURSE),
    "afterimage_skim_trail": ("Water", "Skimming under 0.55 blocks over the water above 0.7 b/t: the hand trails in the spray", COURSE),
    "afterimage_skim_carve_left": ("Water", "Banked carve while skimming, left", COURSE),
    "afterimage_skim_carve_right": ("Water", "Banked carve while skimming, right", COURSE),
    "afterimage_skim_entry": ("Water", "Settling onto the water out of a dive (12 ticks)", COURSE),
    "afterimage_skim_pullup": ("Water", "Climbing hard off the water (16 ticks)", COURSE),
    "water_dive": ("Water", "One-shot as a dive breaks the surface (WATER_ENTRY)", COURSE),
    "water_breach": ("Water", "One-shot as flight resumes out of the water (WATER_EXIT)", COURSE),
    "loop_entry": ("Loops", "Loop phase: climbing into the loop", COURSE),
    "loop_inverted": ("Loops", "Loop phase: inverted over the top", COURSE),
    "loop_recover": ("Loops", "Loop phase: descending and pulling out", COURSE),
    "front_tuck": ("Tricks", "R: front flip", COURSE),
    "back_layout": ("Tricks", "back + R: backflip", COURSE),
    "roll_left": ("Tricks", "left + R: barrel roll", COURSE),
    "roll_right": ("Tricks", "right + R: barrel roll", HARNESS),
    "takeoff": ("Takeoff and landing", "TAKEOFF beat", COURSE),
    "launch_stride": ("Takeoff and landing", "TAKEOFF beat with forward held", HARNESS),
    "touchdown_step": ("Takeoff and landing", "Soft landing", MANUAL),
    "landing_skid": ("Takeoff and landing", "Hard landing below crater strength", COURSE),
    "landing_crater": ("Takeoff and landing", "Hard landing at crater strength (1.1 or more)", COURSE),
    "brake": ("Braking", "Back key at speed (BRAKE beat)", COURSE),
    "release": ("Gestures", "H released in mid-air", MANUAL),
    "swing": ("Gestures", "Arm swing while flying", MANUAL),
    "cast": ("Gestures", "Using an item while flying", MANUAL),
    "flinch": ("Gestures", "Hurt, or a crash into a wall", MANUAL),
    "sonic_break": ("Sonic gestures", "First sonic band crossing", MANUAL),
    "sonic_double_break": ("Sonic gestures", "Second sonic band crossing", MANUAL),
    "sonic_crown_break": ("Sonic gestures", "Third band or manual boom", MANUAL),
    "sonic_airbrake": ("Sonic gestures", "Boom air-brake", MANUAL),
}

OTHER = {
    "hover": "hover", "cruise": "cruise", "surge": "surge", "surge_build": "surge build", "surge_peak": "surge peak",
    "coast": "coast", "dive": "dive", "dive_brace": "dive brace", "pull_up": "pull-up", "rise": "rise", "sink": "sink",
    "sway": "sway", "bank_left": "bank", "bank_right": "bank", "sonic_carve_left": "fast bank",
    "sonic_carve_right": "fast bank", "land": "landing", "land_hard": "hard landing", "fall_soft": "flight ended in mid-air",
    "astral_drift": "astral source", "astral_hover": "astral source", "levitate_drift": "levitation source",
    "levitate_hover": "levitation source", "lich_drift": "lich source", "lich_hover": "lich source",
}


def main():
    anim = json.loads(ANIM.read_text(encoding="utf-8"))["animations"]
    observed = set(OBSERVED.read_text(encoding="utf-8").split()) if OBSERVED.exists() else set()
    rows, unclassified = [], []
    for name in sorted(anim):
        base = name.removesuffix("_mirror")
        clip = anim[name]
        if base in HERO:
            family, trigger, verified = HERO[base]
            # only a clip the course actually recorded counts as course-verified
            if name in observed or (name != base and base in observed and name in observed):
                verified = COURSE
            elif verified == COURSE:
                verified = MANUAL
            if name != base:
                trigger = f"Mirror of `{base}`, for a left-leading flier"
            rows.append((family, name, clip["animation_length"], clip.get("loop", False), trigger, verified))
        elif name not in OTHER:
            unclassified.append(name)
    rows.sort()
    lines = [
        "# Animation inventory", "",
        f"`hero_flight.animation.json` holds {len(anim)} GeckoLib clips. The editable rig and animations are in "
        "`art/flight/hero_flight.bbmodel`. The water family is generated by `art/flight/water_clips.py`.", "",
        "**Verified** says how each clip was confirmed to play in real flight. *course* means `testing/flight-course` recorded "
        "the avatar selecting it during the automated hidden-window run. *earlier harness* means only the previous "
        "fluent-flight-check run recorded it. *not automated* means no automated run triggers it.", "",
        "## Afterimage (hero)", "",
        "| Family | Clip | Length (s) | Loop | Trigger | Verified |", "|---|---|---|---|---|---|",
    ]
    for family, name, length, loop, trigger, verified in rows:
        lines.append(f"| {family} | `{name}` | {length} | {loop} | {trigger} | {verified} |")
    lines += ["", "## Other flight sources", "",
              "These clips serve the non-hero sources still available through the API: levitation, lich, astral, bat, "
              "bird, glide and mounts. Afterimage is the only hero style.", "", "| Clip | Used for |", "|---|---|"]
    for name in sorted(OTHER):
        if name in anim:
            lines.append(f"| `{name}` | {OTHER[name]} |")
    if unclassified:
        lines += ["", "Unclassified: " + ", ".join(f"`{n}`" for n in unclassified)]
    OUT.parent.mkdir(exist_ok=True)
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(anim)} clips, {len(rows)} hero rows, unclassified: {unclassified}")


if __name__ == "__main__":
    main()
