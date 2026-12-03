package com.axther.heros.core.client.flight;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/** What the terrain around a flier allows, for choosing a silhouette that fits it. Fluids never count as solid. */
final class FlightSpace {
    /** How far the box is pushed to probe a side: wider than the gap a 1-block bore leaves around the flight hitbox. */
    private static final double PROBE = 0.4;

    private FlightSpace() {}

    /** Solid overhead and on both sides along one axis: a bore barely wider than the body. */
    static boolean tight(Player p) {
        AABB box = p.getBoundingBox();
        if (free(p, box.move(0, PROBE, 0))) return false;
        boolean x = !free(p, box.move(PROBE, 0, 0)) && !free(p, box.move(-PROBE, 0, 0));
        boolean z = !free(p, box.move(0, 0, PROBE)) && !free(p, box.move(0, 0, -PROBE));
        return x || z;
    }

    /** Solid ground lies within {@code height} blocks below the flier. */
    static boolean groundWithin(Player p, double height) {
        AABB box = p.getBoundingBox();
        return !free(p, new AABB(box.minX, box.minY - height, box.minZ, box.maxX, box.minY, box.maxZ));
    }

    private static boolean free(Player p, AABB box) {
        return p.level().noCollision(p, box);
    }
}
