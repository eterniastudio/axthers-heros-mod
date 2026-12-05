package com.axther.heros.core.client.power;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.PowerPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * A big front seen from far away (past the range spells are drawn at): one strong silhouette on the horizon (a column
 * of the power's light, drawn as world geometry so it needs no shader), and the boom, the shake and a gust of grit when
 * the front really reaches this player, timed from the server's start tick. A player who arrives late hears it only if
 * the front has not passed them yet. Fronts belong to the world they were sent in.
 */
public final class Distant {
    private Distant() {}

    private static final class Seen {
        final PowerPayloads.Front msg;
        final ClientLevel level;
        boolean arrived;

        Seen(PowerPayloads.Front msg, ClientLevel level) {
            this.msg = msg;
            this.level = level;
        }
    }

    private static final List<Seen> FRONTS = new ArrayList<>();
    /** For the test harness: fronts heard arriving, and when the last arrived against when it was due (game ticks). */
    private static int arrivals;
    private static long lastArrivedAt = -1, lastDueAt = -1;

    public static void onFront(PowerPayloads.Front msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (Seen s : FRONTS) if (s.msg.id() == msg.id()) return;
        if (FRONTS.size() < 16) FRONTS.add(new Seen(msg, mc.level));
    }

    static boolean hasMarks() {
        return !FRONTS.isEmpty();
    }

    private static Vec3 ear() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    static void tick(ClientLevel level) {
        long now = level.getGameTime();
        FRONTS.removeIf(s -> {
            if (s.level != level) return true;
            float age = now - s.msg.start();
            double dist = ear().distanceTo(s.msg.at());
            double front = age * Blast.WAVE_SPEED;
            if (!s.arrived && front >= dist && dist <= s.msg.reach() + 32) {
                s.arrived = true;
                // a front that passed before this player came into reach is not replayed
                if (front - dist < Blast.WAVE_SPEED * 3) {
                    arrive(level, s, (float) dist);
                    arrivals++;
                    lastArrivedAt = now;
                    lastDueAt = s.msg.start() + (long) Math.ceil(dist / Blast.WAVE_SPEED);
                }
            }
            return age > Blast.arrival(s.msg.reach()) + 60;
        });
    }

    private static void arrive(ClientLevel level, Seen s, float dist) {
        float k = (float) Math.pow(Mth.clamp(1f - dist / (s.msg.reach() * 1.1f), 0f, 1f), 0.8);
        Vec3 ear = ear();
        level.playLocalSound(ear.x, ear.y, ear.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.6f + 2.4f * k, 0.5f, false);
        level.playLocalSound(ear.x, ear.y, ear.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.PLAYERS, 0.5f + 1.5f * k, 0.45f, false);
        ClientFx.addShake((0.2f + 0.8f * k) * PowerClientConfig.shake(), 20 + Math.round(30 * k));
        Vec3 away = ear.subtract(s.msg.at()).multiply(1, 0, 1);
        away = away.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : away.normalize();
        for (int i = 0; i < SpellFx.count(30 * k + 6); i++) {
            Vec3 p = ear.add((level.random.nextDouble() - 0.5) * 16, (level.random.nextDouble() - 0.6) * 6, (level.random.nextDouble() - 0.5) * 16).subtract(away.scale(8));
            SpellFx.particle(level, i % 3 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, p, away.scale(1.0 + 1.4 * k).add(0, 0.05, 0));
        }
    }

    /** The silhouette on the horizon: a column of the power's light where it went off, fading over a few seconds. */
    static void marks(ClientLevel level, long now, float pt) {
        for (Seen s : FRONTS) {
            if (s.level != level) continue;
            float age = now - s.msg.start() + pt;
            float k = 1 - SpellFx.ramp(age, 20, 120);
            if (k <= 0) continue;
            float h = 30 + s.msg.size() * 2.5f;
            int rgb = s.msg.power().color;
            Vec3 base = s.msg.at();
            WorldMarks.line(true, base, base.add(0, h, 0), 3f + s.msg.size() * 0.15f, WorldMarks.argb(0.5f * k, rgb), WorldMarks.argb(0, rgb));
            WorldMarks.line(true, base, base.add(0, h * 0.6, 0), 1f, WorldMarks.argb(0.9f * k, 0xFFFFFF), WorldMarks.argb(0, 0xFFFFFF));
        }
    }

    /** Fronts this client knows of, and how many have arrived (for the test harness). */
    public static int known() {
        return FRONTS.size();
    }

    public static int arrivals() {
        return arrivals;
    }

    /** How many ticks late (positive) or early the last arrival was against the front's real travel time. */
    public static long lastLateness() {
        return lastArrivedAt < 0 ? Long.MIN_VALUE : lastArrivedAt - lastDueAt;
    }

    static void clear() {
        FRONTS.clear();
    }
}
