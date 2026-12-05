package com.axther.heros.core.power;

import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The shape each shaped power hits, worked out identically on the server (who is struck, what is carved) and on every
 * client (what is drawn), from the cast's own numbers: its target, aim, seed and charge. Nothing here reads the world,
 * so the two sides always agree, and a fixture can rotate the aim and watch the footprint turn with it.
 *
 * <p>The shared outer-bound sphere a spell uses to collect candidates is only a cheap first pass; these are the final
 * tests.
 */
public final class ImpactShapes {
    private ImpactShapes() {}

    /** The horizontal part of an aim, or a seeded heading when the aim is (nearly) straight up or down. */
    public static Vec3 heading(Vec3 aim, int seed) {
        Vec3 h = new Vec3(aim.x, 0, aim.z);
        if (h.lengthSqr() < 1e-4) {
            double a = (seed & 1023) / 1024.0 * Math.PI * 2;
            return new Vec3(Math.cos(a), 0, Math.sin(a));
        }
        return h.normalize();
    }

    // ------------------------------------------------------------------ Crimson Rift: one oblique plane

    /**
     * A planar cut: a slab {@code 2 * halfThick} thick through {@code center}, running {@code halfLength} each way along
     * {@code along} (the aim's heading) and from {@code below} under the ground to {@code above} over it along {@code up}
     * (vertical tilted sideways by the seeded slant). A wall across the aim is cut on a slant; the floor is cut in a
     * straight line down the aim; both are the same plane.
     */
    public record Seam(Vec3 center, Vec3 along, Vec3 up, Vec3 normal, double halfLength, double below, double above, double halfThick) {
        /** The cut a Crimson Rift makes for this cast. */
        public static Seam rift(Vec3 target, Vec3 aim, int seed, float scale) {
            Vec3 along = heading(aim, seed);
            // slanted 28..40 degrees off vertical, to a side the seed picks
            double slant = Math.toRadians(28 + ((seed >>> 4) & 15) * 0.8) * (((seed >>> 9) & 1) == 0 ? 1 : -1);
            Vec3 side = along.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 up = new Vec3(0, 1, 0).scale(Math.cos(slant)).add(side.scale(Math.sin(slant))).normalize();
            Vec3 normal = along.cross(up).normalize();
            float k = (float) Math.sqrt(Math.max(1f, scale));
            double half = Math.min(Blast.MAX_CRATER / 2.0, 13.0 * k);
            return new Seam(target, along, up, normal, half, 4.0 + k, 9.0 * k, 0.7);
        }

        /** Signed distance from the plane (which face a point is on). */
        public double side(Vec3 p) {
            return p.subtract(center).dot(normal);
        }

        public double alongOf(Vec3 p) {
            return p.subtract(center).dot(along);
        }

        public double upOf(Vec3 p) {
            return p.subtract(center).dot(up);
        }

        /** Whether a point lies in the slab, padded by {@code pad} across it. */
        public boolean inside(Vec3 p, double pad) {
            double u = upOf(p);
            return Math.abs(side(p)) <= halfThick + pad && Math.abs(alongOf(p)) <= halfLength && u >= -below && u <= above;
        }

        /** Whether an entity's box reaches into the slab (its half width counts across the plane). */
        public boolean hits(AABB box, double pad) {
            Vec3 mid = box.getCenter();
            double reach = Math.abs(normal.x) * box.getXsize() / 2 + Math.abs(normal.y) * box.getYsize() / 2 + Math.abs(normal.z) * box.getZsize() / 2;
            double u = upOf(mid), a = alongOf(mid);
            return Math.abs(side(mid)) <= halfThick + reach + pad && Math.abs(a) <= halfLength + 1 && u >= -below - 1 && u <= above + box.getYsize();
        }

        /** The farthest any point of the cut lies from its centre (what the terrain caps are checked against). */
        public double reach() {
            return Math.sqrt(halfLength * halfLength + Math.max(above, below) * Math.max(above, below));
        }

        /** A point of the plane, {@code a} along it and {@code u} up it. */
        public Vec3 at(double a, double u) {
            return center.add(along.scale(a)).add(up.scale(u));
        }
    }

    // ------------------------------------------------------------------ Frost: the real cone

    /** Frost's cone: from {@code origin} along {@code aim}, within {@code halfAngle} radians, out to {@code range}. */
    public record Cone(Vec3 origin, Vec3 aim, double halfAngle, double range) {
        public static Cone frost(Vec3 origin, Vec3 aim, double range) {
            return new Cone(origin, aim.normalize(), Math.toRadians(38), range);
        }

        public boolean inside(Vec3 p) {
            Vec3 to = p.subtract(origin);
            double len = to.length();
            if (len > range) return false;
            if (len < 1e-3) return true;
            return to.scale(1 / len).dot(aim) >= Math.cos(halfAngle);
        }
    }

    // ------------------------------------------------------------------ Horizon Cleave: a level wafer

    /** The cleave's plane: a horizontal ring front at {@code height}, cutting what spans it between radii. */
    public record Wafer(Vec3 center, double height, double halfThick) {
        public static Wafer cleave(Vec3 center) {
            return new Wafer(center, center.y, 1.0);
        }

        /** Whether an entity's box spans the cut's height. */
        public boolean spans(AABB box) {
            return box.minY - halfThick <= height && box.maxY + halfThick >= height;
        }

        public double radiusOf(Vec3 p) {
            return Math.hypot(p.x - center.x, p.z - center.z);
        }
    }

    // ------------------------------------------------------------------ Black Sun: the ground annulus

    /** Black Sun's falling rim: a ring on the ground between {@code inner} and {@code outer} round {@code center}. */
    public record Annulus(Vec3 center, double inner, double outer) {
        public static Annulus blackSun(Vec3 ground, float scale) {
            float k = (float) Math.sqrt(Math.max(1f, scale));
            return new Annulus(ground, 8.0 * k, 12.5 * k);
        }

        public boolean inside(Vec3 p) {
            double h = Math.hypot(p.x - center.x, p.z - center.z);
            return h >= inner && h <= outer;
        }
    }

    // ------------------------------------------------------------------ shared seeded shapes

    /**
     * Starfall's broken crown: how high the ground is thrown at heading {@code angle} (radians), from a few seeded
     * lobes, never round. 0.35..1.6.
     */
    public static double crown(int seed, double angle) {
        RandomSource r = RandomSource.create(seed * 2654435761L);
        double v = 0.9;
        for (int k = 1; k <= 4; k++) v += (r.nextDouble() - 0.5) * 0.8 / k * Math.cos(k * angle + r.nextDouble() * Math.PI * 2);
        return Mth.clamp(v, 0.35, 1.6);
    }
}
