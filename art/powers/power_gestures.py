"""Authors the powers' casting gestures into the GeckoLib animation file (idempotent: rerun after edits).

One-shot upper-body beats played over whatever the flight pose is (the "gesture" controller only touches the bones it
keys), so steering, the camera and the legs are untouched. Each power that reads from a distance gets its own hand:

  cast_grip   Telekinesis: a guiding hand reaching out and closing, then held a moment
  cast_flick  Ember: a quick finger flick from the shoulder
  cast_sweep  Frost: an open palm swept across the front
  cast_cut    Crimson Rift: two fingers cutting down a diagonal
  cast_level  Horizon Cleave: a palm held level and pushed out flat
  cast_raise  Zenith: one arm raised overhead, bearing weight
  cast_draw   Singularity: both elbows drawing in toward the chest
  cast_turn   Rewind: an open hand turned counter to the wrist, like a clock hand

Every clip has a left-leading twin (name + "_mirror") for a left-handed flier. Same conventions as the flight clips
(degrees on the rig's real bones; an arm at x = -90 points straight ahead, x = -180 straight up).

Usage: python art/powers/power_gestures.py
"""
import json
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "flight"))
from water_clips import ANIM, kf, mirror  # noqa: E402

REST = {"right_arm": [0, 0, 0], "right_forearm": [0, 0, 0], "left_arm": [0, 0, 0], "left_forearm": [0, 0, 0], "torso": [0, 0, 0], "head": [0, 0, 0]}


def pose(**bones):
    out = {k: list(v) for k, v in REST.items()}
    for k, v in bones.items():
        out[k] = list(v)
    return out


GESTURES = {
    "cast_grip": ({
        0.0: pose(),
        0.12: pose(right_arm=[-78, 6, 10], right_forearm=[-8, 0, 0], torso=[2, -6, 0]),
        0.22: pose(right_arm=[-86, 4, 6], right_forearm=[-26, 0, 0], torso=[3, -8, 0]),
        0.6: pose(right_arm=[-84, 4, 6], right_forearm=[-22, 0, 0], torso=[3, -7, 0]),
        0.8: pose(),
    }, 0.8),
    "cast_flick": ({
        0.0: pose(),
        0.06: pose(right_arm=[-40, 0, 16], right_forearm=[-70, 0, 0], torso=[0, 6, 0]),
        0.12: pose(right_arm=[-96, 0, 4], right_forearm=[-2, 0, 0], torso=[2, -10, 0]),
        0.24: pose(right_arm=[-88, 0, 4], right_forearm=[-6, 0, 0], torso=[1, -6, 0]),
        0.4: pose(),
    }, 0.4),
    "cast_sweep": ({
        0.0: pose(),
        0.1: pose(right_arm=[-80, 40, 30], right_forearm=[-6, 0, 0], torso=[0, 18, 0]),
        0.3: pose(right_arm=[-84, -36, -10], right_forearm=[-4, 0, 0], torso=[2, -20, 0]),
        0.45: pose(right_arm=[-80, -40, -14], right_forearm=[-4, 0, 0], torso=[2, -18, 0]),
        0.65: pose(),
    }, 0.65),
    "cast_cut": ({
        0.0: pose(),
        0.14: pose(right_arm=[-160, -20, 30], right_forearm=[-10, 0, 0], torso=[-4, 14, 0], head=[-8, 6, 0]),
        0.24: pose(right_arm=[-40, 10, -30], right_forearm=[-4, 0, 0], torso=[6, -18, 4], head=[6, -6, 0]),
        0.42: pose(right_arm=[-34, 12, -32], right_forearm=[-4, 0, 0], torso=[6, -16, 4]),
        0.6: pose(),
    }, 0.6),
    "cast_level": ({
        0.0: pose(),
        0.12: pose(right_arm=[-90, 30, 0], right_forearm=[0, 0, 0], torso=[0, 14, 0]),
        0.3: pose(right_arm=[-92, -24, 0], right_forearm=[0, 0, 0], torso=[0, -18, 0]),
        0.5: pose(right_arm=[-92, -28, 0], right_forearm=[0, 0, 0], torso=[0, -18, 0]),
        0.7: pose(),
    }, 0.7),
    "cast_raise": ({
        0.0: pose(),
        0.2: pose(right_arm=[-172, 0, 6], right_forearm=[-4, 0, 0], left_arm=[-10, 0, -20], torso=[-6, 0, 0], head=[-18, 0, 0]),
        0.9: pose(right_arm=[-174, 0, 4], right_forearm=[-6, 0, 0], left_arm=[-12, 0, -22], torso=[-4, 0, 2], head=[-20, 0, 0]),
        1.2: pose(),
    }, 1.2),
    "cast_draw": ({
        0.0: pose(),
        0.12: pose(right_arm=[-84, -20, 24], left_arm=[-84, 20, -24], right_forearm=[-10, 0, 0], left_forearm=[-10, 0, 0]),
        0.4: pose(right_arm=[-50, 30, 8], left_arm=[-50, -30, -8], right_forearm=[-80, 0, 0], left_forearm=[-80, 0, 0], torso=[8, 0, 0]),
        0.7: pose(right_arm=[-46, 34, 6], left_arm=[-46, -34, -6], right_forearm=[-86, 0, 0], left_forearm=[-86, 0, 0], torso=[8, 0, 0]),
        0.9: pose(),
    }, 0.9),
    "cast_turn": ({
        0.0: pose(),
        0.14: pose(right_arm=[-82, 0, 4], right_forearm=[-4, 0, 30]),
        0.5: pose(right_arm=[-82, 0, 4], right_forearm=[-4, 0, -60]),
        0.7: pose(right_arm=[-80, 0, 4], right_forearm=[-4, 0, -66]),
        0.9: pose(),
    }, 0.9),
}


def main():
    data = json.loads(ANIM.read_text(encoding="utf-8"))
    anims = data["animations"]
    for name, (keys, length) in GESTURES.items():
        anims[name] = kf(keys, loop=False, length=length)
        anims[name + "_mirror"] = kf(mirror(keys), loop=False, length=length)
        anims[name].pop("loop", None)
        anims[name + "_mirror"].pop("loop", None)
    ANIM.write_text(json.dumps(data, indent=2), encoding="utf-8")
    print("wrote", len(GESTURES) * 2, "gesture clips to", ANIM)


if __name__ == "__main__":
    main()
