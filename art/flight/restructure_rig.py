"""Gives the flight rig a neck and two shoulder (clavicle) bones, in both the runtime geometry and the editable
Blockbench source.

The new bones sit between the torso and the head and between the torso and each upper arm. Their rest pose is
identity, so every existing clip still plays exactly as authored; the renderer drives them procedurally: the neck takes
a share of the head's look, and each shoulder lifts with the arm's elevation (the arm gives the same angle back, so its
direction is unchanged and only the joint rises), leads into a carve and is pressed back by the wind at speed.

Pivots, in the GeckoLib JSON's coordinates (Blockbench stores origin x negated):
  neck            (0, 23, 0)   one pixel inside the torso's top, so a nod moves the head's base a little, like a neck
  right_shoulder  (-2, 23, 0)  near the spine, three pixels in from the arm's own pivot at (-5, 22, 0)
  left_shoulder   (2, 23, 0)

Rerunning is harmless: bones already present are left alone.

Usage: python art/flight/restructure_rig.py
"""
import json
import pathlib
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[2]
GEO = ROOT / "src/main/resources/assets/axthers_heros/geo/hero_flight.geo.json"
BBMODEL = ROOT / "art/flight/hero_flight.bbmodel"

# new bone -> (parent, pivot, children it adopts)
NEW = {
    "neck": ("torso", [0, 23, 0], ["head"]),
    "right_shoulder": ("torso", [-2, 23, 0], ["right_arm"]),
    "left_shoulder": ("torso", [2, 23, 0], ["left_arm"]),
}


def uid(name):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, "axthers_heros/rig/" + name))


def geometry():
    data = json.loads(GEO.read_text(encoding="utf-8"))
    bones = data["minecraft:geometry"][0]["bones"]
    names = [b["name"] for b in bones]
    added = 0
    for name, (parent, pivot, adopted) in NEW.items():
        if name in names:
            continue
        index = names.index(parent) + 1
        bones.insert(index, {"name": name, "parent": parent, "pivot": pivot})
        names.insert(index, name)
        for bone in bones:
            if bone["name"] in adopted:
                bone["parent"] = name
        added += 1
    GEO.write_text(json.dumps(data, indent=1) + "\n", encoding="utf-8", newline="\n")
    return added


def blockbench():
    model = json.loads(BBMODEL.read_text(encoding="utf-8"))
    groups = model["groups"]
    by_name = {g["name"]: g for g in groups}
    by_uuid = {g["uuid"]: g for g in groups}
    template = by_name["torso"]
    added = 0

    def find(nodes, target):
        for node in nodes:
            if not isinstance(node, dict):
                continue
            if node["uuid"] == target:
                return node
            hit = find(node.get("children", []), target)
            if hit:
                return hit
        return None

    for name, (parent, pivot, adopted) in NEW.items():
        if name in by_name:
            continue
        group = dict(template)
        group.update({"uuid": uid(name), "name": name, "origin": [-pivot[0], pivot[1], pivot[2]], "rotation": [0, 0, 0]})
        groups.append(group)
        by_uuid[group["uuid"]] = group
        parent_node = find(model["outliner"], by_name[parent]["uuid"])
        node = {"uuid": group["uuid"], "isOpen": True, "children": []}
        kids = parent_node["children"]
        first = None
        for i, child in enumerate(list(kids)):
            if isinstance(child, dict) and by_uuid[child["uuid"]]["name"] in adopted:
                first = i if first is None else first
                node["children"].append(child)
        parent_node["children"] = [c for c in kids if not (isinstance(c, dict) and c in node["children"])]
        parent_node["children"].insert(first if first is not None else len(parent_node["children"]), node)
        added += 1
    BBMODEL.write_text(json.dumps(model, indent="\t") + "\n", encoding="utf-8", newline="\n")
    return added


if __name__ == "__main__":
    print(f"geometry: {geometry()} bones added; blockbench source: {blockbench()} bones added")
