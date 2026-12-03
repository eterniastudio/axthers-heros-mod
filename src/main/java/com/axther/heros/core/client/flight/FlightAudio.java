package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightRegistry;
import com.axther.heros.core.flight.FlightStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Flight sound. Around the local flier, up to four looped layers, each faded in and out so none ever starts or stops
 * at volume (no clicks):
 * <ul>
 * <li>{@code BED}: the rushing wind, swelling and brightening with speed.</li>
 * <li>{@code RUSH}: a second, harder wind that only joins at surge speeds and under a boom.</li>
 * <li>{@code DIVE}: a whistle that rises as a dive steepens.</li>
 * <li>{@code TONE}: the source's voice (a kinetic hum under a hero's surge, a shimmer for a float, a breath for the
 * lich); winged fliers have their beats instead.</li>
 * </ul>
 * The local layers lean into the ear on the inside of a banked turn. Other fliers carry their own wind and tone (the
 * nearest few, as each loop holds a sound channel), and whoosh once as they pass close.
 */
public final class FlightAudio {
    private FlightAudio() {}

    enum Layer { BED, RUSH, DIVE, TONE }

    /** How flight sounds differ by source. */
    private enum Voice {
        HERO, FLOAT, LICH, BAT, BIRD, PLAIN;

        static Voice of(@Nullable ResourceLocation src) {
            if (FlightService.HERO.equals(src)) return HERO;
            if (FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src)) return FLOAT;
            if (FlightService.LICH.equals(src)) return LICH;
            if (FlightService.BAT.equals(src)) return BAT;
            if (FlightService.BIRD.equals(src)) return BIRD;
            return PLAIN;
        }
    }

    /** Other fliers voiced at once (the nearest): each loop holds one of the game's channels. */
    static final int VOICED_FLIERS = 3;
    private static final double VOICED_RANGE = 40, WATCH_RANGE = 96;
    /** The pass-by take peaks at its middle: start it this many ticks before the closest approach. */
    static final int PASS_LEAD = 10;
    private static final double PASS_DISTANCE = 6;
    /** Below this a fading loop is silent enough to stop. */
    private static final float SILENT = 0.004f;

    private static final Map<Layer, FlierLoop> LOCAL = new EnumMap<>(Layer.class);
    private static final Map<Integer, FlierLoop> REMOTE_WIND = new HashMap<>();
    private static final Map<Integer, FlierLoop> REMOTE_TONE = new HashMap<>();
    private static final Map<Integer, Integer> SQUEAK_COOLDOWN = new HashMap<>();
    private static final Map<Integer, Integer> PASS_COOLDOWN = new HashMap<>();
    /** Each near flier's predicted ticks to its closest approach last tick (a pass-by starts only on entering the lead). */
    private static final Map<Integer, Double> PASS_TC = new HashMap<>();
    private static final Map<Integer, Integer> RELEASED = new HashMap<>();
    /** The end time last warned for, and how far the warning got (0 none, 1 first falter, 2 last second). */
    private static long warnedFor;
    private static int warnStage;

    // ------------------------------------------------------------------ loops

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer me = mc.player;
        if (me == null || mc.level == null) return;
        localLayers(mc, me);
        remoteLayers(mc, me);
        LOCAL.values().removeIf(FlierLoop::isStopped);
        passBys(mc, me);
        squeaks(mc);
        warning(me);
    }

    private static void localLayers(Minecraft mc, LocalPlayer me) {
        if (!FlightPoses.localFlying() || FlightClientConfig.get(FlightClientConfig.WIND_VOLUME) <= 0) return;
        ResourceLocation src = FlightPoses.INSTANCE.source(me.getId());
        Voice voice = Voice.of(src);
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(me.getId(), 1f);
        ensure(mc, Layer.BED, SoundEvents.ELYTRA_FLYING, me, true);
        FlightProfile prof = FlightController.profile();
        if (prof != null && prof.canSurge() && (pose.speed01() > 0.4f || Aerobatics.boostIntensity() > 0f)) {
            ensure(mc, Layer.RUSH, FlightRegistry.WIND.get(), me, true);
        }
        if (pose.pitch() > 100f && pose.speed01() > 0.2f) ensure(mc, Layer.DIVE, FlightRegistry.DIVE.get(), me, true);
        SoundEvent tone = toneOf(voice);
        FlierLoop current = LOCAL.get(Layer.TONE);
        if (current != null && (tone == null || !current.getLocation().equals(tone.getLocation()))) current.fadeOut();
        if (tone != null && wantsTone(voice, pose, true)) ensure(mc, Layer.TONE, tone, me, true);
    }

    private static void ensure(Minecraft mc, Layer layer, SoundEvent event, Player flier, boolean local) {
        FlierLoop loop = LOCAL.get(layer);
        if (loop != null && !loop.isStopped() && !loop.fading && loop.getLocation().equals(event.getLocation())) return;
        if (loop != null && !loop.isStopped()) return; // let the old one fade out first
        LOCAL.put(layer, play(mc, new FlierLoop(event, flier, local, layer)));
    }

    /**
     * Other fliers carry their wind once they move with some speed, and their tone; only the nearest few are voiced,
     * and a flier who drops out of the nearest lets its loops fade.
     */
    private static void remoteLayers(Minecraft mc, LocalPlayer me) {
        List<Player> near = new ArrayList<>();
        for (Player p : mc.level.players()) {
            if (p != me && p.distanceToSqr(me) <= VOICED_RANGE * VOICED_RANGE && FlightPoses.INSTANCE.pose(p.getId(), 1f).active()) near.add(p);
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
                REMOTE_WIND.put(p.getId(), play(mc, new FlierLoop(SoundEvents.ELYTRA_FLYING, p, false, Layer.BED)));
            }
            Voice voice = Voice.of(FlightPoses.INSTANCE.source(p.getId()));
            SoundEvent tone = toneOf(voice);
            if (tone != null && wantsTone(voice, pose, false) && !REMOTE_TONE.containsKey(p.getId())) {
                REMOTE_TONE.put(p.getId(), play(mc, new FlierLoop(tone, p, false, Layer.TONE)));
            }
        }
        REMOTE_WIND.values().removeIf(FlierLoop::isStopped);
        REMOTE_TONE.values().removeIf(FlierLoop::isStopped);
    }

    private static FlierLoop play(Minecraft mc, FlierLoop loop) {
        mc.getSoundManager().play(loop);
        return loop;
    }

    private static @Nullable SoundEvent toneOf(Voice voice) {
        return switch (voice) {
            case HERO -> FlightRegistry.HUM_SORCERY.get();
            case FLOAT -> FlightRegistry.HUM_LEVITATION.get();
            case LICH -> FlightRegistry.BREATH_LICH.get();
            default -> null;
        };
    }

    /** The hero's hum exists only while surging or booming; the other voices sound for the whole flight. */
    private static boolean wantsTone(Voice voice, FlightView.Pose pose, boolean local) {
        if (voice != Voice.HERO) return true;
        return pose.mode() == FlightView.Mode.SURGE || (local && (FlightController.BODY.surge > 0.05f || Aerobatics.boostIntensity() > 0f));
    }

    /**
     * A fast flier about to pass within six blocks whooshes by once: the closest approach is predicted from the two
     * bodies' relative motion, and the pass-by take starts {@link #PASS_LEAD} ticks before it, bound to the flier so
     * it moves with it.
     */
    private static void passBys(Minecraft mc, LocalPlayer me) {
        PASS_COOLDOWN.replaceAll((id, t) -> t - 1);
        PASS_COOLDOWN.values().removeIf(t -> t <= 0);
        Vec3 mine = me.position().subtract(me.xo, me.yo, me.zo);
        Set<Integer> seen = new HashSet<>();
        // watched well beyond the voiced range: two fliers closing head-on at top speed are seen before the lead
        for (Player p : mc.level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            if (p == me || p.distanceToSqr(me) > WATCH_RANGE * WATCH_RANGE || !pose.active()) continue;
            seen.add(p.getId());
            Vec3 rel = p.position().subtract(me.position());
            Vec3 v = p.position().subtract(p.xo, p.yo, p.zo).subtract(mine);
            double vv = v.lengthSqr();
            double tc = vv < 0.04 ? Double.MAX_VALUE : -rel.dot(v) / vv;
            Double before = PASS_TC.put(p.getId(), tc);
            if (PASS_COOLDOWN.containsKey(p.getId()) || pose.speed01() <= 0.7f) continue;
            // entering the lead window this tick (a flier first seen already close is let be)
            if (tc < 0 || tc > PASS_LEAD || before == null || before <= PASS_LEAD) continue;
            double closest = rel.add(v.scale(tc)).length();
            if (closest > PASS_DISTANCE) continue;
            float close = (float) (1 - closest / PASS_DISTANCE);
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
            if (Voice.of(FlightPoses.INSTANCE.source(p.getId())) != Voice.BAT || SQUEAK_COOLDOWN.containsKey(p.getId())) continue;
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
            // an end that came sooner falters again; one that moved later keeps its stage (only the last second replays)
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

    /** A looped layer bound to a flier. Volume and pitch glide toward their targets every tick. */
    static final class FlierLoop extends AbstractTickableSoundInstance {
        /** Per-tick share of the gap closed when swelling and when dying away (slow release, no zipper noise). */
        private static final float ATTACK = 0.18f, RELEASE = 0.08f, PITCH_GLIDE = 0.2f;
        /** Ticks a layer may idle silent before it gives its channel back. */
        private static final int IDLE_LIMIT = 30;

        private final Player flier;
        private final boolean local;
        private final Layer layer;
        private final float detune;
        private float level, pan;
        private boolean fading;
        private int silentTicks;

        FlierLoop(SoundEvent event, Player flier, boolean local, Layer layer) {
            super(event, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.flier = flier;
            this.local = local;
            this.layer = layer;
            // each flier a little detuned, so two of the same loop never phase into a drone
            this.detune = 1f + (((flier.getId() * 0x9E3779B9) >>> 28) / 15f - 0.5f) * 0.04f;
            this.looping = true;
            this.delay = 0;
            this.volume = 0f;
            this.pitch = 1f;
            this.relative = local;
            this.attenuation = local ? Attenuation.NONE : Attenuation.LINEAR;
            if (local) this.x = this.y = this.z = 0;
            else place();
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
            if (flier.isRemoved() || flier.level() != Minecraft.getInstance().level) {
                stop();
                return;
            }
            boolean flying = !fading && (local ? FlightPoses.localFlying() : FlightPoses.INSTANCE.pose(flier.getId(), 1f).active());
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(flier.getId(), 1f);
            float target = flying ? target(pose) : 0f;
            level += (target - level) * (target > level ? ATTACK : RELEASE);
            silentTicks = level < SILENT && target < SILENT ? silentTicks + 1 : 0;
            if ((!flying && level < SILENT) || silentTicks > IDLE_LIMIT) {
                stop();
                return;
            }
            float vol = (float) FlightClientConfig.get(FlightClientConfig.WIND_VOLUME);
            this.volume = level * vol * (local ? 0.85f : 0.55f);
            this.pitch += (Mth.clamp(pitch(pose) * detune, 0.5f, 2f) - this.pitch) * PITCH_GLIDE;
            if (local) {
                // lean into the ear on the inside of the turn: a small offset ahead keeps the pan partial
                pan += (Mth.clamp(pose.bank() / 60f, -1f, 1f) * panShare() - pan) * 0.15f;
                this.x = pan;
                this.z = -1;
            } else {
                place();
            }
        }

        private void place() {
            this.x = flier.getX();
            this.y = flier.getY() + 1;
            this.z = flier.getZ();
        }

        private float panShare() {
            return switch (layer) {
                case RUSH -> 0.5f;
                case BED, DIVE -> 0.35f;
                case TONE -> 0f;
            };
        }

        private float target(FlightView.Pose pose) {
            float speed = pose.speed01();
            float boost = local ? Aerobatics.boostIntensity() : 0f;
            return switch (layer) {
                case BED -> Mth.clamp((speed - 0.035f) * 1.15f, 0f, 1f);
                case RUSH -> {
                    float surge = local ? FlightController.BODY.surge : 0f;
                    float fast = smooth((speed - 0.45f) / 0.5f);
                    yield Mth.clamp(0.55f * fast + 0.2f * surge + 0.45f * boost, 0f, 0.9f);
                }
                case DIVE -> {
                    float steep = Mth.clamp((pose.pitch() - 100f) / 50f, 0f, 1f);
                    float share = Voice.of(source()) == Voice.HERO ? 0.7f : 1f;
                    yield steep * (0.25f + 0.6f * speed) * share;
                }
                case TONE -> toneLevel(pose, speed, boost);
            };
        }

        private float toneLevel(FlightView.Pose pose, float speed, float boost) {
            ResourceLocation src = source();
            return switch (Voice.of(src)) {
                case HERO -> {
                    float surge = local ? FlightController.BODY.surge : pose.mode() == FlightView.Mode.SURGE ? 0.6f : 0f;
                    yield Mth.clamp(0.3f * surge + 0.35f * boost, 0f, 0.5f);
                }
                case LICH -> 0.4f + 0.3f * cruiseShare(src, speed);
                default -> 0.4f + 0.2f * cruiseShare(src, speed);
            };
        }

        private float pitch(FlightView.Pose pose) {
            float speed = pose.speed01();
            return switch (layer) {
                case BED -> 0.75f + speed * 0.5f;
                case RUSH -> 0.8f + speed * 0.35f + (local ? Aerobatics.boostIntensity() * 0.12f : 0f);
                case DIVE -> 0.9f + speed * 0.35f;
                case TONE -> {
                    ResourceLocation src = source();
                    float cruise = cruiseShare(src, speed);
                    yield switch (Voice.of(src)) {
                        case HERO -> 0.85f + (local ? FlightController.BODY.surge * 0.25f + Aerobatics.boostIntensity() * 0.15f : 0.2f);
                        case LICH -> 0.9f + 0.1f * cruise;
                        default -> FlightService.ASTRAL.equals(src) ? 1.2f + 0.1f * cruise : 0.95f + 0.15f * cruise;
                    };
                }
            };
        }

        private ResourceLocation source() {
            return FlightPoses.INSTANCE.source(flier.getId());
        }

        /** How far toward cruise the flier is (the tones were designed on this range, not on the surge). */
        private static float cruiseShare(ResourceLocation src, float speed01) {
            FlightProfile prof = FlightProfile.of(src);
            return Mth.clamp(speed01 * (float) (Math.max(prof.cruise(), prof.surge()) / Math.max(0.05, prof.cruise())), 0f, 1f);
        }

        private static float smooth(float t) {
            t = Mth.clamp(t, 0f, 1f);
            return t * t * (3 - 2 * t);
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

    /** The launch, voiced per source; pitched close to 1 so the take's swell lands near the top of the rise. */
    public static void takeoff(Player p, ResourceLocation src) {
        switch (Voice.of(src)) {
            case HERO -> at(p, FlightRegistry.HERO_LAUNCH.get(), 0.95f, vary(p, 1f));
            case FLOAT -> at(p, FlightRegistry.TAKEOFF.get(), 0.45f, vary(p, 1.12f));
            case LICH -> at(p, FlightRegistry.TAKEOFF.get(), 0.6f, vary(p, 0.88f));
            case BAT -> {
                at(p, FlightRegistry.TAKEOFF.get(), 0.55f, vary(p, 1.2f));
                squeak(p, 0.65f);
            }
            case BIRD -> {
                at(p, FlightRegistry.TAKEOFF.get(), 0.6f, vary(p, 1.1f));
                at(p, FlightRegistry.FEATHER.get(), 0.6f, vary(p, 0.9f));
            }
            case PLAIN -> at(p, FlightRegistry.TAKEOFF.get(), 0.9f, vary(p, 1f));
        }
    }

    /** Touchdown, voiced per source: earth for the heavy, a settle for floats and the lich, a flutter for wings. */
    public static void land(Player p, ResourceLocation src, boolean hard, float strength) {
        switch (Voice.of(src)) {
            case FLOAT, LICH -> at(p, FlightRegistry.SETTLE.get(), 0.6f + strength * 0.2f,
                    vary(p, Voice.of(src) == Voice.LICH ? 0.85f : 1.05f));
            case BAT, BIRD -> {
                // the wing's snap and the touchdown's crack land a beat apart: the wing sits under it
                boolean bat = Voice.of(src) == Voice.BAT;
                at(p, bat ? FlightRegistry.FLAP.get() : FlightRegistry.FEATHER.get(), 0.45f, vary(p, 0.95f));
                at(p, FlightRegistry.LAND.get(), 0.35f + strength * 0.2f, vary(p, 1.2f));
                if (bat) squeak(p, 0.5f);
            }
            case HERO -> heroLanding(p, hard, strength);
            case PLAIN -> {
                if (hard) at(p, FlightRegistry.LAND_HARD.get(), Math.min(1.2f, 0.7f + strength * 0.3f), vary(p, 1f));
                else at(p, FlightRegistry.LAND.get(), 0.55f + strength * 0.3f, vary(p, 1f));
            }
        }
    }

    /** The hero's touch, brace or nova, with the ground's own fall sound underneath. */
    private static void heroLanding(Player p, boolean hard, float strength) {
        SoundEvent cue = hard ? FlightRegistry.HERO_NOVA.get() : strength > 0.42f ? FlightRegistry.HERO_BRACE.get() : FlightRegistry.HERO_TOUCH.get();
        at(p, cue, Math.min(1.25f, 0.48f + strength * 0.5f), vary(p, 1f));
        BlockPos ground = p.getOnPos();
        BlockState state = p.level().getBlockState(ground);
        if (state.isAir() || !state.getFluidState().isEmpty()) return;
        SoundType material = state.getSoundType(p.level(), ground, p);
        at(p, material.getFallSound(), Math.min(0.65f, 0.2f + 0.28f * strength), vary(p, hard ? 0.81f : 1.05f));
    }

    public static void squeak(Player p, float volume) {
        at(p, FlightRegistry.SQUEAK.get(), volume, vary(p, 1f));
    }

    public static void surgeStart(Player p) {
        at(p, FlightRegistry.SURGE.get(), 0.8f, vary(p, 1f));
    }

    /**
     * A sonic burst: the Warden's sonic boom, kept well under its vanilla loudness and pitched lower and heavier with each
     * tier, over the mod's own air crack. The pilot hears it in the head, everyone else at the ring. One call per boom:
     * the server sends one boom packet per event and nothing else plays it.
     */
    static void burst(ClientLevel level, Vec3 at, int tier, boolean manual, boolean local) {
        float pitch = 1.12f - tier * 0.08f - (manual ? 0.1f : 0) + level.random.nextFloat() * 0.04f;
        float boomVolume = manual ? 0.42f : 0.16f + tier * 0.06f;
        oneShot(level, at, SoundEvents.WARDEN_SONIC_BOOM, boomVolume, pitch, local);
        oneShot(level, at, FlightRegistry.BURST.get(), 0.08f + tier * 0.03f, pitch + 0.1f, local);
    }

    private static void oneShot(ClientLevel level, Vec3 at, SoundEvent sound, float volume, float pitch, boolean local) {
        if (local) {
            Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(sound.getLocation(),
                    SoundSource.PLAYERS, volume, pitch, level.random, false, 0,
                    SoundInstance.Attenuation.NONE, 0, 0, 0, true));
        } else {
            level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
        }
    }

    /** Breaking the surface on a dive: a fast splash, heavier the faster the entry. */
    public static void waterEntry(Player p, float strength) {
        at(p, SoundEvents.PLAYER_SPLASH_HIGH_SPEED, 0.35f + 0.45f * strength, vary(p, 1.05f - 0.15f * strength));
    }

    /** Bursting out of the water back into flight. */
    public static void waterExit(Player p) {
        at(p, SoundEvents.PLAYER_SPLASH, 0.55f, vary(p, 1.15f));
        at(p, FlightRegistry.HERO_LAUNCH.get(), 0.5f, vary(p, 1.1f));
    }

    public static void crash(Player p, float strength) {
        at(p, FlightRegistry.CRASH.get(), Math.min(1.2f, 0.6f + strength * 0.4f), vary(p, 1f));
    }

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
        Voice voice = Voice.of(prof.id());
        SoundEvent e = voice == Voice.BIRD ? FlightRegistry.FEATHER.get() : FlightRegistry.FLAP.get();
        float vol = (p == Minecraft.getInstance().player ? 0.32f : 0.45f) * effort;
        at(p, e, vol, vary(p, voice == Voice.BAT ? 1.15f : 1f));
    }

    public static void reset() {
        LOCAL.clear();
        REMOTE_WIND.clear();
        REMOTE_TONE.clear();
        SQUEAK_COOLDOWN.clear();
        PASS_COOLDOWN.clear();
        PASS_TC.clear();
        RELEASED.clear();
        warnedFor = 0;
        warnStage = 0;
    }
}
