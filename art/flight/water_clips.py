"""Authors the Afterimage water family into the GeckoLib animation file (idempotent: rerun after edits).

Poses are written by hand as keyframes on the rig's real bones (degrees, GeckoLib convention: an arm at x = -180
points overhead along the line of flight, x = +75 sweeps it back along the body). Mirrored clips are exact left/right
mirrors: the left and right bones swap and their y and z rotations change sign.

Usage: python art/flight/water_clips.py
"""
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANIM = ROOT / "src/main/resources/assets/axthers_heros/animations/hero_flight.animation.json"


def kf(times_poses, loop=True, length=None, lerp="catmullrom"):
    """times_poses: {time: {bone: [x, y, z]}} -> GeckoLib clip with rotation keyframes per bone."""
    bones = {}
    for t, pose in sorted(times_poses.items()):
        for bone, rot in pose.items():
            channel = bones.setdefault(bone, {}).setdefault("rotation", {})
            channel[f"{t:g}"] = {"post": [f"{v:g}" for v in rot], "lerp_mode": lerp}
    clip = {"animation_length": length or max(times_poses), "bones": bones}
    if loop is True:
        clip["loop"] = True
    elif loop:
        clip["loop"] = loop
    return clip


def mirror_pose(pose):
    out = {}
    for bone, (x, y, z) in pose.items():
        if bone.startswith("left_"):
            bone = "right_" + bone[5:]
        elif bone.startswith("right_"):
            bone = "left_" + bone[6:]
        out[bone] = [x, -y, -z]
    return out


def mirror(times_poses):
    return {t: mirror_pose(p) for t, p in times_poses.items()}


def blend(a, b, k):
    """Pose a moved k of the way toward pose b (bones missing from one side are kept as they are)."""
    out = dict(a)
    for bone, rb in b.items():
        ra = a.get(bone, [0, 0, 0])
        out[bone] = [ra[i] + (rb[i] - ra[i]) * k for i in range(3)]
    return out


def breathe(pose, amount, bones=("chest", "left_arm", "right_arm")):
    """A small buffet of the same pose (pressure on the body at speed), for the in-between key of a loop."""
    out = dict(pose)
    for bone in bones:
        if bone in out:
            x, y, z = out[bone]
            out[bone] = [x + amount, y, z - amount * 0.6]
    return out


# ------------------------------------------------------------------ reference poses (from the existing rig)

SKIM = {
    "hips": [-2, -10, 3], "chest": [-6, 20, -8], "head": [6, -8, 3],
    "left_arm": [22.7, 0.8, -41.6], "left_forearm": [-16.4, 5.5, -7.8],
    "right_arm": [63.4, -12.9, 17.9], "right_forearm": [-22.6, -3.5, 5],
    "left_thigh": [-36.9, 8, -8], "left_shin": [51.9, 0, 0],
    "right_thigh": [9.1, -5, 4], "right_shin": [12.5, 0, 0],
}
DIVE = {
    "hips": [-3, -4, 1], "chest": [-13, 8, -3], "head": [4, 0, 0],
    "left_arm": [66.4, 4.1, -12.9], "left_forearm": [-16.6, 0, -3.8],
    "right_arm": [73.4, -5.1, 9.8], "right_forearm": [-10.8, 0, 3.8],
    "left_thigh": [-16.1, 4, -3], "left_shin": [24.2, 0, 0],
    "right_thigh": [8.1, -3, 3], "right_shin": [9.5, 0, 0],
}
PULLOUT_END = {
    "hips": [-3, -5, 2], "chest": [-9, 12, -5], "head": [2, -4, 2],
    "left_arm": [45, 4, -22], "left_forearm": [-18, 0, -5],
    "right_arm": [70, -10, 13], "right_forearm": [-13, 0, 4],
    "left_thigh": [-28, 4, -5], "left_shin": [35, 0, 0],
    "right_thigh": [9, -3, 4], "right_shin": [10, 0, 0],
}

# ------------------------------------------------------------------ the water family

# Committed high-speed skim: flatter and longer, both arms swept back, the free hand reaching lower toward the wake.
SKIM_FAST = {
    "hips": [-3, -8, 2], "chest": [-10, 16, -6], "head": [8, -6, 2],
    "left_arm": [34, 4, -50], "left_forearm": [-9, 4, -6],
    "right_arm": [78, -10, 10], "right_forearm": [-8, -2, 3],
    "left_thigh": [-30, 4, -5], "left_shin": [42, 0, 0],
    "right_thigh": [12, -4, 3], "right_shin": [9, 0, 0],
}

# Banked skim to the left: the inside (left) side drops toward the water, the inside knee tucks, the inside hand dips.
SKIM_CARVE_LEFT = {
    "hips": [-1, 6, -3], "chest": [-8, -16, 10], "head": [8, -12, 6],
    "left_arm": [16, -14, -60], "left_forearm": [-28, 8, -12],
    "right_arm": [70, -6, 12], "right_forearm": [-16, -3, 5],
    "left_thigh": [-52, 8, -10], "left_shin": [76, 0, -3],
    "right_thigh": [12, -4, 7], "right_shin": [14, 0, 0],
}

# The hand trail: low over the water the left hand reaches down and back into the spray, the head turns to watch it.
SKIM_TRAIL = {
    "hips": [-2, -12, 4], "chest": [-4, 24, -10], "head": [10, 16, -6],
    "left_arm": [12, 6, -64], "left_forearm": [-6, 2, -4],
    "right_arm": [66, -12, 16], "right_forearm": [-20, -3, 5],
    "left_thigh": [-34, 8, -8], "left_shin": [48, 0, 0],
    "right_thigh": [10, -5, 4], "right_shin": [12, 0, 0],
}

# Breaking off the water: chest lifts, both arms drive forward and up, legs tuck, then it settles into the pull-out.
PULLUP_DRIVE = {
    "hips": [6, -2, 1], "chest": [14, 6, -2], "head": [16, 0, 0],
    "left_arm": [-40, 12, -34], "left_forearm": [-30, 2, -6],
    "right_arm": [-28, -12, 30], "right_forearm": [-34, -2, 6],
    "left_thigh": [-58, 6, -6], "left_shin": [70, 0, 0],
    "right_thigh": [-38, -6, 6], "right_shin": [58, 0, 0],
}

# Flaring into a skim: chest comes up, legs swing under, arms open to catch the air over the surface.
SKIM_FLARE = {
    "hips": [4, -6, 2], "chest": [8, 12, -4], "head": [12, -4, 2],
    "left_arm": [40, 12, -56], "left_forearm": [-20, 4, -8],
    "right_arm": [44, -12, 52], "right_forearm": [-20, -4, 8],
    "left_thigh": [-46, 8, -8], "left_shin": [58, 0, 0],
    "right_thigh": [-20, -6, 6], "right_shin": [34, 0, 0],
}

# A deliberate dive: streamlined, both arms locked overhead together, legs straight and together.
DIVE_STREAM = {
    "hips": [0, 0, 0], "chest": [-4, 0, 0], "head": [-10, 0, 0],
    "left_arm": [-178, 4, -6], "left_forearm": [-4, 0, 0],
    "right_arm": [-178, -4, 6], "right_forearm": [-4, 0, 0],
    "left_thigh": [0, 0, -2], "left_shin": [4, 0, 0],
    "right_thigh": [0, 0, 2], "right_shin": [4, 0, 0],
}
DIVE_TUCK = blend(DIVE, {"chest": [-18, 0, 0], "head": [-6, 0, 0], "left_arm": [-120, 10, -20],
                         "right_arm": [-120, -10, 20], "left_thigh": [-20, 0, -4], "right_thigh": [-20, 0, 4]}, 1.0)

# Bursting out of the water: compressed, then arms drive up and out, legs kick through.
BREACH_COIL = {
    "hips": [10, 0, 0], "chest": [12, 0, 0], "head": [14, 0, 0],
    "left_arm": [40, 10, -30], "left_forearm": [-60, 0, -6],
    "right_arm": [40, -10, 30], "right_forearm": [-60, 0, 6],
    "left_thigh": [-70, 6, -6], "left_shin": [90, 0, 0],
    "right_thigh": [-70, -6, 6], "right_shin": [90, 0, 0],
}
BREACH_DRIVE = {
    "hips": [-4, 0, 0], "chest": [-8, 0, 0], "head": [-14, 0, 0],
    "left_arm": [-165, 18, -24], "left_forearm": [-10, 0, -4],
    "right_arm": [-150, -16, 30], "right_forearm": [-14, 0, 4],
    "left_thigh": [6, 2, -3], "left_shin": [12, 0, 0],
    "right_thigh": [-14, -2, 3], "right_shin": [30, 0, 0],
}

CLIPS = {
    "afterimage_skim_fast": kf({0: SKIM_FAST, 0.45: breathe(SKIM_FAST, -2.5), 0.9: SKIM_FAST}),
    "afterimage_skim_carve_left": kf({0: SKIM_CARVE_LEFT, 0.7: breathe(SKIM_CARVE_LEFT, 3), 1.4: SKIM_CARVE_LEFT}),
    "afterimage_skim_carve_right": kf(mirror({0: SKIM_CARVE_LEFT, 0.7: breathe(SKIM_CARVE_LEFT, 3), 1.4: SKIM_CARVE_LEFT})),
    "afterimage_skim_trail": kf({0: SKIM_TRAIL,
                                 1.1: blend(SKIM_TRAIL, {"left_arm": [16, 2, -55], "head": [8, 12, -4]}, 1.0),
                                 2.2: SKIM_TRAIL}),
    "afterimage_skim_trail_mirror": kf(mirror({0: SKIM_TRAIL,
                                               1.1: blend(SKIM_TRAIL, {"left_arm": [16, 2, -55], "head": [8, 12, -4]}, 1.0),
                                               2.2: SKIM_TRAIL})),
    "afterimage_skim_pullup": kf({0: SKIM, 0.22: PULLUP_DRIVE, 0.5: blend(PULLUP_DRIVE, PULLOUT_END, 0.6), 0.8: PULLOUT_END},
                                 loop="hold_on_last_frame"),
    "afterimage_skim_entry": kf({0: DIVE, 0.25: SKIM_FLARE, 0.6: SKIM}, loop=False),
    "water_dive": kf({0: DIVE_TUCK, 0.18: DIVE_STREAM, 0.6: DIVE_STREAM}, loop="hold_on_last_frame"),
    "water_breach": kf({0: BREACH_COIL, 0.16: BREACH_DRIVE, 0.55: blend(BREACH_DRIVE, PULLOUT_END, 0.5), 0.9: PULLOUT_END},
                       loop=False),
}


def main():
    data = json.loads(ANIM.read_text(encoding="utf-8"))
    animations = data["animations"]
    for name, clip in CLIPS.items():
        animations[name] = clip
    ANIM.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {len(CLIPS)} water clips; {len(animations)} clips in total")


if __name__ == "__main__":
    main()
