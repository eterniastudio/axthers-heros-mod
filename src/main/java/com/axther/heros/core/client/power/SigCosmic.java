package com.axther.heros.core.client.power;

import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.power.PowerPost.Kind;
import com.axther.heros.core.client.power.SpellFx.Cast;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.PowerSounds;
import com.axther.heros.core.power.ServerSpell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import static com.axther.heros.core.client.power.SpellFx.count;
import static com.axther.heros.core.client.power.SpellFx.dust;
import static com.axther.heros.core.client.power.SpellFx.particle;
import static com.axther.heros.core.client.power.SpellFx.play;
import static com.axther.heros.core.client.power.SpellFx.ramp;
import static com.axther.heros.core.client.power.SpellFx.shake;
import static com.axther.heros.core.client.power.SpellFx.smooth;
import static com.axther.heros.core.client.power.SpellFx.window;

/**
 * The four that move the sky and the ground, made unrelated in silhouette: Black Sun (height, a horizon rim, a vertical
 * pull and an outward release), Singularity (a compact point near the ground that swallows the scene and goes silent),
 * Starfall (mass: a dark rock, a pit and a broken crown) and Zenith (breadth: a second sunrise along the horizon).
 */
final class SigCosmic {
    private SigCosmic() {}

    private static final int CRIMSON = 0xFF2A6A, VIOLET = 0xA24BFF, EMBERGOLD = 0xFFB040, SUNGOLD = 0xFFC233;

    private static Vec3 cam() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    // ================================================================== Black Sun

    static void blackSunTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        Vec3 orb = t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0);
        RandomSource r = level.random;
        if (c.once(0)) play(level, orb, PowerSounds.BLACK_SUN_CHOIR.get(), 3f, 1f);
        if (a >= 30 && a < ServerSpell.SUN_COLLAPSE) {
            if (a % 20 == 0) play(level, orb, SoundEvents.WARDEN_HEARTBEAT, 2.5f, 0.5f);
            if (a % 3 == 0) SpellFx.shards(level, c, ShardField.Mode.PULL, t, 11, 1, 0, orb, 60);
            // dust and strips of fog stand up off the ground, straight up toward the anchor
            for (int i = 0; i < count(6); i++) {
                double ang = r.nextDouble() * Math.PI * 2, d = 3 + r.nextDouble() * 19;
                Vec3 p = t.add(Math.cos(ang) * d, 0.2, Math.sin(ang) * d);
                particle(level, i % 2 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : dust(0x3A1020, 1.6f), p, new Vec3(0, 0.18 + r.nextDouble() * 0.12, 0));
            }
        }
        if (a >= ServerSpell.SUN_COLLAPSE && c.once(2)) {
            play(level, orb, SoundEvents.WARDEN_SONIC_BOOM, 2.5f, 0.5f);
            SpellFx.impactFrame(orb, 1.0f, CRIMSON, 4);
            SpellFx.blast(level, c, t, Blast.BLACK_SUN);
        }
        if (a >= ServerSpell.SUN_RING && c.once(3)) {
            play(level, t, SoundEvents.RESPAWN_ANCHOR_DEPLETE.value(), 3f, 0.5f);
            ImpactShapes.Annulus ring = ImpactShapes.Annulus.blackSun(t, c.msg.scale());
            shake(t, 0.5f, 12, 60);
            for (int i = 0; i < count(90); i++) {
                double ang = r.nextDouble() * Math.PI * 2, d = Mth.lerp(r.nextDouble(), ring.inner(), ring.outer());
                particle(level, i % 3 == 0 ? ParticleTypes.LARGE_SMOKE : dust(0x2A0A14, 2f), t.add(Math.cos(ang) * d, 0.3, Math.sin(ang) * d),
                        new Vec3(Math.cos(ang) * 0.1, 0.05 + r.nextDouble() * 0.1, Math.sin(ang) * 0.1));
            }
        }
    }

    static void blackSunFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        Vec3 orb = t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0);
        PowerPost.domain(2, window(a, 0, 30, 116, 132) * SpellFx.near(t, 64));
        float grow = smooth(ramp(a, 8, 32));
        float collapse = ramp(a, ServerSpell.SUN_COLLAPSE - 6, ServerSpell.SUN_COLLAPSE);
        float radius = (0.3f + 5.4f * grow + 0.4f * Mth.sin(a * 0.3f)) * (1 - collapse * 0.85f);
        float amt = ramp(a, 6, 14) * (1 - ramp(a, ServerSpell.SUN_COLLAPSE, ServerSpell.SUN_COLLAPSE + 4));
        PowerPost.add(Kind.HOLE, orb, radius, amt, 0.9f, 0.4f, CRIMSON, 1.1f * ramp(a, 30, 60));
        if (a >= ServerSpell.SUN_COLLAPSE) PowerPost.whiteout(0xFFFFFF, 0.25f * (1 - ramp(a, 110, 114)) * SpellFx.near(orb, 48));
    }

    /**
     * A thin crimson rim along the horizon; shadow ribbons standing up off the ground toward the anchor; the corona
     * turning edge-on; at the collapse its rim falling to the ground as a dark ring, then a narrow band of light sweeping
     * out along the ground with the real front; a shallow ring scar with a quiet middle. Totality (overcharged): several
     * broken corona arcs at different tilts swing into one disk.
     */
    static void blackSunMarks(Cast c, float a) {
        Vec3 t = c.target();
        Vec3 orb = t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0);
        float scale = c.msg.scale();
        ImpactShapes.Annulus ring = ImpactShapes.Annulus.blackSun(t, scale);
        float rim = window(a, 10, 40, ServerSpell.SUN_COLLAPSE, 130);
        if (rim > 0) {
            float horizon = (float) Math.max(90, cam().distanceTo(t) + 60);
            WorldMarks.groundRing(true, t.add(0, 0.6, 0), horizon - 0.9f, horizon, WorldMarks.argb(0.6f * rim, CRIMSON), WorldMarks.argb(0.25f * rim, CRIMSON));
        }
        RandomSource r = RandomSource.create(c.msg.seed());
        float lift = window(a, 26, 40, ServerSpell.SUN_COLLAPSE - 2, ServerSpell.SUN_COLLAPSE + 2);
        if (lift > 0) {
            for (int i = 0; i < 18; i++) {
                double ang = r.nextDouble() * Math.PI * 2, d = 4 + r.nextDouble() * 17;
                Vec3 g = t.add(Math.cos(ang) * d, 0.05, Math.sin(ang) * d);
                float h = (float) ((2 + r.nextDouble() * 6) * ramp(a, 26 + i, 50 + i));
                Vec3 top = g.add(orb.subtract(g).normalize().scale(h)).add(0, h * 0.5, 0);
                WorldMarks.line(false, g, top, 0.22f, WorldMarks.argb(0.55f * lift, 0x0A0306), WorldMarks.argb(0, 0x0A0306));
                WorldMarks.line(true, g, top, 0.05f, WorldMarks.argb(0.25f * lift, CRIMSON), WorldMarks.argb(0, CRIMSON));
            }
        }
        // the corona: facing the eye at first, it turns edge-on before the collapse
        float grow = smooth(ramp(a, 8, 32));
        float cor = window(a, 10, 20, ServerSpell.SUN_COLLAPSE - 2, ServerSpell.SUN_COLLAPSE + 1);
        if (cor > 0) {
            Vec3 toEye = cam().subtract(orb).normalize();
            float edge = smooth(ramp(a, 88, ServerSpell.SUN_COLLAPSE - 2));
            Vec3 n = toEye.scale(1 - edge).add(new Vec3(0, 1, 0).scale(edge)).normalize();
            Vec3[] uv = WorldMarks.basis(n);
            float rc = 6.2f * grow * (float) Math.sqrt(scale);
            WorldMarks.ring(true, orb, uv[0], uv[1], rc * 0.92f, rc, 0, Math.PI * 2, WorldMarks.argb(0.8f * cor, CRIMSON), WorldMarks.argb(0.2f * cor, 0xFF6090));
            if (scale > 1.4f) {
                // Totality: broken arcs at their own tilts, swinging into the one disk
                for (int k = 0; k < 4; k++) {
                    double tilt = (k - 1.5) * 0.5 * (1 - edge);
                    Vec3 nk = n.add(uv[0].scale(Math.sin(tilt))).normalize();
                    Vec3[] uvk = WorldMarks.basis(nk);
                    double a0 = k * 1.4 + a * 0.02;
                    WorldMarks.ring(true, orb, uvk[0], uvk[1], rc * (1.05f + 0.08f * k), rc * (1.1f + 0.08f * k), a0, a0 + 2.2,
                            WorldMarks.argb(0.55f * cor, 0xFF4070), WorldMarks.argb(0.1f * cor, 0xFF4070));
                }
            }
        }
        // the rim falls, a dark ring dropping to the ground
        float fall = ramp(a, ServerSpell.SUN_COLLAPSE, ServerSpell.SUN_RING);
        if (a >= ServerSpell.SUN_COLLAPSE && a < ServerSpell.SUN_RING + 4) {
            double y = Mth.lerp(fall * fall, orb.y, t.y + 0.1);
            float rr = Mth.lerp(fall, 6.2f * (float) Math.sqrt(scale), (float) ring.outer());
            WorldMarks.groundRing(false, new Vec3(t.x, y, t.z), rr * 0.82f, rr, WorldMarks.argb(0.85f, 0x050204), WorldMarks.argb(0.6f, 0x120408));
            WorldMarks.groundRing(true, new Vec3(t.x, y, t.z), rr * 0.99f, rr * 1.02f, WorldMarks.argb(0.7f, CRIMSON), WorldMarks.argb(0.2f, CRIMSON));
        }
        // the band of light sweeping out with the front
        if (a >= ServerSpell.SUN_COLLAPSE) {
            Blast spec = Blast.BLACK_SUN.scaled(scale);
            float front = (a - ServerSpell.SUN_COLLAPSE) * (float) Blast.WAVE_SPEED;
            if (front < spec.wave) {
                float k = 1 - front / spec.wave;
                WorldMarks.groundRing(true, t.add(0, 0.25, 0), front * 0.97f, front, WorldMarks.argb(0.9f * k, 0xFFE8F0), WorldMarks.argb(0.3f * k, CRIMSON));
            }
        }
        // the scar: a dark ring, the middle quiet
        float scar = window(a, ServerSpell.SUN_RING, ServerSpell.SUN_RING + 2, ServerSpell.SUN_RING + 60, ServerSpell.SUN_RING + 140);
        if (scar > 0) {
            WorldMarks.groundRing(false, t.add(0, 0.04, 0), (float) ring.inner(), (float) ring.outer(), WorldMarks.argb(0.45f * scar, 0x0A0406), WorldMarks.argb(0.45f * scar, 0x0A0406));
        }
    }

    // ================================================================== Singularity

    static void singularityTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        RandomSource r = level.random;
        if (c.once(0)) play(level, t, SoundEvents.ENDERMAN_TELEPORT, 1.2f, 0.5f);
        // the whistle narrows and rises for the whole pull, and is cut off at the implosion
        if (a >= 14 && c.once(1)) play(level, t, PowerSounds.SINGULARITY_WHISTLE.get(), 2.5f, 1f);
        if (a >= 15 && a < ServerSpell.SINGULARITY_IMPLODE) {
            if (a % 4 == 0) SpellFx.shards(level, c, ShardField.Mode.PULL, t, 9, 1, 0, t, 50);
            for (int i = 0; i < count(7); i++) {
                Vec3 p = t.add(SpellFx.rand(r, 9).multiply(1, 0.5, 1));
                Vec3 in = t.subtract(p);
                // sideways first: it orbits as it falls in
                particle(level, i % 2 == 0 ? ParticleTypes.REVERSE_PORTAL : dust(0xB45CFF, 1.3f), p,
                        in.normalize().scale(0.18).add(in.cross(new Vec3(0, 1, 0)).normalize().scale(0.45)));
            }
        }
        if (a >= ServerSpell.SINGULARITY_IMPLODE && c.once(2)) {
            // no boom: the loudest moment is the silence, and one dry click
            play(level, t, PowerSounds.SINGULARITY_CLICK.get(), 1.6f, 1f);
            SpellFx.impactFrame(t, 0.6f, 0xD8A8FF, 3);
            shake(t, 0.35f, 6, 24);
        }
    }

    static void singularityFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        float open = smooth(ramp(a, 0, 15));
        float implode = ramp(a, ServerSpell.SINGULARITY_IMPLODE - 5, ServerSpell.SINGULARITY_IMPLODE);
        float radius = (2.1f * open + 0.25f * Mth.sin(a * 0.5f) * open) * (1 - implode * 0.95f);
        float amt = open * (1 - ramp(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 2));
        PowerPost.add(Kind.HOLE, t, radius, amt, 0.8f, 1f, VIOLET, 0.35f + 0.25f * Mth.sin(time * 0.6f));
        // what is left: a clean refraction ripple, and the snapback's short shove
        float ripple = window(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 1, ServerSpell.SINGULARITY_IMPLODE + 6, ServerSpell.SINGULARITY_IMPLODE + 14);
        if (ripple > 0) PowerPost.add(Kind.SHELL, t, 1 + 7 * ramp(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 14), ripple * 0.7f, 0.6f, 0, 0xE8D8FF, 0);
    }

    /**
     * Curved filaments sliding round and in to the eye; at the tightest one pixel-bright point against an emptied
     * space; then a clean ripple. Event Knot (overcharged): three offset orbital loops braid, then vanish in reverse
     * order. With effects reduced, three curved lines drawn inward still carry it.
     */
    static void singularityMarks(Cast c, float a) {
        Vec3 t = c.target();
        float pull = window(a, 12, 20, ServerSpell.SINGULARITY_IMPLODE - 2, ServerSpell.SINGULARITY_IMPLODE);
        RandomSource r = RandomSource.create(c.msg.seed());
        if (pull > 0) {
            float tighten = ramp(a, 15, ServerSpell.SINGULARITY_IMPLODE);
            for (int f = 0; f < 10; f++) {
                double phase = r.nextDouble() * Math.PI * 2, tilt = (r.nextDouble() - 0.5) * 0.7;
                double reach = (8 + r.nextDouble() * 6) * (1 - 0.8 * tighten);
                Vec3 prev = null;
                for (int s = 0; s <= 14; s++) {
                    double k = s / 14.0;
                    double rad = reach * (1 - k) + 0.25;
                    double ang = phase + a * 0.12 * (1 + f * 0.05) + k * 2.6;
                    Vec3 p = t.add(Math.cos(ang) * rad, Math.sin(ang) * rad * tilt, Math.sin(ang) * rad);
                    if (prev != null) WorldMarks.line(true, prev, p, 0.04f + 0.04f * (float) k, WorldMarks.argb(pull * (0.25f + 0.55f * (float) k), f < 3 ? 0xE0C8FF : VIOLET));
                    prev = p;
                }
            }
        }
        if (c.msg.scale() > 1.4f) {
            // Event Knot: three loops braid round the eye, then go in reverse order
            for (int k = 0; k < 3; k++) {
                float in = ramp(a, 30 + k * 10, 45 + k * 10) * (1 - ramp(a, ServerSpell.SINGULARITY_IMPLODE - 4 - k * 3, ServerSpell.SINGULARITY_IMPLODE - 1 - k * 3));
                if (in <= 0) continue;
                double tilt = k * Math.PI / 3 + a * 0.03;
                Vec3 n = new Vec3(Math.cos(tilt), 0.6, Math.sin(tilt)).normalize();
                Vec3[] uv = WorldMarks.basis(n);
                float rr = 3.2f - 0.4f * k;
                WorldMarks.ring(true, t, uv[0], uv[1], rr * 0.94f, rr, 0, Math.PI * 2, WorldMarks.argb(0.7f * in, 0xE8D8FF), WorldMarks.argb(0.2f * in, VIOLET));
            }
        }
        // the point: one bright pixel in emptied space
        float point = window(a, ServerSpell.SINGULARITY_IMPLODE - 3, ServerSpell.SINGULARITY_IMPLODE - 1, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 2);
        if (point > 0) {
            Vec3 toEye = cam().subtract(t).normalize();
            Vec3[] uv = WorldMarks.basis(toEye);
            WorldMarks.ring(false, t, uv[0], uv[1], 0.08f, 1.6f, 0, Math.PI * 2, WorldMarks.argb(0.9f * point, 0x000000), WorldMarks.argb(0, 0x000000));
            WorldMarks.glow(t.subtract(uv[0].scale(0.04)), t.add(uv[0].scale(0.04)), 0.08f, 0xFFFFFF, point);
        }
        // the ground, fluted in toward a pinched middle (drawn whether or not the server carved it)
        float flutes = window(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 2, ServerSpell.SINGULARITY_IMPLODE + 40, ServerSpell.SINGULARITY_IMPLODE + 120);
        if (flutes > 0) {
            Vec3 g = SpellFx.groundUnder(t);
            RandomSource fr = RandomSource.create(c.msg.seed() * 31L + 7);
            int n = 6 + Math.floorMod(c.msg.seed(), 3);
            double phase = fr.nextDouble() * Math.PI * 2;
            float radius = (float) Math.min(14, 9 * Math.sqrt(c.msg.scale()));
            for (int k = 0; k < n; k++) {
                double ang = phase + k * Math.PI * 2 / n;
                Vec3 prev = null;
                for (double d = radius; d >= 1.2; d -= 1.2) {
                    double aa = ang + (radius - d) * 0.06;
                    Vec3 p = g.add(Math.cos(aa) * d, 0.05, Math.sin(aa) * d);
                    if (prev != null) WorldMarks.line(true, prev, p, 0.12f, WorldMarks.argb(0.45f * flutes * (float) (1 - d / radius + 0.2), VIOLET));
                    prev = p;
                }
            }
        }
    }

    // ================================================================== Starfall

    static Vec3 starfallRock(Cast c, float a) {
        Vec3 sky = c.target().add(0, ServerSpell.STARFALL_HEIGHT, 0);
        float k = ramp(a, ServerSpell.STARFALL_FALL, ServerSpell.STARFALL_IMPACT);
        return sky.lerp(c.target().add(0, 3, 0), k * k);
    }

    /** The crown's heavy chunks: launch speeds from the seeded lobes, so each peaks and lands at its own time. */
    private static double[][] crownChunks(Cast c) {
        RandomSource r = RandomSource.create(c.msg.seed() * 7L + 3);
        Blast spec = Blast.STARFALL.scaled(c.msg.scale());
        double[][] out = new double[10][];
        for (int i = 0; i < out.length; i++) {
            double ang = r.nextDouble() * Math.PI * 2;
            double lobe = ImpactShapes.crown(c.msg.seed(), ang);
            double vy = spec.launch * lobe * (0.9 + r.nextDouble() * 1.1);
            double vh = spec.launch * lobe * 0.55 * (0.55 + r.nextDouble() * 0.9);
            // gravity 0.06 a tick with 1.5% drag: about 2 vy / 0.06 ticks up and down
            double ticks = 2 * vy / 0.06;
            double dist = spec.crater * 0.6 + vh * ticks * 0.85;
            out[i] = new double[]{ang, vy, ticks, dist, lobe};
        }
        return out;
    }

    static void starfallTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        Vec3 sky = t.add(0, ServerSpell.STARFALL_HEIGHT, 0);
        RandomSource r = level.random;
        if (c.once(0)) {
            play(level, t, SoundEvents.BEACON_ACTIVATE, 2f, 0.6f);
            play(level, sky, SoundEvents.GRINDSTONE_USE, 1.5f, 0.5f);
        }
        if (a >= 20 && a < 70 && a % 2 == 0) SpellFx.shards(level, c, ShardField.Mode.PULL, t, 14, 2, 0, sky, 60);
        if (a >= 40 && a < 70 && a % 10 == 0) play(level, sky, SoundEvents.STONE_PLACE, 1.6f, 0.5f);
        if (a >= ServerSpell.STARFALL_FALL && c.once(1)) play(level, sky, PowerSounds.STARFALL_HOWL.get(), 4f, 1f);
        if (a >= ServerSpell.STARFALL_FALL && a < ServerSpell.STARFALL_IMPACT) {
            Vec3 rock = starfallRock(c, a);
            // only the leading face burns; the trailing side smokes cold
            for (int i = 0; i < count(8); i++) particle(level, ParticleTypes.FLAME, rock.add(SpellFx.rand(r, 3).multiply(1, 0.2, 1)).add(0, -3.2, 0), new Vec3(0, 0.5, 0));
            for (int i = 0; i < count(5); i++) particle(level, ParticleTypes.LARGE_SMOKE, rock.add(SpellFx.rand(r, 3)).add(0, 2.5, 0), new Vec3(0, 0.7, 0));
        }
        if (a >= ServerSpell.STARFALL_IMPACT && c.once(2)) {
            // a blunt blow, felt more than heard
            play(level, t, SoundEvents.GENERIC_EXPLODE.value(), 3f, 0.5f);
            play(level, t, SoundEvents.ANVIL_LAND, 2f, 0.45f);
            SpellFx.impact(level, t, 1.3f, 0xFF6A1A, 7);
            SpellFx.blast(level, c, t, Blast.STARFALL);
        }
        // the crown comes down a chunk at a time, each landing heard on its own
        if (a > ServerSpell.STARFALL_IMPACT) {
            double[][] chunks = crownChunks(c);
            for (int i = 0; i < chunks.length; i++) {
                double[] ch = chunks[i];
                if (a >= ServerSpell.STARFALL_IMPACT + ch[2] && c.once(100 + i)) {
                    Vec3 p = t.add(Math.cos(ch[0]) * ch[3], 0, Math.sin(ch[0]) * ch[3]);
                    play(level, p, i % 2 == 0 ? SoundEvents.BASALT_BREAK : SoundEvents.STONE_BREAK, 2f, 0.5f + (float) (ch[4] * 0.15));
                    for (int k = 0; k < count(10); k++) particle(level, ParticleTypes.POOF, p.add(SpellFx.rand(r, 0.8)), new Vec3(0, 0.08, 0));
                }
            }
        }
    }

    static void starfallFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        Vec3 sky = t.add(0, ServerSpell.STARFALL_HEIGHT, 0);
        PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 7, window(a, 0, 10, ServerSpell.STARFALL_FALL, ServerSpell.STARFALL_IMPACT), time * 0.4f, 2, 0xFF7A3A, 0);
        float hole = window(a, 18, 40, ServerSpell.STARFALL_FALL - 6, ServerSpell.STARFALL_FALL + 4);
        PowerPost.add(Kind.HOLE, sky, 1 + 3.2f * smooth(ramp(a, 18, 45)), hole, 0.35f, 0.3f, 0xFFE8C0, 0);
        float gather = smooth(ramp(a, 38, 72));
        // the dark mass stays in sight a moment as the ground gives way under it
        if (a < ServerSpell.STARFALL_IMPACT + 4) {
            Vec3 rock = a < ServerSpell.STARFALL_FALL ? sky : a < ServerSpell.STARFALL_IMPACT ? starfallRock(c, a)
                    : t.add(0, 3 - 1.5 * ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 4), 0);
            float heat = 0.45f * ramp(a, 70, ServerSpell.STARFALL_FALL) * (a < ServerSpell.STARFALL_IMPACT ? 1 : 0.3f);
            PowerPost.add(Kind.BOULDER, rock, 0.5f + 4.6f * gather, gather > 0.01f ? 1f : 0f, heat, 0, 0xFF6A1A, 0);
            if (heat > 0 && a < ServerSpell.STARFALL_IMPACT) PowerPost.light(rock.add(0, -3, 0), 0xFF8A3A, 0.5f + 3f * heat, 36f);
        }
    }

    /**
     * The leading face's burn and the cold trail above; on a full charge (Crownfall) bright fragments shearing off and
     * streaking through the ejecta (seen, never struck); the broken crown's outline on the ground.
     */
    static void starfallMarks(Cast c, float a) {
        Vec3 t = c.target();
        float scale = c.msg.scale();
        if (a >= ServerSpell.STARFALL_FALL && a < ServerSpell.STARFALL_IMPACT) {
            Vec3 rock = starfallRock(c, a);
            float r = 0.5f + 4.6f;
            WorldMarks.groundRing(true, rock.add(0, -r * 0.7, 0), r * 0.3f, r * 0.75f, WorldMarks.argb(0.7f, 0xFFE0A0), WorldMarks.argb(0.25f, 0xFF6A1A));
            WorldMarks.line(false, rock.add(0, r * 0.6, 0), rock.add(0, r * 0.6 + 14, 0), r * 1.1f, WorldMarks.argb(0.35f, 0x2A2420), WorldMarks.argb(0, 0x2A2420));
            if (scale > 1.4f && a > ServerSpell.STARFALL_FALL + 6) {
                RandomSource fr = RandomSource.create(c.msg.seed() * 13L);
                for (int i = 0; i < 4; i++) {
                    double ang = fr.nextDouble() * Math.PI * 2;
                    float k = ramp(a, ServerSpell.STARFALL_FALL + 6 + i * 3, ServerSpell.STARFALL_IMPACT + 4);
                    Vec3 dir = new Vec3(Math.cos(ang) * 0.6, -1, Math.sin(ang) * 0.6).normalize();
                    Vec3 from = rock.add(dir.scale(r));
                    WorldMarks.glow(from, from.add(dir.scale(6 + 22 * k)), 0.18f, 0xFFD080, 1 - k * 0.5f);
                }
            }
        }
        float crown = window(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 3, ServerSpell.STARFALL_IMPACT + 80, ServerSpell.STARFALL_IMPACT + 160);
        if (crown > 0) {
            Blast spec = Blast.STARFALL.scaled(scale);
            Vec3 prev = null;
            for (int s = 0; s <= 64; s++) {
                double ang = s * Math.PI * 2 / 64;
                double rr = spec.crater * (0.75 + 0.45 * ImpactShapes.crown(c.msg.seed(), ang));
                Vec3 p = t.add(Math.cos(ang) * rr, 0.08, Math.sin(ang) * rr);
                if (prev != null) WorldMarks.line(false, prev, p, 0.5f, WorldMarks.argb(0.4f * crown, 0x241A14));
                prev = p;
            }
        }
    }

    // ================================================================== Zenith

    static void zenithTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        Vec3 sun = ServerSpell.zenithSun(c.msg.origin(), t, a);
        float radius = ServerSpell.zenithRadius(a);
        RandomSource r = level.random;
        if (c.once(0)) play(level, sun, PowerSounds.ZENITH_CHORD.get(), 4f, 1f);
        if (a < ServerSpell.ZENITH_IMPACT) {
            for (int i = 0; i < count(3); i++) {
                Vec3 dir = SpellFx.rand(r, 1).normalize();
                particle(level, ParticleTypes.FLAME, sun.add(dir.scale(radius * 1.05)), dir.scale(0.2));
            }
            if (a % 2 == 0) FlightLights.flash(sun, 0xFFC040, 2f + radius * 0.2f, radius, radius * 3 + 8, 4);
        }
        if (a >= ServerSpell.ZENITH_IMPACT && c.once(2)) {
            // a sharp local contact; the roll comes with the front, when it reaches each listener
            play(level, t, SoundEvents.GENERIC_EXPLODE.value(), 2.2f, 1.3f);
            play(level, t, SoundEvents.FIRECHARGE_USE, 2.5f, 0.6f);
            SpellFx.impact(level, t, 1.4f, SUNGOLD, 8);
            SpellFx.blast(level, c, t, Blast.ZENITH);
        }
    }

    static void zenithFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        Vec3 sun = ServerSpell.zenithSun(c.msg.origin(), t, a);
        float radius = ServerSpell.zenithRadius(a);
        if (a < ServerSpell.ZENITH_IMPACT) {
            float heat = 0.3f + 0.7f * ramp(a, 0, ServerSpell.ZENITH_IMPACT);
            // a dark textured photosphere under a bright rim: a star, not a yellow ball
            PowerPost.add(Kind.SUN, sun, radius, ramp(a, 0, 6), 0.45f, 0.9f, 0xFF7008, heat);
            PowerPost.light(sun, 0xFFB040, (1.2f + 4f * heat * heat) * ramp(a, 0, 10), radius * 6f + 30f);
            PowerPost.domain(5, ramp(a, 20, ServerSpell.ZENITH_IMPACT) * 0.5f * SpellFx.near(sun, 60));
            PowerPost.shimmer(ramp(a, 40, ServerSpell.ZENITH_IMPACT) * 0.8f * SpellFx.near(sun, 40));
        } else {
            // its lower half flattens into a broad disk on the ground
            float k = ramp(a, ServerSpell.ZENITH_IMPACT, ServerSpell.ZENITH_IMPACT + 10);
            float r = ServerSpell.zenithRadius(ServerSpell.ZENITH_IMPACT) * (1 - k);
            if (r > 0.3f) PowerPost.add(Kind.SUN, t.add(0, r * 0.4, 0), r, 1 - k, 0.45f, 0.9f, 0xFF9010, 1f);
            PowerPost.light(t.add(0, 4, 0), 0xFFC060, 6f * (1 - ramp(a, ServerSpell.ZENITH_IMPACT, ServerSpell.ZENITH_IMPACT + 60)), 120f);
        }
    }

    /**
     * Looping prominences off the falling star; an amber band drawing across the land under it; on contact a broad
     * solar disk spreading on the ground and a wall of light rolling out with the real front; arches of plasma standing
     * round the crater and collapsing. Last Dawn (overcharged): the arches open like petals out toward the horizon.
     */
    static void zenithMarks(Cast c, float a) {
        Vec3 t = c.target();
        float scale = c.msg.scale();
        Vec3 sun = ServerSpell.zenithSun(c.msg.origin(), t, a);
        float radius = ServerSpell.zenithRadius(a);
        RandomSource r = RandomSource.create(c.msg.seed());
        if (a < ServerSpell.ZENITH_IMPACT) {
            float prom = ramp(a, 20, 50);
            for (int i = 0; i < 5; i++) {
                double ang = r.nextDouble() * Math.PI * 2 + a * 0.01, tilt = (r.nextDouble() - 0.5) * 1.4;
                Vec3 n = new Vec3(Math.cos(ang), tilt, Math.sin(ang)).normalize();
                Vec3[] uv = WorldMarks.basis(n);
                // a loop leaving the surface and falling back into it
                Vec3 prev = null;
                for (int s = 0; s <= 12; s++) {
                    double th = Math.PI * s / 12;
                    Vec3 p = sun.add(uv[0].scale(Math.cos(th) * radius * 0.6)).add(uv[1].scale(radius * (0.95 + 0.45 * Math.sin(th))));
                    if (prev != null) WorldMarks.glow(prev, p, radius * 0.06f, 0xFF8A20, 0.6f * prom);
                    prev = p;
                }
            }
            float band = ramp(a, ServerSpell.ZENITH_DESCEND - 20, ServerSpell.ZENITH_IMPACT);
            if (band > 0) {
                float br = 20 + 50 * band;
                WorldMarks.groundRing(true, t.add(0, 0.2, 0), br * 0.85f, br, WorldMarks.argb(0, EMBERGOLD), WorldMarks.argb(0.35f * band, EMBERGOLD));
            }
            return;
        }
        Blast spec = Blast.ZENITH.scaled(scale);
        float since = a - ServerSpell.ZENITH_IMPACT;
        // the broad disk
        float disk = window(since, 0, 4, 20, 60);
        if (disk > 0) {
            float dr = (float) Mth.lerp(ramp(since, 0, 10), radius, spec.crater * 1.4);
            WorldMarks.groundRing(true, t.add(0, 0.3, 0), 0, dr, WorldMarks.argb(0.75f * disk, 0xFFF0B0), WorldMarks.argb(0.35f * disk, SUNGOLD));
        }
        // the wall of light rolling out with the front
        float front = since * (float) Blast.WAVE_SPEED;
        if (front < spec.wave) {
            float k = 1 - front / spec.wave;
            float h = 3 + 9 * k;
            int seg = 96;
            for (int s = 0; s < seg; s++) {
                double a0 = s * Math.PI * 2 / seg, a1 = (s + 1) * Math.PI * 2 / seg;
                Vec3 p0 = t.add(Math.cos(a0) * front, 0.2, Math.sin(a0) * front), p1 = t.add(Math.cos(a1) * front, 0.2, Math.sin(a1) * front);
                WorldMarks.quad(true, p0, p1, p1.add(0, h, 0), p0.add(0, h, 0), WorldMarks.argb(0.6f * k, 0xFFE2A0), WorldMarks.argb(0, SUNGOLD));
            }
        }
        // arches of plasma standing round the crater, collapsing
        float arches = window(since, 2, 10, 40, 80);
        if (arches > 0) {
            for (int i = 0; i < 7; i++) {
                double ang = r.nextDouble() * Math.PI * 2;
                double d = spec.crater * (0.8 + r.nextDouble() * 0.5), span = 4 + r.nextDouble() * 6;
                float h = (float) ((6 + r.nextDouble() * 8) * (1 - ramp(since, 20, 80)));
                Vec3 mid = t.add(Math.cos(ang) * d, 0, Math.sin(ang) * d);
                Vec3 side = new Vec3(-Math.sin(ang), 0, Math.cos(ang));
                arch(mid, side, (float) span, h, 0, arches);
            }
        }
        if (scale > 1.4f) {
            // Last Dawn: petals of plasma unfolding out round the horizon instead of climbing
            float open = ramp(since, 5, 50), fade = 1 - ramp(since, 50, 110);
            for (int i = 0; i < 10; i++) {
                double ang = i * Math.PI * 2 / 10 + c.msg.seed() * 0.01;
                double d = spec.wave * 0.35;
                Vec3 mid = t.add(Math.cos(ang) * d, 0, Math.sin(ang) * d);
                Vec3 side = new Vec3(-Math.sin(ang), 0, Math.cos(ang));
                arch(mid, side, 16, 18, (float) (open * Math.PI * 0.45), fade);
            }
        }
    }

    /** An arch of plasma over {@code mid}, {@code span} wide and {@code h} high, leaning out from the centre by {@code lean} radians. */
    private static void arch(Vec3 mid, Vec3 side, float span, float h, float lean, float alpha) {
        if (alpha <= 0 || h <= 0.2f) return;
        Vec3 out = side.cross(new Vec3(0, 1, 0)).normalize().scale(-1);
        Vec3 up = new Vec3(0, 1, 0).scale(Math.cos(lean)).add(out.scale(Math.sin(lean)));
        Vec3 prev = null;
        for (int s = 0; s <= 14; s++) {
            double th = Math.PI * s / 14;
            Vec3 p = mid.add(side.scale(-Math.cos(th) * span / 2)).add(up.scale(Math.sin(th) * h));
            if (prev != null) WorldMarks.glow(prev, p, 0.35f, 0xFF9A20, alpha);
            prev = p;
        }
    }
}
