package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.flight.FlightAim;
import com.axther.heros.core.flight.FlightProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * The flier's camera. Everything here runs on real frame time through {@link Spring}s, so it moves the same at any
 * frame rate and never steps at tick boundaries.
 * <ul>
 * <li>Roll: leans into banked turns (scaled by the {@code camera_roll} comfort option).</li>
 * <li>FOV: widens with speed, the surge, a boom and a steep dive; punches out on takeoff and on the boom.</li>
 * <li>Impulses: dips on a hard landing, snaps back on a wall, kicks toward the side of a blow.</li>
 * <li>Chase (third person): lags a mouse flick a little, leans into long carves and drops back at speed and under boost.</li>
 * </ul>
 * First person aim is never smoothed: the yaw is the pilot's yaw on every frame.
 */
public final class FlightCamera {
    private FlightCamera() {}

    /** Camera roll per degree of body bank at full comfort (at the default 0.6, a 55 degree carve rolls ~10). */
    static final float ROLL_SHARE = 0.3f;
    /** Per-tick velocity units of the old tick springs, to units per second. */
    private static final float PER_TICK = 20f;
    /** Turn load: blocks/tick² of sideways acceleration at which the load reads ~63%. */
    private static final double LOAD_SCALE = 0.09;
    /** Chase: share of a mouse turn the lens lags, its cap, and how fast the lag bleeds off (seconds). */
    private static final float CHASE_YAW_SHARE = 0.15f, CHASE_PITCH_SHARE = 0.12f, CHASE_YAW_CAP = 6f, CHASE_PITCH_CAP = 4f;
    private static final float CHASE_SETTLE = 0.13f;
    /** Chase: degrees of look-ahead per degree a tick of turning, and its cap. */
    private static final float LEAD_PER_TURN = 0.8f, LEAD_CAP = 6f;
    /** Chase: extra distance at full speed, and under a held boom. */
    private static final float PULL_SPEED = 0.22f, PULL_BOOST = 0.16f;

    // tick-sampled turn load
    private static float load, loadO;
    private static Vec3 lastVelocity = Vec3.ZERO;

    // angles (per frame)
    private static final Spring.Clock ANGLE_CLOCK = new Spring.Clock();
    private static final Spring ROLL = new Spring(), BANK = new Spring(), LOAD = new Spring(), LEAD = new Spring();
    private static final Spring KICK = new Spring(), DIP = new Spring(), RIGHTING = new Spring();
    private static float chaseYaw, chasePitch, buffetTime, appliedRoll;

    // field of view (per frame when ComputeFov is wired, else per tick)
    private static final Spring.Clock FOV_CLOCK = new Spring.Clock();
    private static final Spring LENS = new Spring(), DIVE = new Spring(), PUNCH = new Spring();
    private static long frameFovAt;

    // third-person distance (per frame)
    private static final Spring.Clock DISTANCE_CLOCK = new Spring.Clock();
    private static final Spring PULL = new Spring();

    // ------------------------------------------------------------------ public readouts

    /**
     * 0..1: smoothed sideways load of the local flier's path (hard turns, pull-outs); 0 when not flying. Smoothed per
     * frame in real time, so {@code partialTick} is accepted for symmetry with other readouts and not needed.
     */
    public static float turnIntensity(float partialTick) {
        return Mth.clamp(LOAD.value, 0f, 1f);
    }

    /** Smoothed bank of the local flier's body, degrees, positive right side down (not scaled by comfort). */
    public static float screenBank(float partialTick) {
        return BANK.value;
    }

    /** The roll the flight camera added last frame, degrees (bank share, trick roll and impulses). */
    public static float cameraRoll() {
        return appliedRoll;
    }

    // ------------------------------------------------------------------ impulses

    /**
     * The pilot was rolled upright from inverted flight: the view starts half a turn rolled (the same picture as
     * before) and rolls the rest of the way upright.
     */
    static void halfRoll() {
        RIGHTING.value = RIGHTING.value > 0 ? RIGHTING.value - 180f : RIGHTING.value + 180f;
        RIGHTING.velocity = 0f;
    }

    /** A hard landing drives the view down by a few degrees, then it recovers. */
    public static void landingDip(float strength) {
        float s = Math.min(1.5f, strength);
        DIP.kick((2.6f * s * comfort() + 1.2f * s) * PER_TICK);
    }

    /** A wall stops the flier: the head snaps back (pitch up) and the lens pulls in, then both settle. */
    public static void crashJolt(float strength) {
        float s = Math.min(2f, strength);
        DIP.kick(-(1.8f + 2.2f * comfort()) * s * PER_TICK);
        PUNCH.kick(-0.03f * s * PER_TICK);
    }

    /** A blow from one side ({@code side} > 0: pushed to the right): the view kicks that way and springs back. */
    public static void hitRoll(float side) {
        KICK.kick(Mth.clamp(side * 18f, -6f, 6f) * comfort() * PER_TICK);
    }

    /** A blow or a blast: a small pitch jolt. */
    public static void hitJolt(float strength) {
        DIP.kick(-Math.min(2.5f, 1.2f + strength * 4f) * (0.4f + comfort()) * PER_TICK);
    }

    /** The launch: the view punches out, timed to peak at the top of the rise. */
    public static void takeoffPunch() {
        PUNCH.kick(0.045f * PER_TICK);
    }

    /** A power's impact: the lens slams in, then rings back out. */
    public static void impactPunch(float strength) {
        PUNCH.kick(-0.11f * Math.min(1.5f, strength) * fovEffect() * PER_TICK);
        DIP.kick(-1.6f * Math.min(1.5f, strength) * (0.4f + comfort()) * PER_TICK);
    }

    /** A threshold burst jolts the lens in briefly; the manual boom throws it open as the pilot accelerates. */
    public static void burstPunch(int tier, boolean manual) {
        PUNCH.kick((manual ? 0.075f : -0.014f - 0.007f * tier) * fovEffect() * PER_TICK);
    }

    /** Chase camera: the lens takes part of a mouse turn late, so a flick swings the view instead of snapping it. */
    static void absorbTurn(float yaw, float pitch) {
        float share = chaseShare();
        chaseYaw = Mth.clamp(chaseYaw - yaw * CHASE_YAW_SHARE * share, -CHASE_YAW_CAP, CHASE_YAW_CAP);
        chasePitch = Mth.clamp(chasePitch - pitch * CHASE_PITCH_SHARE * share, -CHASE_PITCH_CAP, CHASE_PITCH_CAP);
    }

    static void clearChase() {
        chaseYaw = chasePitch = 0f;
    }

    // ------------------------------------------------------------------ tick

    /** Samples the turn load: the part of this tick's change of velocity that bent the path rather than sped it up. */
    public static void tick() {
        loadO = load;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !FlightController.engaged()) {
            load = 0f;
            lastVelocity = Vec3.ZERO;
            return;
        }
        Vec3 v = FlightController.BODY.velocity();
        Vec3 dv = v.subtract(lastVelocity);
        lastVelocity = v;
        double speed = v.length();
        if (speed < 0.05 || p.horizontalCollision || p.verticalCollision) {
            load = 0f;
            return;
        }
        Vec3 dir = v.scale(1 / speed);
        double sideways = dv.subtract(dir.scale(dv.dot(dir))).length();
        load = (float) (1 - Math.exp(-sideways / LOAD_SCALE));
    }

    // ------------------------------------------------------------------ angles

    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles e) {
        float dt = ANGLE_CLOCK.step();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || e.getCamera().getEntity() != p) return;
        float pt = (float) e.getPartialTick();
        boolean flying = FlightPoses.localFlying();
        boolean chase = !mc.options.getCameraType().isFirstPerson();
        FlightView.Pose pose = flying ? FlightPoses.INSTANCE.pose(p.getId(), pt) : FlightView.Pose.NONE;

        FlightAim aim = Aerobatics.cameraAim(p, pt, chase);
        float trickRoll = aim != null ? Aerobatics.cameraRoll(p, pt, chase) : 0f;
        float bodyAim = aim != null ? Aerobatics.bodyAim(p, pt) : 0f;

        BANK.follow(pose.bank(), 0.07f, dt);
        LOAD.follow(flying ? Mth.lerp(pt, loadO, load) : 0f, 0.05f, 0.2f, dt);
        ROLL.follow(pose.bank() * ROLL_SHARE * comfort() * (1f - bodyAim), 0.09f, dt);
        KICK.ring(1.9f, 0.43f, dt);
        DIP.ring(1.75f, 0.44f, dt);

        float decay = (float) Math.exp(-dt / CHASE_SETTLE);
        chaseYaw *= decay;
        chasePitch *= decay;
        float turnRate = flying && chase ? FlightController.BODY.turnRate : 0f;
        LEAD.follow(Mth.clamp(turnRate * LEAD_PER_TURN, -LEAD_CAP, LEAD_CAP) * chaseShare(), 0.3f, dt);

        float buffet = buffet(flying);
        buffetTime += dt;
        float t = buffetTime * 3.8f;
        float shakePitch = buffet * (0.10f * Mth.sin(t * 1.37f + 2f) + 0.04f * Mth.sin(t * 3.1f));
        float shakeRoll = buffet * 0.12f * Mth.sin(t * 0.83f + 1f);
        float shakeYaw = chase ? buffet * 0.14f * Mth.sin(t) : 0f;

        RIGHTING.follow(0f, 0.09f, dt);
        float roll = ROLL.value + KICK.value + trickRoll + shakeRoll + RIGHTING.value;
        appliedRoll = roll;
        if (aim == null && Math.abs(roll) + Math.abs(DIP.value) + Math.abs(LEAD.value) + Math.abs(shakePitch) < 0.01f) return;

        float yaw = e.getYaw(), pitch = e.getPitch();
        if (aim != null) {
            // the event starts from the entity's view angles (the camera still holds last frame's and mirrors the
            // front view after the event); keep whatever other listeners, such as screen shake, added to them
            float otherYaw = yaw - p.getViewYRot(pt), otherPitch = pitch - p.getViewXRot(pt);
            yaw = aim.yaw() + otherYaw;
            pitch = aim.pitch() + otherPitch;
            if (chase) {
                yaw += chaseYaw;
                pitch += chasePitch;
            }
        }
        if (chase) yaw += LEAD.value + shakeYaw;
        e.setYaw(yaw);
        e.setPitch(pitch + DIP.value + shakePitch);
        e.setRoll(e.getRoll() + roll);
    }

    /** The very top of a surge buffets the view a little (scaled by the comfort and shake options). */
    private static float buffet(boolean flying) {
        FlightProfile prof = FlightController.profile();
        if (!flying || prof == null || !prof.canSurge()) return 0f;
        float rush = Math.max(Mth.clamp((FlightController.BODY.surge - 0.75f) / 0.25f, 0f, 1f), Aerobatics.boostIntensity() * 0.6f);
        return rush * comfort() * (float) FlightClientConfig.get(FlightClientConfig.SHAKE_SCALE);
    }

    // ------------------------------------------------------------------ field of view

    /** Per-frame FOV (needs a {@code ViewportEvent.ComputeFov} listener; without one the tick path below takes over). */
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (!e.usedConfiguredFov()) return;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || e.getCamera().getEntity() != p) return;
        frameFovAt = System.nanoTime();
        float scale = Minecraft.getInstance().options.fovEffectScale().get().floatValue();
        float ours = lens(p, FOV_CLOCK.step(), (float) e.getPartialTick());
        if (Math.abs(ours - 1f) > 1e-4f) e.setFOV(e.getFOV() * Mth.lerp(scale, 1f, ours));
    }

    /**
     * Vanilla's FOV modifier (per tick): vanilla's own flying widening and the sprint share of its speed widening are
     * divided out while flying (the flight's own lens stands for both); everything else is kept (a bow's draw,
     * Swiftness, other mods).
     */
    public static void onFovModifier(ComputeFovModifierEvent e) {
        if (!(e.getPlayer() instanceof LocalPlayer p)) return;
        boolean flying = FlightPoses.localFlying();
        boolean perFrame = System.nanoTime() - frameFovAt < 1_000_000_000L;
        float ours = perFrame ? 1f : lens(p, FOV_CLOCK.step(), 1f);
        if (!flying && Math.abs(ours - 1f) < 1e-3f) return;
        float scale = Minecraft.getInstance().options.fovEffectScale().get().floatValue();
        float raw = e.getFovModifier();
        float vanilla = Mth.lerp(scale, 1f, raw);
        float others = Math.abs(vanilla) > 1e-4f ? e.getNewFovModifier() / vanilla : 1f;
        if (flying) raw /= flightShare(p);
        e.setNewFovModifier(Mth.lerp(scale, 1f, raw * ours) * others);
    }

    /** The flight's FOV multiplier: speed and surge lens, dive widening and the punch spring. */
    private static float lens(LocalPlayer p, float dt, float pt) {
        float lensTarget = 0f, diveTarget = 0f;
        if (FlightPoses.localFlying()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
            float boost = Aerobatics.boostIntensity();
            lensTarget = 0.03f + FlightController.BODY.surge * 0.13f + pose.speed01() * 0.05f + boost * 0.08f;
            // the view widens as the body tips past flat into a dive, not all at once on a mode change
            diveTarget = Mth.clamp((pose.pitch() - 95f) / 55f, 0f, 1f) * Mth.clamp(pose.speed01() * 1.4f, 0f, 1f);
        }
        LENS.follow(lensTarget, 0.12f, 0.3f, dt);
        DIVE.follow(diveTarget, 0.25f, dt);
        PUNCH.ring(1.5f, 0.41f, dt);
        float diveShare = (float) FlightClientConfig.get(FlightClientConfig.DIVE_FOV);
        return 1f + PUNCH.value + fovEffect() * (LENS.value + diveShare * DIVE.value * 0.07f);
    }

    /** Vanilla's widening for flying (x1.1) and for the sprint share of its speed. */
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

    // ------------------------------------------------------------------ third-person distance

    /** Third person: the camera drops back with speed and further under a boom, lagging the speed on the way. */
    public static void onCameraDistance(CalculateDetachedCameraDistanceEvent e) {
        float dt = DISTANCE_CLOCK.step();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        float target = 0f;
        if (p != null && FlightPoses.localFlying()) {
            float pt = mc.getTimer().getGameTimeDeltaPartialTick(true);
            float speed = FlightPoses.INSTANCE.pose(p.getId(), pt).speed01();
            target = PULL_SPEED * speed + PULL_BOOST * Aerobatics.boostIntensity();
        }
        PULL.follow(target, 0.35f, 0.6f, dt);
        float k = PULL.value * chaseShare();
        if (k > 1e-3f) e.setDistance(e.getDistance() * (1f + k));
    }

    // ------------------------------------------------------------------

    private static float comfort() {
        return (float) FlightClientConfig.get(FlightClientConfig.CAMERA_ROLL);
    }

    private static float fovEffect() {
        return (float) FlightClientConfig.get(FlightClientConfig.FOV_EFFECT);
    }

    private static float chaseShare() {
        return (float) FlightClientConfig.get(FlightClientConfig.CHASE_CAMERA);
    }

    public static void reset() {
        for (Spring s : new Spring[]{ROLL, BANK, LOAD, LEAD, KICK, DIP, RIGHTING, LENS, DIVE, PUNCH, PULL}) s.reset();
        load = loadO = 0f;
        lastVelocity = Vec3.ZERO;
        chaseYaw = chasePitch = appliedRoll = 0f;
    }
}
