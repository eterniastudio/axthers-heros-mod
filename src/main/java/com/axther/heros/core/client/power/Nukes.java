package com.axther.heros.core.client.power;

import com.axther.heros.core.client.flight.FlightCamera;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.power.Blast;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The big hits, as seen and heard here: a blinding flash and the fireball (a mushroom cloud for the biggest) drawn by
 * the shader, its light thrown over the land, and a shock wave running out at {@link Blast#WAVE_SPEED} in step with the
 * server's. Far off, the flash comes first and the sound only when the wave arrives, with the shake and a gust of grit;
 * behind it come smoke from the burning ground and ash falling.
 */
final class Nukes {
    private Nukes() {}

    private static final class Boom {
        final Vec3 at;
        final Blast spec;
        final long born;
        final RandomSource random;
        boolean arrived;

        Boom(Vec3 at, Blast spec, long born, int seed) {
            this.at = at;
            this.spec = spec;
            this.born = born;
            this.random = RandomSource.create(seed);
        }

        float size() {
            return Mth.clamp(0.35f + spec.scale / 24f, 0.35f, 3f);
        }

        float lifeTicks() {
            return Math.max(spec.lifeSeconds() * 20f, (float) Blast.arrival(spec.wave) + 20);
        }
    }

    private static final List<Boom> BOOMS = new ArrayList<>();

    private static float ramp(float a, float from, float to) {
        return Mth.clamp((a - from) / (to - from), 0f, 1f);
    }

    private static float smoothstep(float a, float b, float x) {
        float t = Mth.clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    /** How high the fireball's heart is above ground zero {@code seconds} in (mirrors cloudAt in power_post.fsh). */
    static double fireballHeight(Blast spec, float seconds) {
        float s = spec.scale;
        float u = seconds / (0.6f + s / 40f);
        float rf = s * 0.5f * (1f - (float) Math.exp(-u * 3f));
        float rise = spec.style == Blast.Style.MUSHROOM ? 2.1f * smoothstep(0.4f, 7f, u) : 0.35f * smoothstep(0.3f, 3f, u);
        return rf * 0.55f + s * rise;
    }

    private static Vec3 cam() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    private static float near(Vec3 at, float radius) {
        return 1f - ramp((float) cam().distanceTo(at), radius, radius * 2);
    }

    private static int count(float n) {
        float scaled = n * ClientFx.particleDensity();
        int whole = (int) scaled;
        return whole + (Math.random() < scaled - whole ? 1 : 0);
    }

    private static void particle(ClientLevel level, ParticleOptions p, Vec3 at, Vec3 v) {
        level.addParticle(p, true, at.x, at.y, at.z, v.x, v.y, v.z);
    }

    private static void hear(ClientLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }

    /** The ground's height at a column, as this client knows it. */
    private static double groundY(ClientLevel level, double x, double z, double fallback) {
        int ix = Mth.floor(x), iz = Mth.floor(z);
        if (!level.hasChunk(ix >> 4, iz >> 4)) return fallback;
        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz);
        return h <= level.getMinBuildHeight() ? fallback : h;
    }

    /** A big hit lands at {@code at}. */
    static void detonate(ClientLevel level, Vec3 at, Blast spec, int seed) {
        Boom b = new Boom(at, spec, level.getGameTime(), seed);
        BOOMS.add(b);
        if (BOOMS.size() > 6) BOOMS.removeFirst();
        float size = b.size();
        double dist = cam().distanceTo(at);
        FlightLights.flash(at.add(0, 2, 0), spec.tint, 3f + 4f * size, 6f + 6f * size, 24f + spec.scale * 2.5f, 24 + Math.round(30 * size));
        // close by, the blast is heard at once; further off, only once its wave arrives
        if (dist < spec.crater * 3 + 12) arrive(level, b, (float) dist);
        RandomSource r = level.random;
        // the heart of it: fire and smoke blown out, a ring of explosions
        int n = count(8 + 10 * size);
        for (int i = 0; i < n; i++) {
            double a = r.nextDouble() * Math.PI * 2, d = r.nextDouble() * spec.crater * 0.8;
            particle(level, ParticleTypes.EXPLOSION_EMITTER, at.add(Math.cos(a) * d, r.nextDouble() * 3, Math.sin(a) * d), Vec3.ZERO);
        }
        for (int i = 0; i < count(90 * size); i++) {
            Vec3 v = new Vec3(r.nextDouble() - 0.5, r.nextDouble() * 0.8, r.nextDouble() - 0.5).scale(1.2 + 1.6 * size);
            particle(level, i % 3 == 0 ? ParticleTypes.LAVA : ParticleTypes.FLAME, at.add(0, 1, 0), v);
        }
        for (int i = 0; i < count(50 * size); i++) {
            Vec3 v = new Vec3(r.nextDouble() - 0.5, r.nextDouble() * 0.3, r.nextDouble() - 0.5).scale(0.6 + size);
            particle(level, ParticleTypes.LARGE_SMOKE, at.add(0, 1, 0), v);
        }
        // the ground itself thrown up: chunks only this client sees, on top of the real ones the server flings
        int chunks = Math.round((24 + spec.crater * 5) * ClientFx.particleDensity());
        ShardField.spawn(level, ShardField.Mode.BURST, at, Math.max(2f, spec.crater * 0.9f), chunks, spec.launch * 1.1f, at,
                70 + Math.round(spec.scale), b.random, 1f + size * 0.6f);
    }

    /** The shock wave reaches the camera: the boom, the shake, the lens slam and a gust of grit. */
    private static void arrive(ClientLevel level, Boom b, float dist) {
        b.arrived = true;
        Blast spec = b.spec;
        float reach = spec.wave * 2.2f;
        if (dist > reach) return;
        float k = (float) Math.pow(1f - dist / reach, 0.8);
        float size = b.size();
        Vec3 ear = cam();
        // heard where we stand: the distance has already been paid in time
        hear(level, ear, SoundEvents.GENERIC_EXPLODE.value(), 0.8f + 3.2f * k * size, Mth.clamp(0.75f - 0.18f * size, 0.42f, 1f));
        hear(level, ear, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.6f + 2.4f * k * size, 0.5f);
        if (spec.scale >= 10 || spec.base == Blast.CRIMSON_RIFT) {
            hear(level, ear, SoundEvents.WARDEN_SONIC_BOOM, 0.8f + 2f * k, 0.45f);
            hear(level, ear, SoundEvents.DRAGON_FIREBALL_EXPLODE, 0.6f + 2f * k, 0.5f);
        }
        if (spec.style == Blast.Style.MUSHROOM) {
            hear(level, ear, SoundEvents.ELYTRA_FLYING, 0.8f + 1.6f * k, 0.55f);
            hear(level, ear, SoundEvents.WITHER_DEATH, 0.4f + 0.8f * k, 0.4f);
        }
        if (spec.charge > 1.4f) {
            // an overcharged blast: the sky itself tears
            hear(level, ear, SoundEvents.ENDER_DRAGON_GROWL, 0.6f + 1.6f * k, 0.5f);
            hear(level, ear, SoundEvents.TRIDENT_THUNDER.value(), 1f + 2f * k, 0.5f);
        }
        ClientFx.addShake((0.35f + 1.25f * k * size) * PowerClientConfig.shake(), 26 + Math.round(60 * k * size));
        if (PowerClientConfig.fovEffects()) FlightCamera.impactPunch(Math.min(1.5f, 0.3f + 1.1f * k * size));
        // the gust: grit and smoke streaming past, away from the blast
        Vec3 away = ear.subtract(b.at).multiply(1, 0, 1);
        away = away.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : away.normalize();
        RandomSource r = level.random;
        for (int i = 0; i < count(40 * k * size + 6); i++) {
            Vec3 p = ear.add((r.nextDouble() - 0.5) * 16, (r.nextDouble() - 0.6) * 6, (r.nextDouble() - 0.5) * 16).subtract(away.scale(8));
            particle(level, i % 3 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, p,
                    away.scale(1.2 + 1.6 * k).add(0, 0.05, 0));
        }
    }

    static void tick(ClientLevel level) {
        long now = level.getGameTime();
        Vec3 cam = cam();
        RandomSource r = level.random;
        BOOMS.removeIf(b -> {
            float a = now - b.born;
            Blast spec = b.spec;
            if (a > b.lifeTicks() + 40 || a < -40) return true;
            double front = a * Blast.WAVE_SPEED;
            float dist = (float) cam.distanceTo(b.at);
            float size = b.size();
            if (!b.arrived && front >= dist - 1) arrive(level, b, dist);
            // the ground keeps shaking while the fireball burns
            if (spec.style != Blast.Style.NONE && a < 40 + 60 * size && (int) a % 5 == 0 && dist < spec.wave * 1.5f) {
                ClientFx.addShake((0.06f + 0.16f * size) * (1f - dist / (spec.wave * 1.5f)) * PowerClientConfig.shake(), 12);
            }
            // the front: a wall of dust and smoke rolling out along the ground, bursting as it goes
            if (front < spec.wave + 4) {
                int n = count(6 + spec.scale * 0.9f);
                for (int i = 0; i < n; i++) {
                    double ang = r.nextDouble() * Math.PI * 2;
                    double x = b.at.x + Math.cos(ang) * front, z = b.at.z + Math.sin(ang) * front;
                    if ((x - cam.x) * (x - cam.x) + (z - cam.z) * (z - cam.z) > 150 * 150) continue;
                    Vec3 p = new Vec3(x, groundY(level, x, z, b.at.y) + r.nextDouble() * (1 + size * 2), z);
                    Vec3 out = new Vec3(Math.cos(ang), 0, Math.sin(ang));
                    ParticleOptions kind = i % 5 == 0 && size > 0.6f ? ParticleTypes.EXPLOSION
                            : i % 2 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF;
                    particle(level, kind, p, out.scale(0.35 + 0.5 * r.nextDouble()).add(0, 0.04, 0));
                }
            }
            if (spec.style == Blast.Style.NONE || a > spec.lifeSeconds() * 20) return false;
            float burning = 1f - a / (spec.lifeSeconds() * 20);
            // smoke climbing from the burning ground
            if (spec.scorch > 0) {
                for (int i = 0; i < count(2.5f * burning * size); i++) {
                    double ang = r.nextDouble() * Math.PI * 2, d = Math.sqrt(r.nextDouble()) * spec.scorch;
                    double x = b.at.x + Math.cos(ang) * d, z = b.at.z + Math.sin(ang) * d;
                    Vec3 p = new Vec3(x, groundY(level, x, z, b.at.y) + 0.2, z);
                    particle(level, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, p, new Vec3(0, 0.07, 0));
                    if (r.nextFloat() < 0.5f) particle(level, ParticleTypes.FLAME, p, new Vec3(0, 0.05, 0));
                }
            }
            // embers spat from the crater
            for (int i = 0; i < count(3 * burning * size); i++) {
                double ang = r.nextDouble() * Math.PI * 2, d = r.nextDouble() * spec.crater;
                particle(level, ParticleTypes.LAVA, b.at.add(Math.cos(ang) * d, 0.5, Math.sin(ang) * d), Vec3.ZERO);
            }
            // fallout: ash drifting down wherever the blast reached
            if (dist < spec.wave && a > 30) {
                for (int i = 0; i < count(5 * burning * size); i++) {
                    Vec3 p = cam.add((r.nextDouble() - 0.5) * 22, 4 + r.nextDouble() * 8, (r.nextDouble() - 0.5) * 22);
                    particle(level, i % 3 == 0 ? ParticleTypes.ASH : ParticleTypes.WHITE_ASH, p, new Vec3(0, -0.03, 0));
                }
            }
            return false;
        });
    }

    /** Describes the fireballs, their light, the flash and the shock fronts to the shader. */
    static void frame(long now, float pt) {
        for (Boom b : BOOMS) {
            Blast spec = b.spec;
            float a = now - b.born + pt;
            float s = a / 20f;
            float life = spec.lifeSeconds();
            float size = b.size();
            // the fireball, or the mushroom cloud it becomes
            if (spec.style != Blast.Style.NONE && s < life) {
                float amount = 1f - ramp(s, life * 0.72f, life);
                PowerPost.add(PowerPost.Kind.NUKE, b.at, spec.scale, amount, s, spec.style.ordinal(), spec.tint, 1f);
            }
            // its light across the land: a white-hot flash, then the fire's long glow as it climbs
            float base = 0.6f + spec.scale / 10f;
            float glowLeft = spec.style == Blast.Style.NONE ? 0f : 1f - ramp(s, life * 0.55f, life);
            float power = base * (7f * (float) Math.exp(-s * 4.5f) + 1.1f * (float) Math.exp(-s * 0.4f) * glowLeft);
            if (power > 0.01f) {
                Vec3 heart = b.at.add(0, spec.style == Blast.Style.NONE ? 2 : fireballHeight(spec, s), 0);
                float cool = 1f - (float) Math.exp(-s * 1.1f);
                int rgb = mix(mix(0xFFF6E6, 0xFF8A3A, cool), spec.tint, 0.4f);
                PowerPost.light(heart, rgb, power, spec.style == Blast.Style.NONE ? spec.crater * 3 + 8 : spec.scale * 5f + 12f);
            }
            // the flash: the whole picture burns out, and comes back
            float flash = (1f - ramp(s, 0f, 0.45f + spec.scale / 70f)) * near(b.at, spec.wave * 1.3f) * Math.min(1.25f, 0.25f + spec.scale / 28f);
            PowerPost.exposure(flash);
            // the shock front: a refracting shell running out with the server's wave
            double front = a * Blast.WAVE_SPEED;
            if (front < spec.wave) {
                float left = 1f - (float) (front / spec.wave);
                PowerPost.add(PowerPost.Kind.SHELL, b.at.add(0, 1, 0), (float) Math.max(front, 0.5), 0.25f + 0.85f * left,
                        1.0f + spec.scale * 0.06f, 0, 0xFFF2E4, 0);
            }
            if (spec.style != Blast.Style.NONE && s < life) {
                float heat = (1f - ramp(s, 0f, life)) * near(b.at, spec.wave * 0.8f);
                PowerPost.domain(5, heat * Math.min(0.85f, 0.35f + size * 0.3f));
                PowerPost.shimmer(heat * Math.min(1f, 0.4f + size * 0.4f));
            }
        }
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255));
        int g = Math.round(Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255));
        int bl = Math.round(Mth.lerp(t, a & 255, b & 255));
        return r << 16 | g << 8 | bl;
    }

    /** Big hits still playing (for the test harness). */
    static int live() {
        return BOOMS.size();
    }

    static void clear() {
        BOOMS.clear();
    }
}
