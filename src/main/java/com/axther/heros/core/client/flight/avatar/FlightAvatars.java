package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightClientConfig;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.flight.FlightPayloads.EventKind;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animation.AnimatableManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Chooses how each flier is drawn and keeps their rig's state in step. Hero, levitation, lich and astral fliers are
 * drawn on the jointed flight rig ({@link HeroRig}, GeckoLib's replacement for the player model, posed per player); a
 * glide, and every humanoid flier when the stylized pose option is off, keeps the regular model and only leans and
 * banks it, so cloaks and other mods' layers stay on. Winged forms draw their own creature.
 */
public final class FlightAvatars {
    private FlightAvatars() {}

    private static float clock;

    private static final Map<UUID, StandIn> STAND_INS = new HashMap<>();
    private static final Map<Integer, StandIn> BY_PLAYER = new HashMap<>();
    private static final Set<Integer> RIDER_PUSHED = new HashSet<>();

    /** What a flier's rig remembers between ticks (the rig itself is drawn for the player; this is its memory). */
    static final class StandIn {
        final int playerId;
        /** The flight heading the rig faces, this tick and last (degrees). */
        float bodyYaw, bodyYawO;
        HumanoidArm mainArm = HumanoidArm.RIGHT;
        /** Drawn as a pale, see-through spirit carrying nothing (an astral projection seen by its own projector). */
        boolean spirit;
        /** Ticks since the rig was set up. */
        int tick;
        final PoseBlender blender = new PoseBlender();
        final Cape cape = new Cape();
        /** Per-flier tempo, so two fliers side by side never move in lockstep. */
        final float tempo;
        /** The hover currently shows its mirrored variant; ticks until it may shift its weight again. */
        boolean hoverMirrored;
        int hoverShiftIn;
        /** The trailing hand's solved shoulder angles (radians), its blend weight, and which hand it was solved for. */
        float reachX, reachZ, reachWeight;
        double reachTime = Double.NaN;
        boolean reachSide, reachSeen;
        /** Smoothed weight of the procedural bank layer (0 while a clip already carves or a beat plays). */
        float bankLayer;
        double bankLayerTime = Double.NaN;

        @Nullable EventKind lastEvent;
        /** The travel clip last tick, and the avatar tick of the last hard stop, to catch the turn into backward flight. */
        String lastTravel = "";
        int brakedAt = Integer.MIN_VALUE / 2;
        boolean swinging, using;
        int hurt, brakes;
        // the non-hero clip picker's memory
        boolean coasting;
        float previousSpeed;
        int diveMemory, pullUpTicks;

        StandIn(int playerId, RandomSource random) {
            this.playerId = playerId;
            this.tempo = 0.94f + random.nextFloat() * 0.12f;
            this.hoverMirrored = random.nextBoolean();
            this.hoverShiftIn = nextHoverShift(random);
        }

        /** A left-handed player leads with the left side: the mirrored travel clips. */
        boolean leftHanded() {
            return mainArm == HumanoidArm.LEFT;
        }

        static int nextHoverShift(RandomSource random) {
            return 100 + random.nextInt(120);
        }
    }

    /**
     * The cape as three chained springs on top of the clip's drape. The wind lifts it off the back when the body is
     * upright and streams it along the body when it lies flat; a fall lifts it, a climb presses it down. Each band
     * chases a softer share of the one above, so it lags, curls and overshoots when the flier stops.
     */
    static final class Cape {
        float top, mid, low, side;
        float topV, midV, lowV, sideV;
        /** Ticks the spring stays calm (the brake clip throws the cape itself; the spring must not stack on it). */
        int calm;

        void tick(float lean, float speed, float climb, float turn, float clock) {
            float upright = Mth.clamp(Mth.cos(lean * Mth.DEG_TO_RAD), 0f, 1f);
            float dive = Mth.clamp((lean - 100f) / 30f, 0f, 1f);
            // upright: blown back off the shoulders; flat: along the back, hem lifting; head down: pressed flat
            float target = (-48f * speed * upright - (4f + 8f * speed) * (1f - upright)) * (1f - dive);
            target += Mth.clamp(climb, -1f, 1f) * 36f * upright;
            target = Mth.clamp(target, -70f, 6f);
            float flutter = speed * speed * 7f * Mth.sin(clock * 21f);
            if (calm > 0) {
                calm--;
                target = 0f;
                topV *= 0.4f;
                midV *= 0.4f;
                lowV *= 0.4f;
            }
            topV = (topV + (target - top) * 0.22f) * 0.7f;
            top = Mth.clamp(top + topV, -75f, 8f);
            midV = (midV + (top * 0.45f + flutter * (1f - dive * 0.6f) - mid) * 0.17f) * 0.72f;
            mid += midV;
            lowV = (lowV + (mid * 0.55f + flutter * 1.4f - low) * 0.13f) * 0.74f;
            low += lowV;
            sideV = (sideV + (Mth.clamp(-turn * 2.5f, -18f, 18f) - side) * 0.15f) * 0.7f;
            side += sideV;
        }
    }

    // ------------------------------------------------------------------ lookup

    public static boolean avatarFor(Player p) {
        if (!FlightClientConfig.get(FlightClientConfig.STYLIZED_POSE)) return false;
        if (!FlightPoses.avatarSource(FlightPoses.INSTANCE.source(p.getId()))) return false;
        return FlightPoses.INSTANCE.pose(p.getId(), 1f).active();
    }

    static @Nullable StandIn of(int playerId) {
        return BY_PLAYER.get(playerId);
    }

    static @Nullable Cape cape(Player player) {
        StandIn s = STAND_INS.get(player.getUUID());
        return s == null ? null : s.cape;
    }

    // ------------------------------------------------------------------ tick

    public static void tick() {
        clock += 0.05f;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            clear();
            return;
        }
        STAND_INS.entrySet().removeIf(e -> {
            Player p = level.getPlayerByUUID(e.getKey());
            StandIn s = e.getValue();
            boolean gone = p == null || !avatarFor(p) || p.getId() != s.playerId;
            if (gone) forget(s);
            return gone;
        });
        for (Player p : level.players()) {
            if (!avatarFor(p)) continue;
            StandIn s = STAND_INS.get(p.getUUID());
            if (s == null) s = create(p);
            follow(s, p);
        }
    }

    private static StandIn create(Player p) {
        // a fresh flight starts from fresh controllers, never from where the last one stopped
        HeroRig.INSTANCE.forget(p.getId());
        StandIn s = new StandIn(p.getId(), p.getRandom());
        s.bodyYaw = s.bodyYawO = FlightPoses.INSTANCE.heading(p.getId(), 1f, p.yBodyRot);
        s.mainArm = p.getMainArm();
        STAND_INS.put(p.getUUID(), s);
        BY_PLAYER.put(p.getId(), s);
        return s;
    }

    private static void forget(StandIn s) {
        BY_PLAYER.remove(s.playerId);
        HeroRig.INSTANCE.forget(s.playerId);
    }

    private static void follow(StandIn s, Player p) {
        s.bodyYawO = s.bodyYaw;
        s.bodyYaw = FlightPoses.INSTANCE.heading(p.getId(), 1f, p.yBodyRot);
        s.mainArm = p.getMainArm();
        s.tick++;
        s.spirit = p == Minecraft.getInstance().player && FlightService.ASTRAL.equals(FlightPoses.INSTANCE.source(p.getId()));

        AnimatableManager<?> m = HeroRig.INSTANCE.manager(p);
        triggerBeats(s, p, m);
        turnIntoReverse(s, p, m);
        s.swinging = p.swinging;
        s.using = p.isUsingItem();
        s.hurt = p.hurtTime;

        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
        trackMotion(s, pose, (float) p.position().distanceTo(new Vec3(p.xOld, p.yOld, p.zOld)));
        shiftHoverWeight(s, p);
        s.cape.tick(pose.pitch(), pose.speed01(), pose.climb() * 3f, Mth.wrapDegrees(s.bodyYaw - s.bodyYawO), clock);
    }

    /** One-shot beats (takeoff, landings, the brake flare) and gestures over the pose (a swing, a cast, a flinch). */
    private static void triggerBeats(StandIn s, Player p, AnimatableManager<?> m) {
        EventKind ev = FlightPoses.INSTANCE.event(p.getId());
        boolean hero = FlightService.HERO.equals(FlightPoses.INSTANCE.source(p.getId()));
        if (ev != s.lastEvent) {
            s.lastEvent = ev;
            if (ev == EventKind.RELEASE) m.tryTriggerAnimation("gesture", "release");
            else if (ev != null) m.tryTriggerAnimation("action", beatClip(ev, p, hero));
        }
        String g = FlightPoses.INSTANCE.takeGesture(p.getId());
        if (g != null) m.tryTriggerAnimation("gesture", g);
        int brakes = FlightPoses.INSTANCE.brakes(p.getId());
        if (brakes != s.brakes) {
            s.brakes = brakes;
            s.brakedAt = s.tick;
            if (ev == null) {
                m.tryTriggerAnimation("action", "brake");
                s.cape.calm = 12;
            }
        }
        if (p.swinging && !s.swinging) m.tryTriggerAnimation("gesture", "swing");
        if (p.isUsingItem() && !s.using) m.tryTriggerAnimation("gesture", "cast");
        if (p.hurtTime > s.hurt) m.tryTriggerAnimation("gesture", "flinch");
    }

    /** Ticks after a hard stop in which starting backward flight counts as braking through into it. */
    private static final int REVERSE_AFTER_BRAKE = 40;

    /** Braking through a standstill into backward flight swings the body round once (a plain back-off from a hover does not). */
    private static void turnIntoReverse(StandIn s, Player p, AnimatableManager<?> m) {
        if (!FlightService.HERO.equals(FlightPoses.INSTANCE.source(p.getId()))) return;
        String travel = FlightPoses.INSTANCE.travelClip(p.getId());
        boolean back = travel.startsWith("afterimage_backflight"), wasBack = s.lastTravel.startsWith("afterimage_backflight");
        boolean braked = s.tick - s.brakedAt < REVERSE_AFTER_BRAKE;
        if (back && !wasBack && braked && FlightPoses.INSTANCE.event(p.getId()) == null) m.tryTriggerAnimation("action", "reverse_turn");
        s.lastTravel = travel;
    }

    /** Horizontal speed (blocks/tick) at touchdown past which the hero runs the landing out. */
    private static final double RUN_OUT = 0.2;
    /** Climb (blocks/tick) at takeoff that reads as a straight-up launch for an observed flier. */
    private static final float VERTICAL_LAUNCH = 0.2f;

    private static String beatClip(EventKind ev, Player p, boolean hero) {
        Minecraft mc = Minecraft.getInstance();
        boolean local = p == mc.player;
        boolean forward = local ? mc.options.keyUp.isDown() : p.isSprinting();
        boolean up = local ? mc.options.keyJump.isDown() : FlightPoses.INSTANCE.pose(p.getId(), 1f).climb() > VERTICAL_LAUNCH;
        return switch (ev) {
            case TAKEOFF -> !hero ? "takeoff" : forward ? "launch_stride" : up ? "takeoff_vertical" : "takeoff";
            case LAND -> !hero ? "land" : FlightPoses.INSTANCE.eventSpeed(p.getId()) > RUN_OUT ? "touchdown_run" : "touchdown_step";
            case LAND_HARD -> !hero ? "land_hard" : FlightPoses.INSTANCE.eventStrength(p.getId()) >= FlightPoses.CRATER_STRENGTH ? "landing_crater" : "landing_skid";
            case WATER_ENTRY -> "water_dive";
            case WATER_EXIT -> "water_breach";
            default -> hero ? "touchdown_step" : "land";
        };
    }

    /** Coasting, dive memory and the pull-out that follows a dive (the non-hero clip picker reads these). */
    private static void trackMotion(StandIn s, FlightView.Pose pose, float motion) {
        s.coasting = motion < s.previousSpeed - 0.006f;
        s.previousSpeed = motion;
        if (pose.path() > 24 && pose.climb() < -0.2f) {
            s.diveMemory = 15;
        } else if (s.diveMemory > 0 && pose.climb() > 0.08f) {
            s.pullUpTicks = 12;
            s.diveMemory = 0;
        } else if (s.diveMemory > 0) {
            s.diveMemory--;
        }
        if (s.pullUpTicks > 0) s.pullUpTicks--;
    }

    /** A long hover now and then shifts its weight to the other side (the mirrored idle), crossfaded slowly. */
    private static void shiftHoverWeight(StandIn s, Player p) {
        boolean hovering = AfterimageClips.HOVER.equals(FlightPoses.INSTANCE.travelClip(p.getId()))
                && FlightPoses.INSTANCE.pose(p.getId(), 1f).mode() == FlightView.Mode.HOVER;
        if (!hovering) {
            s.hoverMirrored = s.leftHanded();
            return;
        }
        if (--s.hoverShiftIn > 0) return;
        s.hoverMirrored = !s.hoverMirrored;
        s.hoverShiftIn = StandIn.nextHoverShift(p.getRandom());
    }

    // ------------------------------------------------------------------ rendering

    /** Fliers on the regular model (stylized pose off, glides, mount riders): lean and bank it in place. */
    public static void onRenderRider(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        float pt = event.getPartialTick();
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(player.getId(), pt);
        if (!pose.active() || avatarFor(player)) return;
        PoseStack stack = event.getPoseStack();
        stack.pushPose();
        RIDER_PUSHED.add(player.getId());
        float yaw = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot);
        if (FlightPoses.mounted(player)) FlightView.orient(stack, yaw, pose.path() * 0.5f, pose.bank(), 0.3f);
        else Aerobatics.orient(stack, player, yaw, pose, pt);
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post event) {
        if (RIDER_PUSHED.remove(event.getEntity().getId())) event.getPoseStack().popPose();
    }

    /**
     * Rig fliers: the player is drawn on the flight rig, turned to its flight attitude, in place of the regular model
     * (cancelled, so no second body is drawn); the name tag is drawn after, upright over the player.
     */
    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        if (!(event.getEntity() instanceof AbstractClientPlayer p)) return;
        StandIn s = STAND_INS.get(p.getUUID());
        FlightAvatarRenderer renderer = FlightAvatarRenderer.instance();
        if (s == null || renderer == null || !avatarFor(p) || FlightPoses.mounted(p)) return;
        event.setCanceled(true);
        float pt = event.getPartialTick();
        PoseStack stack = event.getPoseStack();
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
        float yaw = Mth.rotLerp(pt, s.bodyYawO, s.bodyYaw);
        stack.pushPose();
        try {
            Aerobatics.orient(stack, p, yaw, pose, pt);
            renderer.render(p, yaw, pt, stack, event.getMultiBufferSource(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
        renderer.nameTag(event.getRenderer(), p, pt, stack, event.getMultiBufferSource(), event.getPackedLight());
    }

    public static void clear() {
        STAND_INS.clear();
        BY_PLAYER.clear();
        RIDER_PUSHED.clear();
        HeroRig.INSTANCE.forgetAll();
    }

    /** Clip names shared by the picker and the renderer. */
    static final class AfterimageClips {
        static final String HOVER = "anime_hover";
        /** Clips with a left-leading twin ({@code name + "_mirror"}). */
        static final Set<String> MIRRORED = Set.of("anime_hover", "anime_rush", "afterimage_drive", "afterimage_drift", "afterimage_mach",
                "afterimage_skim_trail", "afterimage_skim", "afterimage_skim_fast", "afterimage_dive", "afterimage_climb",
                "afterimage_boost", "afterimage_low_pass");

        private AfterimageClips() {}

        static String variant(String clip, @Nullable StandIn s) {
            if (s == null || !MIRRORED.contains(clip)) return clip;
            boolean mirror = HOVER.equals(clip) ? s.hoverMirrored : s.leftHanded();
            return mirror ? clip + "_mirror" : clip;
        }
    }
}
