"""Copies generated clips from the runtime GeckoLib animation file into the editable Blockbench rig.

The runtime file is authoritative for clips the generators write (water_clips.py, variety_clips.py); this keeps
hero_flight.bbmodel holding every clip so the rig stays the one place to edit them by hand. Hand-made clips that exist
only in the bbmodel are left alone. Blockbench stores rotation as (-x, -y, z) and position as (-x, y, z) of the
GeckoLib JSON.

Usage: python art/flight/sync_bbmodel.py
"""
import json
import pathlib
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANIM = ROOT / "src/main/resources/assets/axthers_heros/animations/hero_flight.animation.json"
BBMODEL = ROOT / "art/flight/hero_flight.bbmodel"
LOOP = {True: "loop", "hold_on_last_frame": "hold", False: "once", None: "once"}
SIGN = {"rotation": (-1, -1, 1), "position": (-1, 1, 1)}


def uid(*parts):
    """Stable ids, so rerunning the sync produces no diff."""
    return str(uuid.uuid5(uuid.NAMESPACE_URL, "axthers_heros/" + "/".join(parts)))


def bones(model):
    return {group["name"]: group["uuid"] for group in model.get("groups", [])}


def number(v):
    f = float(v)
    return f"{f:g}"


def keyframes(clip_name, bone, channel, keys):
    sign = SIGN[channel]
    if isinstance(keys, list):
        keys = {"0": keys}
    out = []
    for t, value in sorted(keys.items(), key=lambda kv: float(kv[0])):
        lerp = "linear"
        if isinstance(value, dict):
            lerp = value.get("lerp_mode", "linear")
            value = value.get("post", value.get("vector"))
        point = {axis: number(sign[i] * float(value[i])) for i, axis in enumerate("xyz")}
        out.append({"uuid": uid(clip_name, bone, channel, t), "channel": channel, "time": float(t), "data_points": [point],
                    "interpolation": lerp, "color": -1})
    return out


def convert(name, clip, bone_ids):
    animators = {}
    for bone, channels in clip["bones"].items():
        if bone not in bone_ids:
            raise SystemExit(f"{name}: bone {bone} is not in the rig")
        frames = []
        for channel, keys in channels.items():
            if channel in SIGN:
                frames += keyframes(name, bone, channel, keys)
        animators[bone_ids[bone]] = {"name": bone, "type": "bone", "keyframes": frames}
    return {"uuid": uid(name), "name": name, "loop": LOOP.get(clip.get("loop"), "once"), "override": False,
            "length": clip["animation_length"], "snapping": 40, "selected": False, "anim_time_update": "",
            "blend_weight": "", "start_delay": "", "loop_delay": "", "animators": animators}


def main():
    runtime = json.loads(ANIM.read_text(encoding="utf-8"))["animations"]
    model = json.loads(BBMODEL.read_text(encoding="utf-8"))
    ids = bones(model)
    existing = {a["name"]: i for i, a in enumerate(model["animations"])}
    added = 0
    for name, clip in runtime.items():
        if name in existing:
            continue
        model["animations"].append(convert(name, clip, ids))
        added += 1
    BBMODEL.write_text(json.dumps(model, indent="\t") + "\n", encoding="utf-8")
    print(f"added {added}; the rig now holds {len(model['animations'])} clips (runtime file: {len(runtime)})")


if __name__ == "__main__":
    main()
