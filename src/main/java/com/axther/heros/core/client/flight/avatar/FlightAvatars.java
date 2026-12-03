package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.FlightClientConfig;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightRegistry;
import software.bernie.geckolib.animation.AnimatableManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Chooses how each flier is drawn and keeps their avatar in step. Sorcery, levitation and the lich fly as the jointed
 * flight avatar (a client-only stand-in that copies the player every tick); a glide, and every humanoid flier when
 * the stylized pose option is off, keeps the regular model and leans and banks it through vanilla's own flying
 * rotation, so cloaks and other mods' layers stay on. Bat Form and the druid's bird draw their own creature.
 */
public final class FlightAvatars {
    private FlightAvatars() {}

    /** A flier's stand-in, and what it remembers between ticks (the last beat, gestures, the cape's spring). */
    private static final class StandIn {
        final FlightAvatarEntity entity;
        FlightPayloads.EventKind lastEvent;
        boolean swinging, using;
        int hurt, brakes;
        final Cape cape = new Cape();

        StandIn(FlightAvatarEntity entity) {
            this.entity = entity;
        }
    }

    /**
     * The cape as three chained springs on top of the clip's drape. The wind of the flight lifts it off the back when
     * the body is upright and streams it along the body when it lies flat; a fall lifts it, a climb presses it down.
     * Each band chases a share of the one above, a little softer, so it lags, curls and overshoots when the flier
     * stops; it swings out of a turn after the body.
     */
    static final class Cape {
        float top, mid, low, side;
        float topO, midO, lowO, sideO;
        float topV, midV, lowV, sideV;
        /** Ticks the spring stays calm (the brake clip throws the cape itself; the spring must not stack on it). */
        int calm;

        void tick(float lean, float speed, float climb, float turn, float clock) {
            topO = top;
            midO = mid;
            lowO = low;
            sideO = side;
            float upright = Mth.clamp(Mth.cos(lean * Mth.DEG_TO_RAD), 0f, 1f);
            float dive = Mth.clamp((lean - 100f) / 30f, 0f, 1f);
            // upright: the wind blows it back off the shoulders; flat: it lies along the back, the hem lifting a little;
            // head down in a dive: the wind presses it flat to the back
            float target = (-48f * speed * upright - (4f + 8f * speed) * (1f - upright)) * (1f - dive);
            // a fall lifts it; a climb presses it to the legs (only while upright enough to feel it)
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

    private static final Map<UUID, StandIn> STAND_INS = new HashMap<>();
    /** Ids of client-only stand-ins: negative, which no server hands out (the druid's start at -0x300000). */
    private static int nextId = -0x380000;
    private static float clock;

    public static boolean avatarFor(Player p) {
        if (!FlightClientConfig.get(FlightClientConfig.STYLIZED_POSE)) return false;
        ResourceLocation src = FlightPoses.INSTANCE.source(p.getId());
        if (!FlightPoses.avatarSource(src)) return false;
        return FlightPoses.INSTANCE.pose(p.getId(), 1f).active();
    }

    public static void tick() {
        clock += 0.05f;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            STAND_INS.clear();
            return;
        }
        STAND_INS.keySet().removeIf(id -> {
            Player p = level.getPlayerByUUID(id);
            return p == null || !avatarFor(p);
        });
        for (Player p : level.players()) {
            if (!avatarFor(p)) continue;
            StandIn s = STAND_INS.get(p.getUUID());
            if (s == null || s.entity.level() != level) {
                FlightAvatarEntity e = FlightRegistry.AVATAR.get().create(level);
                if (e == null) continue;
                e.setId(nextId--);
                e.setSilent(true);
                e.playerId = p.getId();
                e.moveTo(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
                e.yBodyRot = e.yBodyRotO = p.yBodyRot;
                s = new StandIn(e);
                STAND_INS.put(p.getUUID(), s);
            }
            follow(s, p);
        }
    }

    private static void follow(StandIn s, Player p) {
        FlightAvatarEntity e = s.entity;
        e.xo = e.getX();
        e.yo = e.getY();
        e.zo = e.getZ();
        e.xOld = e.xo;
        e.yOld = e.yo;
        e.zOld = e.zo;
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
        // a spirit (an astral projection seen by its own projector) carries nothing: no armor, no items
        e.spirit = p == Minecraft.getInstance().player && FlightService.ASTRAL.equals(FlightPoses.INSTANCE.source(p.getId()));
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() == EquipmentSlot.Type.ANIMAL_ARMOR) continue;
            ItemStack want = e.spirit ? ItemStack.EMPTY : p.getItemBySlot(slot);
            if (!ItemStack.matches(want, e.getItemBySlot(slot))) e.setItemSlot(slot, want.copy());
        }
        AnimatableManager<?> m = e.getAnimatableInstanceCache().getManagerForId(e.getId());
        // one-shot beats: trigger the clip once per new beat
        FlightPayloads.EventKind ev = FlightPoses.INSTANCE.event(p.getId());
        if (ev != s.lastEvent) {
            s.lastEvent = ev;
            if (ev == FlightPayloads.EventKind.RELEASE) {
                // setting down by choice: the release gesture over the hover
                if (m != null) m.tryTriggerAnimation("gesture", "release");
            } else if (ev != null && m != null) {
                boolean hero = FlightService.HERO.equals(FlightPoses.INSTANCE.source(p.getId()));
                boolean forward = p == Minecraft.getInstance().player ? Minecraft.getInstance().options.keyUp.isDown() : p.isSprinting();
                m.tryTriggerAnimation("action", switch (ev) {
                    case TAKEOFF -> hero && forward ? "launch_stride" : "takeoff";
                    case LAND_HARD -> !hero ? "land_hard" : FlightPoses.INSTANCE.eventStrength(p.getId()) >= 1.1f ? "landing_crater" : "landing_skid";
                    default -> hero ? "touchdown_step" : "land";
                });
            }
        }
        // a one-off gesture asked for by an event (a flinch on a crash)
        String g = FlightPoses.INSTANCE.takeGesture(p.getId());
        if (g != null && m != null) m.tryTriggerAnimation("gesture", g);
        // a hard stop: the brake flare
        int brakes = FlightPoses.INSTANCE.brakes(p.getId());
        if (brakes != s.brakes) {
            s.brakes = brakes;
            if (m != null && ev == null) {
                m.tryTriggerAnimation("action", "brake");
                s.cape.calm = 12;
            }
        }
        // gestures over the flight pose: a swing, a cast (using an item), a flinch when hit
        if (m != null) {
            if (p.swinging && !s.swinging) m.tryTriggerAnimation("gesture", "swing");
            if (p.isUsingItem() && !s.using) m.tryTriggerAnimation("gesture", "cast");
            if (p.hurtTime > s.hurt) m.tryTriggerAnimation("gesture", "flinch");
        }
        s.swinging = p.swinging;
        s.using = p.isUsingItem();
        s.hurt = p.hurtTime;
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
        float motion = (float)p.position().distanceTo(new net.minecraft.world.phys.Vec3(e.xo, e.yo, e.zo));
        e.coasting = motion < e.previousSpeed - 0.006f;
        e.previousSpeed = motion;
        if (pose.path() > 24 && pose.climb() < -0.2f) e.diveMemory = 15;
        else if (e.diveMemory > 0 && pose.climb() > 0.08f) {
            e.pullUpTicks = 12;
            e.diveMemory = 0;
        } else if (e.diveMemory > 0) e.diveMemory--;
        if (e.pullUpTicks > 0) e.pullUpTicks--;
        s.cape.tick(pose.pitch(), pose.speed01(), pose.climb() * 3f, Mth.wrapDegrees(e.yBodyRot - e.yBodyRotO), clock);
    }

    static Cape cape(Player player) {
        StandIn stand = STAND_INS.get(player.getUUID());
        return stand == null ? null : stand.cape;
    }

    private static final Set<Integer> RIDER_PUSHED = new HashSet<>();

    public static void onRenderRider(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(player.getId(), event.getPartialTick());
        if (!pose.active() || avatarFor(player)) return;
        boolean mounted = FlightPoses.mounted(player);
        event.getPoseStack().pushPose();
        RIDER_PUSHED.add(player.getId());
        float yaw = Mth.rotLerp(event.getPartialTick(), player.yBodyRotO, player.yBodyRot);
        if (mounted) FlightView.orient(event.getPoseStack(), yaw, pose.path() * 0.5f, pose.bank(), 0.3f);
        else Aerobatics.orient(event.getPoseStack(), player, yaw, pose, event.getPartialTick());
    }

    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        Player p = event.getEntity();
        StandIn s = STAND_INS.get(p.getUUID());
        if (s == null || !avatarFor(p) || FlightPoses.mounted(p)) return;
        event.setCanceled(true);
        if (p.isInvisible() && !s.entity.spirit) return;
        float pt = event.getPartialTick();
        var stack = event.getPoseStack();
        var pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
        stack.pushPose();
        try {
            float yaw = Mth.rotLerp(pt, s.entity.yBodyRotO, s.entity.yBodyRot);
            Aerobatics.orient(stack, p, yaw, pose, pt);
            var renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(s.entity);
            renderer.render(s.entity, s.entity.yBodyRot, pt, stack, event.getMultiBufferSource(), event.getPackedLight());
        } finally {
            stack.popPose();
        }
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post event) {
        if (RIDER_PUSHED.remove(event.getEntity().getId())) event.getPoseStack().popPose();
    }

    public static void clear() {
        STAND_INS.clear();
        RIDER_PUSHED.clear();
    }
}
