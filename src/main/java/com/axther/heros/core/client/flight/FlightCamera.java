package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.flight.FlightProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * The flier's camera: it rolls into banked turns (scaled by the comfort option), widens with speed and the steepness
 * of a dive (its own share), punches out at the top of a takeoff and in on the sonic burst, jolts and kicks toward the
 * side when the flier is hit, snaps back on a wall, trembles faintly at the top of a surge, dips on a hard landing, and
 * in third person drops back a little at speed. The FOV joins vanilla's (a bow's draw still narrows it) instead of
 * replacing it. Everything is a spring or an ease; nothing snaps.
 */
public final class FlightCamera {
    private FlightCamera() {}

    /** Camera roll per degree of body bank at full strength (at the default comfort 0.6, a 55 degree carve rolls ~16). */
    static final float ROLL_SHARE = 0.5f;

    private static float roll, rollO;
    /** A short roll kick toward the side of a blow, on top of the bank. */
    private static float kick, kickO, kickVel;
    /** Pitch spring: a landing dip pushes it down, a crash or a blow jolts it. */
    private static float dip, dipO, dipVel;
    /** FOV spring: a takeoff punches the view wider, the sonic burst punches it in. */
    private static float punch, punchO, punchVel;
    /** Smoothed dive share for the FOV (0 level, 1 straight down at speed). */
    private static float dive, diveO, lens, lensO;
    /** Third person: how far the camera has dropped back (0 to 1, eased so it lags the speed). */
    private static float pull, pullO;
    private static int clock;

    private static float comfort() {
        return (float) FlightClientConfig.get(FlightClientConfig.CAMERA_ROLL);
    }

    public static void tick() {
        clock++;
        rollO = roll;
        dipO = dip;
        punchO = punch;
        pullO = pull;
        diveO = dive;
        lensO = lens;
        LocalPlayer p = Minecraft.getInstance().player;
        float target = 0f, diveTarget = 0f, pullTarget = 0f, lensTarget = 0f;
        if (p != null && FlightPoses.localFlying()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            target = pose.bank() * ROLL_SHARE * comfort();
            // the view widens as the body tips past flat into a dive, not all at once on a mode change
            diveTarget = Mth.clamp((pose.pitch() - 95f) / 55f, 0f, 1f) * Mth.clamp(pose.speed01() * 1.4f, 0f, 1f);
            float boost = Aerobatics.boostIntensity();
            pullTarget = pose.speed01() + 0.45f * boost;
            lensTarget = 0.03f + FlightController.BODY.surge * 0.13f + pose.speed01() * 0.05f + boost * 0.08f;
        }
        roll += (target - roll) * 0.25f;
        kickVel += -kick * 0.35f;
        kickVel *= 0.6f;
        kickO = kick;
        kick += kickVel;
        dive += (diveTarget - dive) * 0.12f;
        lens += (lensTarget - lens) * (lensTarget > lens ? 0.22f : 0.14f);
        pull += (pullTarget - pull) * (pullTarget > pull ? 0.13f : 0.08f);
        dipVel += -dip * 0.3f;
        dipVel *= 0.62f;
        dip += dipVel;
        punchVel += -punch * 0.22f;
        punchVel *= 0.68f;
        punch += punchVel;
    }

    /** A hard landing drives the view down by up to about 7 degrees of pitch, then it recovers. */
    public static void landingDip(float strength) {
        float s = Math.min(1.5f, strength);
        dipVel += 2.6f * s * comfort() + 1.2f * s;
    }

    /** A wall stops the flier: the head snaps back (pitch up), then settles. */
    public static void crashJolt(float strength) {
        float s = Math.min(2f, strength);
        dipVel -= (1.8f + 2.2f * comfort()) * s;
        punchVel -= 0.03f * s;
    }

    /** A blow from one side ({@code side} > 0: pushed to the right): the view kicks that way and springs back. */
    public static void hitRoll(float side) {
        kickVel += Mth.clamp(side * 18f, -6f, 6f) * comfort();
    }

    /** A blow or a blast: a small pitch jolt (the roll toward the push comes from the body's bank). */
    public static void hitJolt(float strength) {
        dipVel -= Math.min(2.5f, 1.2f + strength * 4f) * (0.4f + comfort());
    }

    /** The launch: the view punches out and settles back. */
    public static void takeoffPunch() {
        punchVel += 0.045f;
    }

    /** A threshold burst jolts briefly. The manual boost opens the view as the pilot accelerates. */
    public static void burstPunch(int tier, boolean manual) {
        punchVel += (manual ? 0.075f : -0.014f - 0.007f * tier) * (float)FlightClientConfig.get(FlightClientConfig.FOV_EFFECT);
    }

    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles e) {
        float pt = (float) e.getPartialTick();
        var mc = Minecraft.getInstance();
        if (mc.player == null || e.getCamera().getEntity() != mc.player) return;
        float bodyAim = 0;
        boolean chase = !mc.options.getCameraType().isFirstPerson();
        var aim = Aerobatics.cameraAim(mc.player, pt, chase);
        if (aim != null) {
            e.setYaw(aim.yaw());
            e.setPitch(aim.pitch());
            e.setRoll(e.getRoll() + Aerobatics.cameraRoll(mc.player, pt, chase));
            bodyAim = Aerobatics.bodyAim(mc.player, pt);
        }
        float r = Mth.lerp(pt, rollO, roll) * (1 - bodyAim) + Mth.lerp(pt, kickO, kick);
        float d = Mth.lerp(pt, dipO, dip);
        if (Math.abs(r) > 0.01f) e.setRoll(e.getRoll() + r);
        if (Math.abs(d) > 0.01f) e.setPitch(e.getPitch() + d);
        LocalPlayer p = Minecraft.getInstance().player;
        FlightProfile prof = FlightController.profile();
        if (p == null || prof == null || !prof.canSurge()) return;
        // the very top of a surge buffets the view a little (scaled by the same comfort option as the roll)
        float surge = FlightController.BODY.surge;
        float rush = Mth.clamp((surge - 0.75f) / 0.25f, 0f, 1f) * comfort()
                * (float)FlightClientConfig.get(FlightClientConfig.SHAKE_SCALE);
        if (rush > 0) {
            float t = (clock + pt) * 0.19f;
            e.setYaw(e.getYaw() + rush * 0.14f * Mth.sin(t));
            e.setPitch(e.getPitch() + rush * 0.10f * Mth.sin(t * 1.37f + 2f));
        }
    }

    /**
     * The view widens with speed: a little for flying at all, more in a surge, and (by its own share, {@code dive_fov})
     * the steeper a dive; plus the punches. It joins vanilla's modifier: vanilla's own flying widening and the sprint
     * share of its speed widening are divided out (the surge stands for both), everything else is kept (a bow's draw,
     * Swiftness, other mods).
     */
    public static void onFovModifier(ComputeFovModifierEvent e) {
        if (!(e.getPlayer() instanceof LocalPlayer p)) return;
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
        float kickFov = Mth.lerp(pt, punchO, punch);
        boolean flying = FlightPoses.localFlying();
        float speedLens = Mth.lerp(pt, lensO, lens);
        float diveLens = Mth.lerp(pt, diveO, dive);
        if (!flying && Math.abs(kickFov) + speedLens + diveLens < 1e-3f) return;
        float scale = Minecraft.getInstance().options.fovEffectScale().get().floatValue();
        float raw = e.getFovModifier();
        // what other listeners did to vanilla's result, kept as a factor
        float vanilla = Mth.lerp(scale, 1f, raw);
        float others = Math.abs(vanilla) > 1e-4f ? e.getNewFovModifier() / vanilla : 1f;
        float ours = 1f + kickFov;
        if (flying) raw /= flightShare(p);
        float effect = (float) FlightClientConfig.get(FlightClientConfig.FOV_EFFECT);
        float diveShare = (float) FlightClientConfig.get(FlightClientConfig.DIVE_FOV);
        ours += effect * (speedLens + diveShare * diveLens * 0.07f);
        e.setNewFovModifier(Mth.lerp(scale, 1f, raw * ours) * others);
    }

    /** Vanilla's widening for flying (x1.1) and for the sprint share of its speed: the flight's own FOV stands for both. */
    private static float flightShare(Player p) {
        float share = p.getAbilities().flying ? 1.1f : 1f;
        float walk = p.getAbilities().getWalkingSpeed();
        AttributeInstance speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (walk > 0 && speed != null && p.isSprinting()) {
            double v = speed.getValue();
            // sprinting multiplies the total by 1.3; the widening is (speed / walk + 1) / 2
            share *= (float) ((v / walk + 1) / (v / 1.3 / walk + 1));
        }
        return share;
    }

    /** Third person: at speed the camera drops back up to a quarter further, and lags the speed on the way. */
    public static void onCameraDistance(CalculateDetachedCameraDistanceEvent e) {
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
        float k = Mth.lerp(pt, pullO, pull);
        if (k < 1e-3f) return;
        e.setDistance(e.getDistance() * (1f + 0.25f * k * (float) FlightClientConfig.get(FlightClientConfig.FOV_EFFECT)));
    }

    public static void reset() {
        roll = rollO = dip = dipO = dipVel = kick = kickO = kickVel = 0;
        punch = punchO = punchVel = dive = diveO = lens = lensO = pull = pullO = 0;
    }
}
