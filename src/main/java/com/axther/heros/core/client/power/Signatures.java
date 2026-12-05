package com.axther.heros.core.client.power;

import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.power.PowerPost.Kind;
import com.axther.heros.core.client.power.SpellFx.Cast;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.ServerSpell;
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
import static com.axther.heros.core.client.power.SpellFx.window;

/**
 * Each power's own signature: the shape it leaves on the world, what it sounds like, and its plain fallback. Every
 * shape here is drawn as world geometry ({@link WorldMarks}), so it holds with post effects off; the post pipeline only
 * adds light on top. Shaped powers take their shape from {@link ImpactShapes}, exactly as the server cuts it.
 */
final class Signatures {
    private Signatures() {}

    private static final int CRIMSON = 0xFF1E3C, DAYLIGHT = 0xFFF8F0;

    // ================================================================== Crimson Rift: cut a panel out of the world

    static ImpactShapes.Seam seam(Cast c) {
        if (!(c.shape instanceof ImpactShapes.Seam)) c.shape = ImpactShapes.Seam.rift(c.target(), c.msg.aim(), c.msg.seed(), c.msg.scale());
        return (ImpactShapes.Seam) c.shape;
    }

    static void riftTick(ClientLevel level, Cast c, int a) {
        ImpactShapes.Seam s = seam(c);
        Vec3 t = c.target();
        RandomSource r = level.random;
        int slash = ServerSpell.RIFT_SLASH;
        if (c.once(0)) {
            play(level, t, SoundEvents.WARDEN_SONIC_CHARGE, 2.5f, 0.6f);
            play(level, t, SoundEvents.ELDER_GUARDIAN_CURSE, 1.2f, 0.6f);
        }
        // the binding: red motes rise off the mark, gathering along where the cut will run
        if (a < slash && a % 2 == 0) {
            for (int i = 0; i < count(5); i++) {
                Vec3 p = s.at((r.nextDouble() * 2 - 1) * s.halfLength(), 0.2).add(SpellFx.rand(r, 1.2).multiply(1, 0.1, 1));
                particle(level, dust(0xFF1030, 1.6f), p, new Vec3(0, 0.06 + r.nextDouble() * 0.08, 0));
            }
        }
        if (a >= 10 && c.once(10)) play(level, s.at(-s.halfLength(), 0), SoundEvents.NOTE_BLOCK_HAT.value(), 1.2f, 1.8f);
        if (a >= 14 && c.once(11)) play(level, s.at(s.halfLength(), 0), SoundEvents.NOTE_BLOCK_HAT.value(), 1.2f, 1.9f);
        // the shears close
        if (a >= slash - 2 && c.once(1)) {
            play(level, t, SoundEvents.SHEEP_SHEAR, 3f, 0.5f);
            play(level, t, SoundEvents.ANVIL_PLACE, 0.6f, 1.9f);
        }
        if (a >= slash && c.once(2)) {
            play(level, t, SoundEvents.GLASS_BREAK, 1.8f, 0.45f);
            SpellFx.impactFrame(t, 1.0f, 0xFF1A30, 5);
            shake(t, 0.7f, 12, 50);
            FlightLights.flash(s.at(0, 1), CRIMSON, 2.5f, 3f, 18f, 10);
            // dust leaves the cut's two faces, each its own way
            for (int i = 0; i < count(90); i++) {
                double along = (r.nextDouble() * 2 - 1) * s.halfLength(), up = -0.5 + r.nextDouble() * Math.min(5, s.above());
                Vec3 p = s.at(along, up);
                double face = i % 2 == 0 ? 1 : -1;
                Vec3 v = s.normal().scale(face * (0.25 + r.nextDouble() * 0.35)).add(0, 0.02 + r.nextDouble() * 0.06, 0);
                particle(level, i % 3 == 0 ? ParticleTypes.POOF : dust(i % 5 == 0 ? 0xFF2040 : 0xB8B0A8, 1.4f), p, v);
            }
        }
        // the stone settling after it, along the cut
        for (int k = 0; k < 4; k++) {
            int when = slash + 6 + k * 5;
            if (a >= when && c.once(20 + k)) {
                Vec3 p = s.at((r.nextDouble() * 2 - 1) * s.halfLength(), 0);
                play(level, p, k % 2 == 0 ? SoundEvents.STONE_BREAK : SoundEvents.GRAVEL_BREAK, 1.4f, 0.55f + k * 0.08f);
            }
        }
        if (a >= slash + 8 && c.once(3)) play(level, t, SoundEvents.IRON_DOOR_CLOSE, 1.4f, 0.5f);
    }

    static void riftFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        PowerPost.domain(1, window(a, 0, 8, 58, 72) * SpellFx.near(t, 40));
        float slash = ramp(a, ServerSpell.RIFT_SLASH - 4, ServerSpell.RIFT_SLASH);
        float split = ramp(a, ServerSpell.RIFT_SLASH, ServerSpell.RIFT_SLASH + 3) * (1 - ramp(a, 52, 66));
        PowerPost.rune(window(a, 4, 14, 46, 58) * SpellFx.near(t, 40), slash, split, 0.62f + (c.msg.seed() & 7) * 0.06f);
        PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 11, window(a, 2, 12, 44, 56), time * 0.25f, 0, 0xFF1A30, 0);
    }

    /** The cut itself, in the world: registration marks, the hairline of daylight, the black seam opening and shutting, the scar. */
    static void riftMarks(Cast c, float a) {
        ImpactShapes.Seam s = seam(c);
        int slash = ServerSpell.RIFT_SLASH;
        double L = s.halfLength(), top = Math.min(s.above(), 8);
        // registration marks at the plane's opposite ends, ticking in
        float marks = window(a, 6, 12, slash, slash + 2);
        if (marks > 0) {
            float pulse = 0.75f + 0.25f * Mth.sin(a * 0.9f);
            for (Vec3 p : new Vec3[]{s.at(-L, 0.05), s.at(L, 0.05), s.at(0, top)}) cross(s, p, 0.55f, CRIMSON, marks * pulse);
        }
        // misprint (overcharged): two faint copies of the cut, offset across and turned, slide into register
        if (c.msg.scale() > 1.4f) {
            float k = window(a, slash - 16, slash - 10, slash - 1, slash + 1);
            float off = 1.4f * (1 - ramp(a, slash - 14, slash));
            if (k > 0) {
                for (int side = -1; side <= 1; side += 2) {
                    Vec3 shift = s.normal().scale(side * off).add(s.along().scale(side * off * 0.6));
                    outline(s, shift, side < 0 ? 0x30D8FF : 0xFF3060, 0.35f * k);
                }
            }
        }
        // the slash: one hairline of daylight along the cut, the plane itself barely there
        float light = window(a, slash - 1, slash, slash + 3, slash + 9);
        if (light > 0) {
            WorldMarks.glow(s.at(-L, 0.04), s.at(L, 0.04), 0.07f, DAYLIGHT, light);
            WorldMarks.glow(s.at(0, -0.5), s.at(0, top), 0.06f, DAYLIGHT, light * 0.8f);
            sheet(s, 0.02, light * 0.18f, DAYLIGHT, true);
        }
        // the follow-up: the seam opens on a black inside edged in crimson, then shuts like a book
        float open = window(a, slash + 6, slash + 9, slash + 12, slash + 17);
        if (open > 0) {
            double gap = 0.55 * open;
            sheet(s, gap, 0.92f * open, 0x050002, false);
            for (int side = -1; side <= 1; side += 2) {
                Vec3 off = s.normal().scale(side * gap);
                WorldMarks.glow(s.at(-L, 0.05).add(off), s.at(L, 0.05).add(off), 0.08f, CRIMSON, open);
                WorldMarks.glow(s.at(-L, 0.05).add(off), s.at(-L, top).add(off), 0.06f, CRIMSON, open * 0.7f);
                WorldMarks.glow(s.at(L, 0.05).add(off), s.at(L, top).add(off), 0.06f, CRIMSON, open * 0.7f);
            }
        }
        // the scar: a crimson line along the floor joint, and (misprinted) its offset ghost, fading over seconds
        float scar = window(a, slash + 2, slash + 6, slash + 40, ServerSpell.RIFT_SLASH + 32 + 40);
        if (scar > 0) {
            WorldMarks.line(true, s.at(-L, 0.06), s.at(L, 0.06), 0.12f, WorldMarks.argb(0.55f * scar, CRIMSON));
            if (c.msg.scale() > 1.4f) {
                Vec3 off = s.normal().scale(0.35).add(s.along().scale(0.5));
                WorldMarks.line(true, s.at(-L, 0.06).add(off), s.at(L, 0.06).add(off), 0.08f, WorldMarks.argb(0.3f * scar, 0x30D8FF));
            }
        }
    }

    private static void cross(ImpactShapes.Seam s, Vec3 p, float size, int rgb, float alpha) {
        WorldMarks.glow(p.subtract(s.along().scale(size)), p.add(s.along().scale(size)), 0.05f, rgb, alpha);
        WorldMarks.glow(p.subtract(s.up().scale(size)), p.add(s.up().scale(size)), 0.05f, rgb, alpha);
    }

    private static void outline(ImpactShapes.Seam s, Vec3 shift, int rgb, float alpha) {
        double L = s.halfLength(), top = Math.min(s.above(), 8);
        WorldMarks.line(true, s.at(-L, 0.05).add(shift), s.at(L, 0.05).add(shift), 0.06f, WorldMarks.argb(alpha, rgb));
        WorldMarks.line(true, s.at(-L, 0.05).add(shift), s.at(-L, top).add(shift), 0.05f, WorldMarks.argb(alpha * 0.7f, rgb));
        WorldMarks.line(true, s.at(L, 0.05).add(shift), s.at(L, top).add(shift), 0.05f, WorldMarks.argb(alpha * 0.7f, rgb));
    }

    /** The plane drawn as two faces {@code gap} either side of it, hinged at the floor (the book). */
    private static void sheet(ImpactShapes.Seam s, double gap, float alpha, int rgb, boolean light) {
        double L = s.halfLength(), top = Math.min(s.above(), 8);
        for (int side = -1; side <= 1; side += 2) {
            Vec3 lo = s.normal().scale(side * gap * 0.25), hi = s.normal().scale(side * gap);
            WorldMarks.quad(light, s.at(-L, -0.2).add(lo), s.at(L, -0.2).add(lo), s.at(L, top).add(hi), s.at(-L, top).add(hi),
                    WorldMarks.argb(alpha, rgb), WorldMarks.argb(alpha * 0.4f, rgb));
        }
    }

    // ================================================================== Detonation: the mushroom, earned

    private static final int[] LOCK = {10, 20, 30};

    static void detonationTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        RandomSource r = level.random;
        if (c.once(0)) play(level, t, SoundEvents.BEACON_ACTIVATE, 2.5f, 0.7f);
        // three locks, each its own mechanism: the bottom seal bolts to the ground, the middle turns home, the top slams down
        if (a >= LOCK[0] && c.once(1)) {
            play(level, t, SoundEvents.IRON_DOOR_CLOSE, 2.4f, 0.55f);
            shake(t, 0.25f, 6, 30);
        }
        if (a >= LOCK[1] && c.once(2)) {
            play(level, t.add(0, 10, 0), SoundEvents.PISTON_EXTEND, 2.4f, 0.55f);
            play(level, t.add(0, 10, 0), SoundEvents.CHAIN_PLACE, 2f, 0.6f);
            shake(t, 0.3f, 6, 30);
        }
        if (a >= LOCK[2] && c.once(3)) {
            play(level, t.add(0, 18, 0), SoundEvents.ANVIL_LAND, 1.6f, 0.75f);
            shake(t, 0.4f, 8, 34);
        }
        if (a < ServerSpell.DETONATE && a % 2 == 0) {
            for (int i = 0; i < count(3); i++) particle(level, ParticleTypes.END_ROD, t.add(SpellFx.rand(r, 6).multiply(1, 0.02, 1)), new Vec3(0, 0.3, 0));
        }
        if (a >= ServerSpell.DETONATE && c.once(4)) {
            // an abrupt crack here; the long low roll arrives with the front (Nukes)
            play(level, t, SoundEvents.LIGHTNING_BOLT_IMPACT, 2.5f, 1.3f);
            SpellFx.impact(level, t, 1.2f, 0xFFB040, 6);
            SpellFx.blast(level, c, t, Blast.DETONATION);
            // the dusty skirt peeling off along the floor
            Blast spec = Blast.DETONATION.scaled(c.msg.scale());
            for (int i = 0; i < count(140); i++) {
                double ang = r.nextDouble() * Math.PI * 2;
                Vec3 dir = new Vec3(Math.cos(ang), 0, Math.sin(ang));
                Vec3 p = t.add(dir.scale(spec.crater * 0.4)).add(0, 0.2 + r.nextDouble() * 0.6, 0);
                particle(level, i % 2 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, p, dir.scale(0.9 + r.nextDouble() * 1.4).add(0, 0.01, 0));
            }
        }
    }

    static void detonationFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        float[] heights = {0.06f, 10f, 18f};
        float[] sizes = {7.5f, 5.5f, 4f};
        for (int i = 0; i < 3; i++) {
            float in = window(a, 2 + i * 8, 8 + i * 8, ServerSpell.DETONATE, ServerSpell.DETONATE + 4);
            boolean locked = a >= LOCK[i];
            // until it locks a seal turns (the middle one fast, into place); once locked it is still and bright
            float spin = (i % 2 == 0 ? 1 : -1) * (0.4f + i * 0.2f) * (i == 1 ? 1.6f : 1f);
            float angle = spin * Math.min(time, (c.msg.start() + LOCK[i]) / 20f);
            float y = heights[i] + (i == 2 ? 6f * (1 - ramp(a, LOCK[2] - 4, LOCK[2])) : 0f);
            float bright = locked ? 1.6f + 1.2f * ramp(a, 24, ServerSpell.DETONATE) : 0.7f;
            PowerPost.add(Kind.SIGIL, t.add(0, y, 0), sizes[i], in * bright, locked ? angle : spin * time, 0, 0xFFC060, 0);
        }
        float beam = window(a, ServerSpell.DETONATE - 1, ServerSpell.DETONATE, ServerSpell.DETONATE + 2, ServerSpell.DETONATE + 6);
        PowerPost.add(Kind.PILLAR, t, 0.35f + 0.5f * beam, beam * 1.6f, 48f, 0, 0xFFFFF4E0, 0);
        if (a < ServerSpell.DETONATE) PowerPost.light(t.add(0, 3, 0), 0xFFC060, 0.4f + 2.2f * ramp(a, 10, ServerSpell.DETONATE), 22f);
    }

    /**
     * The seals as rings of light in the world (they stand with post effects off), the white core's column, and on a
     * full charge (Cathedral) two condensation collars the cap punches through as it climbs: visible compression, no
     * extra hit.
     */
    static void detonationMarks(Cast c, float a) {
        Vec3 t = c.target();
        float[] heights = {0.08f, 10f, 18f};
        float[] sizes = {7.5f, 5.5f, 4f};
        for (int i = 0; i < 3; i++) {
            float in = window(a, 2 + i * 8, 8 + i * 8, ServerSpell.DETONATE, ServerSpell.DETONATE + 3);
            if (in <= 0) continue;
            float y = heights[i] + (i == 2 ? 6f * (1 - ramp(a, LOCK[2] - 4, LOCK[2])) : 0f);
            boolean locked = a >= LOCK[i];
            float k = in * (locked ? 0.9f : 0.45f);
            WorldMarks.groundRing(true, t.add(0, y, 0), sizes[i] * 0.94f, sizes[i], WorldMarks.argb(k, 0xFFD27A), WorldMarks.argb(k * 0.5f, 0xFFB347));
        }
        float column = window(a, ServerSpell.DETONATE - 1, ServerSpell.DETONATE, ServerSpell.DETONATE + 3, ServerSpell.DETONATE + 10);
        if (column > 0) WorldMarks.glow(t, t.add(0, 30 * ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 4) + 2, 0), 0.6f, 0xFFFFFF, column);
        float scale = c.msg.scale();
        if (scale >= 1.6f && a > ServerSpell.DETONATE) {
            Blast spec = Blast.DETONATION.scaled(scale);
            float s = (a - ServerSpell.DETONATE) / 20f;
            double h = Nukes.fireballHeight(spec, s);
            for (int i = 0; i < 2; i++) {
                double collar = spec.scale * (0.9 + i * 0.75);
                if (h < collar) continue;
                // the moment the cap passes it the collar condenses, spreads and thins
                float since = (float) ((h - collar) / Math.max(1, spec.scale)) * 3f;
                float fade = Mth.clamp(1 - since / 2.5f, 0, 1);
                if (fade <= 0) continue;
                float r = spec.scale * (0.55f + 0.35f * Math.min(1, since));
                WorldMarks.groundRing(false, t.add(0, collar, 0), r * 0.55f, r, WorldMarks.argb(0.0f, 0xF4F6FA), WorldMarks.argb(0.55f * fade, 0xF4F6FA));
                WorldMarks.groundRing(true, t.add(0, collar, 0), r * 0.97f, r, WorldMarks.argb(0.5f * fade, 0xFFFFFF), WorldMarks.argb(0.2f * fade, 0xFFFFFF));
            }
        }
    }
}
