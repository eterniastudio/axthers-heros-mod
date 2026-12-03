package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightClientConfig;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.axther.heros.core.flight.FlightPayloads.EventKind;
import com.axther.heros.core.flight.FlightRegistry;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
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
 * Chooses how each flier is drawn and keeps their avatar in step. Hero, levitation, lich and astral fliers fly as the
 * jointed flight avatar (a client-only stand-in that copies the player every tick); a glide, and every humanoid flier
 * when the stylized pose option is off, keeps the regular model and only leans and banks it, so cloaks and other
 * mods' layers stay on. Winged forms draw their own creature.
 */
public final class FlightAvatars {
    private FlightAvatars() {}

    /** Ids of client-only stand-ins: negative, which no server hands out. */
    private static int nextId = -0x380000;
    private static float clock;

    private static final Map<UUID, StandIn> STAND_INS = new HashMap<>();
    private static final Map<Integer, StandIn> BY_AVATAR = new HashMap<>();
    private static final Set<Integer> RIDER_PUSHED = new HashSet<>();

    /** A flier's stand-in, and what it remembers between ticks. */
    static final class StandIn {
        final FlightAvatarEntity entity;
        final PoseBlender blender = new PoseBlender();
        final Cape cape = new Cape();
        /** Per-flier tempo, so two fliers side by side never move in lockstep. */
        final float tempo;
        /** This flight leads with the left side (the mirrored travel clips). */
        final boolean leftHanded;
        /** The hover currently shows its mirrored variant; ticks until it may shift its weight again. */
        boolean hoverMirrored;
        int hoverShiftIn;
        /** Smoothed weight of the procedural bank layer (0 while a clip already carves or a beat plays). */
        float bankLayer;
        double bankLayerTime = Double.NaN;

        @Nullable EventKind lastEvent;
        boolean swinging, using;
        int hurt, brakes;
        // the non-hero clip picker's memory
        boolean coasting;
        float previousSpeed;
        int diveMemory, pullUpTicks;

        StandIn(FlightAvatarEntity entity, RandomSource random) {
            this.entity = entity;
            this.tempo = 0.94f + random.nextFloat() * 0.12f;
            this.leftHanded = random.nextBoolean();
            this.hoverMirrored = leftHanded;
            this.hoverShiftIn = nextHoverShift(random);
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

    static @Nullable StandIn of(FlightAvatarEntity avatar) {
        return BY_AVATAR.get(avatar.getId());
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
            boolean gone = p == null || !avatarFor(p) || e.getValue().entity.level() != level;
            if (gone) BY_AVATAR.remove(e.getValue().entity.getId());
            return gone;
        });
        for (Player p : level.players()) {
            if (!avatarFor(p)) continue;
            StandIn s = STAND_INS.get(p.getUUID());
            if (s == null) {
                s = create(level, p);
                if (s == null) continue;
            }
            follow(s, p);
        }
    }

    private static @Nullable StandIn create(ClientLevel level, Player p) {
        FlightAvatarEntity e = FlightRegistry.AVATAR.get().create(level);
        if (e == null) return null;
        e.setId(nextId--);
        e.setSilent(true);
        e.playerId = p.getId();
        e.moveTo(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
        e.yBodyRot = e.yBodyRotO = FlightPoses.INSTANCE.heading(p.getId(), 1f, p.yBodyRot);
        StandIn s = new StandIn(e, p.getRandom());
        STAND_INS.put(p.getUUID(), s);
        BY_AVATAR.put(e.getId(), s);
        return s;
    }

    private static void follow(StandIn s, Player p) {
        FlightAvatarEntity e = s.entity;
        Vec3 before = e.position();
        e.xo = e.xOld = e.getX();
        e.yo = e.yOld = e.getY();
        e.zo = e.zOld = e.getZ();
        e.yRotO = e.getYRot();
        e.xRotO = e.getXRot();
        e.yBodyRotO = e.yBodyRot;
        e.yHeadRotO = e.yHeadRot;
        e.setPos(p.getX(), p.getY(), p.getZ());
        e.setYRot(p.getYRot());
        e.setXRot(p.getXRot());
        e.yBodyRot = FlightPoses.INSTANCE.heading(p.getId(), 1f, p.yBodyRot);
        e.yHeadRot = p.yHeadRot;
        e.mainArm = p.getMainArm();
        e.setOnGround(p.onGround());
        e.tickCount++;
        // hits flash and flinch the avatar like the regular model
        e.hurtTime = p.hurtTime;
        e.hurtDuration = p.hurtDuration;
        // a spirit (an astral projection seen by its own projector) carries nothing
        e.spirit = p == Minecraft.getInstance().player && FlightService.ASTRAL.equals(FlightPoses.INSTANCE.source(p.getId()));
        copyEquipment(e, p);

        AnimatableManager<?> m = e.getAnimatableInstanceCache().getManagerForId(e.getId());
        if (m != null) triggerBeats(s, p, m);
        s.swinging = p.swinging;
        s.using = p.isUsingItem();
        s.hurt = p.hurtTime;

        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
        trackMotion(s, pose, (float) p.position().distanceTo(before));
        shiftHoverWeight(s, p);
        s.cape.tick(pose.pitch(), pose.speed01(), pose.climb() * 3f, Mth.wrapDegrees(e.yBodyRot - e.yBodyRotO), clock);
    }

    private static void copyEquipment(FlightAvatarEntity e, Player p) {
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() == EquipmentSlot.Type.ANIMAL_ARMOR) continue;
            ItemStack want = e.spirit ? ItemStack.EMPTY : p.getItemBySlot(slot);
            if (!ItemStack.matches(want, e.getItemBySlot(slot))) e.setItemSlot(slot, want.copy());
        }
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
            if (ev == null) {
                m.tryTriggerAnimation("action", "brake");
                s.cape.calm = 12;
            }
        }
        if (p.swinging && !s.swinging) m.tryTriggerAnimation("gesture", "swing");
        if (p.isUsingItem() && !s.using) m.tryTriggerAnimation("gesture", "cast");
        if (p.hurtTime > s.hurt) m.tryTriggerAnimation("gesture", "flinch");
    }

    private static String beatClip(EventKind ev, Player p, boolean hero) {
        Minecraft mc = Minecraft.getInstance();
        boolean forward = p == mc.player ? mc.options.keyUp.isDown() : p.isSprinting();
        return switch (ev) {
            case TAKEOFF -> hero && forward ? "launch_stride" : "takeoff";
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
            s.hoverMirrored = s.leftHanded;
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

    /** Avatar fliers: draw the stand-in turned to its flight attitude instead of the player. */
    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        Player p = event.getEntity();
        StandIn s = STAND_INS.get(p.getUUID());
        if (s == null || !avatarFor(p) || FlightPoses.mounted(p)) return;
        event.setCanceled(true);
        if (p.isInvisible() && !s.entity.spirit) return;
        float pt = event.getPartialTick();
        PoseStack stack = event.getPoseStack();
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
        stack.pushPose();
        try {
            float yaw = Mth.rotLerp(pt, s.entity.yBodyRotO, s.entity.yBodyRot);
            Aerobatics.orient(stack, p, yaw, pose, pt);
            EntityRenderer<? super FlightAvatarEntity> renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(s.entity);
            renderer.render(s.entity, s.entity.yBodyRot, pt, stack, event.getMultiBufferSource(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
    }

    public static void clear() {
        STAND_INS.clear();
        BY_AVATAR.clear();
        RIDER_PUSHED.clear();
    }

    /** Clip names shared by the picker and the renderer. */
    static final class AfterimageClips {
        static final String HOVER = "anime_hover";
        /** Clips with a left-leading twin ({@code name + "_mirror"}). */
        static final Set<String> MIRRORED = Set.of("anime_hover", "anime_rush", "afterimage_drive", "afterimage_drift", "afterimage_mach",
                "afterimage_skim_trail");

        private AfterimageClips() {}

        static String variant(String clip, @Nullable StandIn s) {
            if (s == null || !MIRRORED.contains(clip)) return clip;
            boolean mirror = HOVER.equals(clip) ? s.hoverMirrored : s.leftHanded;
            return mirror ? clip + "_mirror" : clip;
        }
    }
}
