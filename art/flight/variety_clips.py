"""Authors the Afterimage variety families into the GeckoLib animation file (idempotent: rerun after edits).

Each clip answers a flight state the earlier set had no silhouette for: rising and sinking on the spot, sliding
sideways, a held boost, climbing or sinking while flying backward, a tight squeeze, a fast low pass over land, steep
dives and climbs, hard carves, plus the beats for turning into backward flight, running out a landing and a vertical
launch. Mirrors serve a left-handed flier, who leads with the other side.

Same conventions as water_clips.py (degrees on the rig's real bones; an arm at x = -180 points along the line of
flight, x = +75 sweeps it back along the body; a thigh at negative x lifts the knee, a shin at positive x bends it).

Usage: python art/flight/variety_clips.py
"""
import json

from water_clips import ANIM, blend, breathe, kf, mirror

# ------------------------------------------------------------------ sustained poses

# Rising straight up on the spot: one fist up, the other arm low, legs trailing long beneath.
HOVER_RISE = {
    "hips": [0, -4, 1], "chest": [-3, 4, -2], "head": [-12, 0, 0],
    "left_arm": [10, 0, -14], "left_forearm": [-12, 0, -2],
    "right_arm": [-170, -6, 8], "right_forearm": [-4, 0, 0],
    "left_thigh": [4, 0, -2], "left_shin": [6, 0, 0],
    "right_thigh": [8, 0, 2], "right_shin": [14, 0, 0],
}

# Sinking straight down: knees drawn up, arms out low for balance, eyes on the ground below.
HOVER_SINK = {
    "hips": [4, 0, 0], "chest": [6, 0, 0], "head": [14, 0, 0],
    "left_arm": [8, 0, -38], "left_forearm": [-24, 0, -6],
    "right_arm": [8, 0, 38], "right_forearm": [-24, 0, 6],
    "left_thigh": [-48, 4, -6], "left_shin": [70, 0, 0],
    "right_thigh": [-34, -4, 6], "right_shin": [58, 0, 0],
}

# Sliding left on the spot: the lead arm reaches out into the slide, the head turns with it, the trailing leg crosses.
STRAFE_LEFT = {
    "hips": [0, 4, -6], "chest": [0, -6, 10], "head": [0, 14, -4],
    "left_arm": [-30, 10, -70], "left_forearm": [-10, 0, -4],
    "right_arm": [20, -10, 10], "right_forearm": [-50, 0, 6],
    "left_thigh": [-10, 0, -14], "left_shin": [14, 0, 0],
    "right_thigh": [-20, 0, -4], "right_shin": [34, 0, 0],
}

# A held boost: both fists driven forward through the boom, head tucked between them, legs locked together.
BOOST = {
    "hips": [-2, 0, 0], "chest": [-12, 0, 0], "head": [-4, 0, 0],
    "left_arm": [-176, 10, -8], "left_forearm": [-2, 0, 0],
    "right_arm": [-176, -10, 8], "right_forearm": [-2, 0, 0],
    "left_thigh": [2, 2, -1], "left_shin": [4, 0, 0],
    "right_thigh": [4, -2, 1], "right_shin": [6, 0, 0],
}

# Backward and up (looking down while braked into reverse): legs swing under, arms reach forward and down.
BACK_CLIMB = {
    "hips": [8, 6, -2], "chest": [16, -10, 3], "head": [18, 0, 0],
    "left_arm": [-40, -8, -30], "left_forearm": [-40, 0, -6],
    "right_arm": [-52, 8, 24], "right_forearm": [-48, 0, 6],
    "left_thigh": [-46, 4, -7], "left_shin": [52, 0, 0],
    "right_thigh": [-30, -5, 6], "right_shin": [40, 0, 0],
}

# Backward and down: the body tips back, arms float up and out, legs stretch ahead.
BACK_SINK = {
    "hips": [2, 6, -2], "chest": [4, -12, 4], "head": [-6, 0, 0],
    "left_arm": [-110, -10, -40], "left_forearm": [-30, 0, -6],
    "right_arm": [-120, 10, 36], "right_forearm": [-34, 0, 6],
    "left_thigh": [-14, 4, -6], "left_shin": [24, 0, 0],
    "right_thigh": [2, -5, 5], "right_shin": [12, 0, 0],
}

# A tight squeeze (walls close around the hitbox): one arm leads, the other pins flat to the side, legs together.
SQUEEZE = {
    "hips": [0, 0, 0], "chest": [-6, 0, 0], "head": [-10, 0, 0],
    "left_arm": [80, 0, -2], "left_forearm": [-4, 0, 0],
    "right_arm": [-176, -2, 4], "right_forearm": [-2, 0, 0],
    "left_thigh": [0, 0, -1], "left_shin": [2, 0, 0],
    "right_thigh": [2, 0, 1], "right_shin": [2, 0, 0],
}

# Fast and low over land: flat body, knees folded up behind to clear the ground, arms back, chin up.
LOW_PASS = {
    "hips": [-2, -6, 2], "chest": [-10, 10, -4], "head": [-8, -6, 2],
    "left_arm": [70, 6, -18], "left_forearm": [-12, 0, -3],
    "right_arm": [76, -8, 14], "right_forearm": [-10, 0, 3],
    "left_thigh": [-6, 4, -3], "left_shin": [86, 0, 0],
    "right_thigh": [4, -4, 3], "right_shin": [74, 0, 0],
}

# A near-vertical dive: a missile, both arms swept tight along the body, legs straight, eyes on the target.
DIVE_STEEP = {
    "hips": [-2, -2, 1], "chest": [-10, 4, -2], "head": [-20, 0, 0],
    "left_arm": [84, 6, -8], "left_forearm": [-4, 0, 0],
    "right_arm": [86, -6, 8], "right_forearm": [-4, 0, 0],
    "left_thigh": [-2, 2, -1], "left_shin": [6, 0, 0],
    "right_thigh": [2, -2, 1], "right_shin": [4, 0, 0],
}

# A near-vertical climb: the rocket, one fist up, the other arm tight to the side, one knee bent.
CLIMB_STEEP = {
    "hips": [0, -6, 2], "chest": [-6, 8, -3], "head": [-10, 0, 0],
    "left_arm": [66, 4, -10], "left_forearm": [-20, 0, -4],
    "right_arm": [-178, -4, 6], "right_forearm": [0, 0, 0],
    "left_thigh": [-24, 4, -4], "left_shin": [40, 0, 0],
    "right_thigh": [6, -3, 3], "right_shin": [8, 0, 0],
}

# A hard carve to the left (bank past the normal carve): deeper twist, inside knee tucked high, inside arm out.
CARVE_HARD_LEFT = {
    "hips": [-2, 12, -4], "chest": [-12, -30, 16], "head": [10, -20, 8],
    "left_arm": [8, -26, -76], "left_forearm": [-60, 12, -16],
    "right_arm": [80, -2, 8], "right_forearm": [-10, -2, 4],
    "left_thigh": [-68, 10, -14], "left_shin": [96, 0, -4],
    "right_thigh": [16, -6, 10], "right_shin": [12, 0, 0],
}

# ------------------------------------------------------------------ beats

STAND = {b: [0, 0, 0] for b in ("hips", "chest", "head", "left_arm", "left_forearm", "right_arm", "right_forearm",
                                  "left_thigh", "left_shin", "right_thigh", "right_shin")}
FLARE = {
    "hips": [10, 0, 0], "chest": [16, 0, 0], "head": [6, 0, 0],
    "left_arm": [-60, 0, -50], "left_forearm": [-20, 0, -6],
    "right_arm": [-60, 0, 50], "right_forearm": [-20, 0, 6],
    "left_thigh": [-50, 4, -6], "left_shin": [40, 0, 0],
    "right_thigh": [-40, -4, 6], "right_shin": [30, 0, 0],
}
# Running out a fast landing: legs reach and stride, arms pump against them, then the body settles upright.
STRIDE_A = {
    "hips": [6, 0, 0], "chest": [10, 4, 0], "head": [-4, 0, 0],
    "left_arm": [30, 0, -10], "left_forearm": [-40, 0, 0],
    "right_arm": [-40, 0, 10], "right_forearm": [-50, 0, 0],
    "left_thigh": [-50, 0, 0], "left_shin": [20, 0, 0],
    "right_thigh": [24, 0, 0], "right_shin": [60, 0, 0],
}
STRIDE_B = {
    "hips": [6, 0, 0], "chest": [10, -4, 0], "head": [-4, 0, 0],
    "left_arm": [-40, 0, -10], "left_forearm": [-50, 0, 0],
    "right_arm": [30, 0, 10], "right_forearm": [-40, 0, 0],
    "left_thigh": [24, 0, 0], "left_shin": [60, 0, 0],
    "right_thigh": [-50, 0, 0], "right_shin": [20, 0, 0],
}
CROUCH = {
    "hips": [10, 0, 0], "chest": [24, 0, 0], "head": [-16, 0, 0],
    "left_arm": [40, 0, -14], "left_forearm": [-30, 0, 0],
    "right_arm": [40, 0, 14], "right_forearm": [-30, 0, 0],
    "left_thigh": [-62, 0, -4], "left_shin": [104, 0, 0],
    "right_thigh": [-62, 0, 4], "right_shin": [104, 0, 0],
}
LAUNCH_UP = blend(HOVER_RISE, {"head": [-20, 0, 0], "right_arm": [-178, -4, 6], "left_arm": [24, 0, -8]}, 1.0)


def first_pose(clip):
    """The clip's pose at its first rotation key (degrees per bone)."""
    out = {}
    for bone, channels in clip["bones"].items():
        rot = channels.get("rotation")
        if isinstance(rot, dict) and rot:
            key = min(rot, key=float)
            value = rot[key]
            if isinstance(value, dict):
                value = value.get("post", value.get("vector"))
            out[bone] = [float(v) for v in value]
        elif isinstance(rot, list):
            out[bone] = [float(v) for v in rot]
    return out


def mirror_values(values, negate):
    out = []
    for i, v in enumerate(values):
        f = float(v)
        out.append(f"{-f if i in negate and f != 0 else f:g}")
    return out


def mirror_clip(clip):
    """An existing clip mirrored left for right: bones swap, rotation y and z flip, position x flips."""
    swapped = {}
    for bone, channels in clip["bones"].items():
        name = ("right_" + bone[5:]) if bone.startswith("left_") else ("left_" + bone[6:]) if bone.startswith("right_") else bone
        out = {}
        for channel, keys in channels.items():
            negate = {1, 2} if channel == "rotation" else {0} if channel == "position" else set()
            if isinstance(keys, list):
                out[channel] = mirror_values(keys, negate)
                continue
            frames = {}
            for t, value in keys.items():
                if isinstance(value, dict):
                    value = dict(value)
                    for side in ("pre", "post", "vector"):
                        if side in value:
                            value[side] = mirror_values(value[side], negate)
                else:
                    value = mirror_values(value, negate)
                frames[t] = value
            out[channel] = frames
        swapped[name] = out
    mirrored = dict(clip)
    mirrored["bones"] = swapped
    return mirrored


def sustained(pose, length, buffet):
    return {0: pose, length / 2: breathe(pose, buffet), length: pose}


def clips(existing):
    back = first_pose(existing["afterimage_backflight"])
    out = {
        "afterimage_hover_rise": kf(sustained(HOVER_RISE, 1.6, 2)),
        "afterimage_hover_sink": kf(sustained(HOVER_SINK, 1.8, -2)),
        "afterimage_strafe_left": kf(sustained(STRAFE_LEFT, 1.4, 2)),
        "afterimage_strafe_right": kf(mirror(sustained(STRAFE_LEFT, 1.4, 2))),
        "afterimage_boost": kf({0: BOOST, 0.15: breathe(BOOST, -1.5), 0.3: BOOST, 0.45: breathe(BOOST, 1.5), 0.6: BOOST}),
        "afterimage_boost_mirror": kf(mirror({0: BOOST, 0.15: breathe(BOOST, -1.5), 0.3: BOOST, 0.45: breathe(BOOST, 1.5),
                                              0.6: BOOST})),
        "afterimage_backflight_climb": kf(sustained(BACK_CLIMB, 1.8, 2)),
        "afterimage_backflight_sink": kf(sustained(BACK_SINK, 2.0, -2)),
        "afterimage_squeeze": kf(sustained(SQUEEZE, 1.2, 0.8)),
        "afterimage_low_pass": kf(sustained(LOW_PASS, 0.9, -2)),
        "afterimage_low_pass_mirror": kf(mirror(sustained(LOW_PASS, 0.9, -2))),
        "afterimage_dive_steep": kf(sustained(DIVE_STEEP, 0.8, -1.5)),
        "afterimage_climb_steep": kf(sustained(CLIMB_STEEP, 1.2, 2)),
        "afterimage_carve_hard_left": kf(sustained(CARVE_HARD_LEFT, 1.3, 3)),
        "afterimage_carve_hard_right": kf(mirror(sustained(CARVE_HARD_LEFT, 1.3, 3))),
        # beats
        "reverse_turn": kf({0: FLARE, 0.22: blend(FLARE, back, 0.6), 0.55: back}, loop=False),
        "touchdown_run": kf({0: STRIDE_A, 0.16: STRIDE_B, 0.32: blend(STRIDE_A, STAND, 0.4), 0.5: blend(STRIDE_B, STAND, 0.7),
                             0.7: STAND}, loop=False),
        "takeoff_vertical": kf({0: CROUCH, 0.14: blend(CROUCH, LAUNCH_UP, 0.5), 0.3: LAUNCH_UP, 0.8: HOVER_RISE}, loop=False),
    }
    for base in ("afterimage_dive", "afterimage_climb", "afterimage_skim", "afterimage_skim_fast"):
        out[base + "_mirror"] = mirror_clip(existing[base])
    return out


def main():
    data = json.loads(ANIM.read_text(encoding="utf-8"))
    animations = data["animations"]
    made = clips(animations)
    animations.update(made)
    ANIM.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {len(made)} variety clips; {len(animations)} clips in total")


if __name__ == "__main__":
    main()
