package com.axther.heros.core.client.flight;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightRegistry;
import com.axther.heros.core.flight.FlightStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Flight sound. Under the flier: a rushing-wind bed that swells and brightens with speed, a whistle that joins it as
 * a dive steepens, and a tonal layer that tells the sources apart (a kinetic hum for Sorcery that climbs with the
 * surge, a slow shimmer for a levitation or a spirit, a cold breath for the lich; winged fliers have their beats
 * instead). Other fliers carry their wind and tone. Every beat has a one-shot in several takes, chosen per source: a
 * bat squeaks and flutters down, the lich and a levitation settle without a thump. A timed or draining flight
 * falters audibly before it ends.
 */
public final class FlightAudio {
    private FlightAudio() {}

    enum Layer { WIND, DIVE, TONE }

    private static @Nullable FlierLoop wind, dive, tone;
    /** Other fliers whose wind and tone are voiced at once (the nearest): each loop holds one of the game's channels. */
    static final int VOICED_FLIERS = 3;
    private static final Map<Integer, FlierLoop> REMOTE_WIND = new HashMap<>();
    private static final Map<Integer, FlierLoop> REMOTE_TONE = new HashMap<>();
    private static final Map<Integer, Integer> SQUEAK_COOLDOWN = new HashMap<>();
    /** Fliers that whooshed past lately (ticks left before they can again). */
    private static final Map<Integer, Integer> PASS_COOLDOWN = new HashMap<>();
    /** Each near flier's predicted ticks to its closest approach last tick (a pass-by starts only on entering the lead). */
    private static final Map<Integer, Double> PASS_TC = new HashMap<>();
    /** The pass-by take peaks at its middle: start it this many ticks before the closest approach. */
    static final int PASS_LEAD = 10;
    /** The warning beat last played for this end time (each end warns at its start and once more a second out). */
    private static long warnedFor;
    private static int warnStage;

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer me = mc.player;
        if (me == null || mc.level == null) return;
        double vol = FlightClientConfig.get(FlightClientConfig.WIND_VOLUME);
        ResourceLocation mine = FlightPoses.INSTANCE.source(me.getId());
        if (FlightPoses.localFlying() && vol > 0) {
            if (wind == null || wind.isStopped()) wind = play(mc, new FlierLoop(SoundEvents.ELYTRA_FLYING, me, true, Layer.WIND));
            // the whistle only exists while the body is tipped into a dive (it lets its channel go when level again)
            if (!FlightService.HERO.equals(mine) && (dive == null || dive.isStopped()) && FlightPoses.INSTANCE.pose(me.getId(), 1f).pitch() > 100f) {
                dive = play(mc, new FlierLoop(FlightRegistry.DIVE.get(), me, true, Layer.DIVE));
            }
            SoundEvent t = toneOf(mine);
            if (t == null && tone != null) tone.fadeOut();
            if (t != null && (tone == null || tone.isStopped() || !tone.getLocation().equals(t.getLocation()))) {
                if (tone != null) tone.fadeOut();
                tone = play(mc, new FlierLoop(t, me, true, Layer.TONE));
            }
        }
        // other fliers carry their own wind once they move with some speed, and their tone; only the nearest few are
        // voiced (each loop holds a sound channel), and a flier who drops out of the nearest lets its loops fade
        List<Player> near = new ArrayList<>();
        for (Player p : mc.level.players()) {
            if (p != me && p.distanceToSqr(me) <= 40 * 40 && FlightPoses.INSTANCE.pose(p.getId(), 1f).active()) near.add(p);
        }
        near.sort(Comparator.comparingDouble(p -> p.distanceToSqr(me)));
        Set<Integer> voiced = new HashSet<>();
        for (int i = 0; i < Math.min(VOICED_FLIERS, near.size()); i++) voiced.add(near.get(i).getId());
        REMOTE_WIND.forEach((id, loop) -> {
            if (!voiced.contains(id)) loop.fadeOut();
        });
        REMOTE_TONE.forEach((id, loop) -> {
            if (!voiced.contains(id)) loop.fadeOut();
        });
        for (Player p : near) {
            if (!voiced.contains(p.getId())) continue;
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            if (pose.speed01() >= 0.3f && !REMOTE_WIND.containsKey(p.getId())) {
                REMOTE_WIND.put(p.getId(), play(mc, new FlierLoop(SoundEvents.ELYTRA_FLYING, p, false, Layer.WIND)));
            }
            SoundEvent t = toneOf(FlightPoses.INSTANCE.source(p.getId()));
            if (t != null && !REMOTE_TONE.containsKey(p.getId())) REMOTE_TONE.put(p.getId(), play(mc, new FlierLoop(t, p, false, Layer.TONE)));
        }
        REMOTE_WIND.values().removeIf(FlierLoop::isStopped);
        REMOTE_TONE.values().removeIf(FlierLoop::isStopped);
        passBys(me);
        squeaks(mc);
        warning(me);
    }

    private static FlierLoop play(Minecraft mc, FlierLoop loop) {
        mc.getSoundManager().play(loop);
        return loop;
    }

    /** The tonal layer of a source, or null for winged and plain fliers. */
    static @Nullable SoundEvent toneOf(ResourceLocation src) {
        if (FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src)) return FlightRegistry.HUM_LEVITATION.get();
        if (FlightService.LICH.equals(src)) return FlightRegistry.BREATH_LICH.get();
        return null;
    }

    /**
     * A fast flier about to pass within six blocks whooshes by once: the closest approach is predicted from the two
     * bodies' relative motion, and the pass-by take (a rush that peaks at its middle, its pitch falling through the peak)
     * starts {@link #PASS_LEAD} ticks before it, on a sound bound to the flier so it moves with it. The wind loop alone
     * has no moment of passing.
     */
    private static void passBys(LocalPlayer me) {
        PASS_COOLDOWN.replaceAll((id, t) -> t - 1);
        PASS_COOLDOWN.values().removeIf(t -> t <= 0);
        Minecraft mc = Minecraft.getInstance();
        Vec3 mine = new Vec3(me.getX() - me.xo, me.getY() - me.yo, me.getZ() - me.zo);
        Set<Integer> seen = new HashSet<>();
        // watched out to 96 blocks (not just the voiced 40): two fliers closing head-on at the highest speed limit
        // (8 blocks a tick between them) are seen before they enter the 10-tick lead
        for (Player p : mc.level.players()) {
            if (p == me || p.distanceToSqr(me) > 96 * 96 || !FlightPoses.INSTANCE.pose(p.getId(), 1f).active()) continue;
            seen.add(p.getId());
            Vec3 rel = p.position().subtract(me.position());
            Vec3 v = new Vec3(p.getX() - p.xo, p.getY() - p.yo, p.getZ() - p.zo).subtract(mine);
            double vv = v.lengthSqr();
            double tc = vv < 0.04 ? Double.MAX_VALUE : -rel.dot(v) / vv;
            Double before = PASS_TC.put(p.getId(), tc);
            if (PASS_COOLDOWN.containsKey(p.getId()) || FlightPoses.INSTANCE.pose(p.getId(), 1f).speed01() <= 0.7f) continue;
            // entering the lead window this tick: it was further out last tick (a flier first seen already close is let be)
            if (tc < 0 || tc > PASS_LEAD || before == null || before <= PASS_LEAD) continue;
            double closest = rel.add(v.scale(tc)).length();
            if (closest > 6.0) continue;
            float close = (float) (1 - closest / 6.0);
            mc.getSoundManager().play(new EntityBoundSoundInstance(FlightRegistry.PASS_BY.get(), SoundSource.PLAYERS,
                    0.35f + 0.5f * close, vary(p, 1f), p, p.getRandom().nextLong()));
            PASS_COOLDOWN.put(p.getId(), 40);
        }
        PASS_TC.keySet().retainAll(seen);
    }

    /** A bat squeaks now and then in a hard turn. */
    private static void squeaks(Minecraft mc) {
        SQUEAK_COOLDOWN.replaceAll((id, t) -> t - 1);
        SQUEAK_COOLDOWN.values().removeIf(t -> t <= 0);
        for (Player p : mc.level.players()) {
            if (!FlightService.BAT.equals(FlightPoses.INSTANCE.source(p.getId())) || SQUEAK_COOLDOWN.containsKey(p.getId())) continue;
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            if (pose.active() && Math.abs(pose.bank()) > 42f && p.getRandom().nextFloat() < 0.08f) {
                squeak(p, 0.55f);
                SQUEAK_COOLDOWN.put(p.getId(), 50 + p.getRandom().nextInt(60));
            }
        }
    }

    /** The falter: when a timed or draining flight enters its last seconds, and once more a second before it ends. */
    private static void warning(LocalPlayer me) {
        FlightData d = FlightManager.data(me);
        if (d.endsAt <= 0 || !d.active()) {
            warnedFor = 0;
            return;
        }
        long left = d.endsAt - me.level().getGameTime();
        if (warnedFor != d.endsAt) {
            long moved = d.endsAt - warnedFor;
            // a new warning, or an end that came sooner, falters again; an end that moved later (the flier let go of the
            // surge) keeps its stage, and only the last-second falter can play again before the new end
            if (warnedFor == 0 || moved < -10) warnStage = 0;
            else if (moved > 10 && warnStage == 2) warnStage = 1;
            warnedFor = d.endsAt;
        }
        if (warnStage == 0) {
            warnStage = 1;
            at(me, FlightRegistry.WARN.get(), 0.85f, 1f);
        } else if (warnStage == 1 && left <= 20) {
            warnStage = 2;
            at(me, FlightRegistry.WARN.get(), 0.95f, 0.92f);
        }
    }

    /**
     * A loop bound to a flier. Wind: volume and pitch follow speed. Dive: joins as the body tips past flat at speed.
     * Tone: the source's own layer, steady in a hover, rising with speed (and for Sorcery with the surge).
     */
    static final class FlierLoop extends AbstractTickableSoundInstance {
        private final Player flier;
        private final boolean local;
        private final Layer layer;
        private float level;
        private boolean fading;
        private int age;

        FlierLoop(SoundEvent event, Player flier, boolean local, Layer layer) {
            super(event, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.flier = flier;
            this.local = local;
            this.layer = layer;
            this.looping = true;
            this.delay = 0;
            this.volume = 0.001f;
            this.relative = local;
            this.attenuation = local ? Attenuation.NONE : Attenuation.LINEAR;
            if (local) {
                this.x = this.y = this.z = 0;
            }
        }

        void fadeOut() {
            fading = true;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            age++;
            boolean flying = !fading && (local ? FlightPoses.localFlying() : FlightPoses.INSTANCE.pose(flier.getId(), 1f).active());
            // the dive whistle also lets its channel go once it has faded out in level flight
            boolean idleDive = layer == Layer.DIVE && level < 0.01f && FlightPoses.INSTANCE.pose(flier.getId(), 1f).pitch() < 95f;
            if (flier.level() != Minecraft.getInstance().level || flier.isRemoved() || (!flying && level < 0.01f) || (fading && level < 0.01f) || (idleDive && age > 20)) {
                stop();
                return;
            }
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(flier.getId(), 1f);
            ResourceLocation src = FlightPoses.INSTANCE.source(flier.getId());
            float speed = pose.speed01();
            float target, pitchNow;
            switch (layer) {
                case DIVE -> {
                    float steep = Mth.clamp((pose.pitch() - 100f) / 50f, 0f, 1f);
                    target = flying ? steep * (0.25f + 0.6f * speed) : 0f;
                    pitchNow = 0.9f + speed * 0.35f;
                }
                case TONE -> {
                    // how far toward cruise, and how far past it into a surge (the layer was designed on these ranges)
                    FlightProfile prof = FlightProfile.of(src);
                    float cruise = Mth.clamp(speed * (float) (Math.max(prof.cruise(), prof.surge()) / Math.max(0.05, prof.cruise())), 0f, 1f);
                    if (FlightService.LICH.equals(src)) {
                        // a cold breath, barely tracking speed; each lich a little detuned so two never phase
                        target = 0.4f + 0.3f * cruise;
                        pitchNow = 0.9f + 0.1f * cruise + ((flier.getId() * 0x9E3779B9) >>> 28) / 15f * 0.05f;
                    } else {
                        // a shimmer: a levitation near its written pitch, a spirit higher and thinner
                        target = 0.4f + 0.2f * cruise;
                        pitchNow = FlightService.ASTRAL.equals(src) ? 1.2f + 0.1f * cruise : 0.95f + 0.15f * cruise;
                    }
                    if (!flying) target = 0f;
                }
                default -> {
                    target = flying ? Mth.clamp((speed - 0.035f) * 1.15f, 0f, 1f) : 0f;
                    pitchNow = 0.75f + speed * 0.5f;
                }
            }
            level += (target - level) * (target > level ? 0.18f : 0.08f);
            float vol = (float) FlightClientConfig.get(FlightClientConfig.WIND_VOLUME);
            this.volume = level * vol * (local ? 0.85f : 0.55f);
            this.pitch = pitchNow;
            if (!local) {
                this.x = flier.getX();
                this.y = flier.getY() + 1;
                this.z = flier.getZ();
            }
        }
    }

    // ------------------------------------------------------------------ one-shots

    private static void at(Player p, SoundEvent e, float volume, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        mc.level.playLocalSound(p.getX(), p.getY() + 0.5, p.getZ(), e, SoundSource.PLAYERS, volume, pitch, false);
    }

    private static float vary(Player p, float base) {
        return base * (0.94f + p.getRandom().nextFloat() * 0.12f);
    }

    /** The launch, voiced per source: a thump and rush for Sorcery, a lighter lift for a float, a squeak for a bat. */
    public static void takeoff(Player p, ResourceLocation src) {
        if (FlightService.HERO.equals(src)) {
            at(p, FlightRegistry.HERO_LAUNCH.get(), 0.95f, vary(p, 1f));
            return;
        }
        // pitched close to 1 so the take's apex swell still lands near the top of the rise
        if (FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src)) {
            at(p, FlightRegistry.TAKEOFF.get(), 0.45f, vary(p, 1.12f));
        } else if (FlightService.LICH.equals(src)) {
            at(p, FlightRegistry.TAKEOFF.get(), 0.6f, vary(p, 0.88f));
        } else if (FlightService.BAT.equals(src)) {
            at(p, FlightRegistry.TAKEOFF.get(), 0.55f, vary(p, 1.2f));
            squeak(p, 0.65f);
        } else if (FlightService.BIRD.equals(src)) {
            at(p, FlightRegistry.TAKEOFF.get(), 0.6f, vary(p, 1.1f));
            at(p, FlightRegistry.FEATHER.get(), 0.6f, vary(p, 0.9f));
        } else {
            at(p, FlightRegistry.TAKEOFF.get(), 0.9f, vary(p, 1f));
        }
    }

    /** Touchdown, voiced per source: earth for the heavy, a settle for floats and the lich, a flutter for wings. */
    public static void land(Player p, ResourceLocation src, boolean hard, float strength) {
        if (FlightService.LEVITATION.equals(src) || FlightService.LICH.equals(src) || FlightService.ASTRAL.equals(src)) {
            at(p, FlightRegistry.SETTLE.get(), 0.6f + strength * 0.2f, vary(p, FlightService.LICH.equals(src) ? 0.85f : 1.05f));
            return;
        }
        if (FlightService.BAT.equals(src) || FlightService.BIRD.equals(src)) {
            // the wing's snap and the touchdown's crack land a beat apart: the wing sits under it
            at(p, FlightService.BAT.equals(src) ? FlightRegistry.FLAP.get() : FlightRegistry.FEATHER.get(), 0.45f, vary(p, 0.95f));
            at(p, FlightRegistry.LAND.get(), 0.35f + strength * 0.2f, vary(p, 1.2f));
            if (FlightService.BAT.equals(src)) squeak(p, 0.5f);
            return;
        }
        if (FlightService.HERO.equals(src)) {
            SoundEvent cue = hard ? FlightRegistry.HERO_NOVA.get()
                    : strength > 0.42f ? FlightRegistry.HERO_BRACE.get() : FlightRegistry.HERO_TOUCH.get();
            at(p, cue, Math.min(1.25f, 0.48f + strength * 0.5f), vary(p, 1f));
            var ground = p.getOnPos();
            var state = p.level().getBlockState(ground);
            if (!state.isAir() && state.getFluidState().isEmpty()) {
                var material = state.getSoundType(p.level(), ground, p);
                at(p, material.getFallSound(), Math.min(0.65f, 0.2f + 0.28f * strength), vary(p, hard ? 0.81f : 1.05f));
            }
            return;
        }
        if (hard) at(p, FlightRegistry.LAND_HARD.get(), Math.min(1.2f, 0.7f + strength * 0.3f), vary(p, 1f));
        else at(p, FlightRegistry.LAND.get(), 0.55f + strength * 0.3f, vary(p, 1f));
    }

    public static void squeak(Player p, float volume) {
        at(p, FlightRegistry.SQUEAK.get(), volume, vary(p, 1f));
    }

    public static void surgeStart(Player p) {
        at(p, FlightRegistry.SURGE.get(), 0.8f, vary(p, 1f));
    }

    static void burst(ClientLevel level, Vec3 at, int tier, boolean manual, boolean local) {
        float pitch = 1.13f - tier * 0.1f - (manual ? 0.08f : 0) + level.random.nextFloat() * 0.03f;
        float volume = 0.16f + tier * 0.04f;
        SoundEvent sound = FlightRegistry.BURST.get();
        if (local) {
            Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(sound.getLocation(),
                    SoundSource.PLAYERS, volume, pitch, level.random, false, 0,
                    SoundInstance.Attenuation.NONE, 0, 0, 0, true));
        } else {
            level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
        }
    }

    public static void crash(Player p, float strength) {
        at(p, FlightRegistry.CRASH.get(), Math.min(1.2f, 0.6f + strength * 0.4f), vary(p, 1f));
    }

    private static final Map<Integer, Integer> RELEASED = new HashMap<>();

    /** Setting down by choice: the weight returns. */
    public static void release(Player p) {
        RELEASED.put(p.getId(), p.tickCount);
        at(p, FlightRegistry.RELEASE.get(), 0.8f, vary(p, 1f));
    }

    static boolean releasedRecently(Player p) {
        Integer at = RELEASED.get(p.getId());
        return at != null && p.tickCount - at >= 0 && p.tickCount - at < 10;
    }

    public static void fade(Player p) {
        at(p, FlightRegistry.FADE.get(), 0.8f, vary(p, 1f));
    }

    public static void style(Player p, FlightStyle next) {
        at(p, FlightRegistry.STYLE.get(), 0.6f, next == FlightStyle.SWAY ? 0.9f : 1.12f);
    }

    /** One wing beat (the downstroke) of a bat or a bird. */
    public static void flap(Player p, FlightProfile prof, float effort) {
        SoundEvent e = FlightService.BIRD.equals(prof.id()) ? FlightRegistry.FEATHER.get() : FlightRegistry.FLAP.get();
        float vol = (p == Minecraft.getInstance().player ? 0.32f : 0.45f) * effort;
        at(p, e, vol, vary(p, FlightService.BAT.equals(prof.id()) ? 1.15f : 1f));
    }

    public static void reset() {
        wind = dive = tone = null;
        REMOTE_WIND.clear();
        REMOTE_TONE.clear();
        SQUEAK_COOLDOWN.clear();
        PASS_COOLDOWN.clear();
        PASS_TC.clear();
        RELEASED.clear();
        warnedFor = 0;
    }
}
