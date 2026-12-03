package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.FlightClientConfig;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightRegistry;
import com.geckolib.animatable.manager.AnimatableManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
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
        Identifier src = FlightPoses.INSTANCE.source(p.getId());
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
                FlightAvatarEntity e = FlightRegistry.AVATAR.get().create(level, EntitySpawnReason.LOAD);
                if (e == null) continue;
                e.setId(nextId--);
                e.setSilent(true);
                e.playerId = p.getId();
                e.snapTo(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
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
            if (slot.getType() == EquipmentSlot.Type.ANIMAL_ARMOR || slot == EquipmentSlot.SADDLE) continue;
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
                m.tryTriggerAnimation("action", switch (ev) {
                    case TAKEOFF -> "takeoff";
                    case LAND_HARD -> "land_hard";
                    default -> "land";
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
            if (p.isSwinging() && !s.swinging) m.tryTriggerAnimation("gesture", "swing");
            if (p.isUsingItem() && !s.using) m.tryTriggerAnimation("gesture", "cast");
            if (p.hurtTime > s.hurt) m.tryTriggerAnimation("gesture", "flinch");
        }
        s.swinging = p.isSwinging();
        s.using = p.isUsingItem();
        s.hurt = p.hurtTime;
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
        s.cape.tick(pose.pitch(), pose.speed01(), pose.climb() * 3f, Mth.wrapDegrees(e.yBodyRot - e.yBodyRotO), clock);
    }

    /** Captures the flier's look and flight pose for the avatar's render pass. */
    static void fill(FlightAvatarEntity avatar, FlightAvatarRenderer.State state, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(avatar.playerId) instanceof AbstractClientPlayer p)) return;
        if (p instanceof ClientAvatarEntity av) {
            PlayerSkin skin = av.getSkin();
            state.addGeckolibData(AvatarTickets.SKIN, skin.body().texturePath());
            state.addGeckolibData(AvatarTickets.SLIM, skin.model() == PlayerModelType.SLIM);
            // the cape draws solid: a see-through spirit wears none
            if (skin.cape() != null && !avatar.spirit && p.isModelPartShown(PlayerModelPart.CAPE) && p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) {
                state.addGeckolibData(AvatarTickets.CAPE, skin.cape().texturePath());
            }
        }
        int parts = 0;
        for (PlayerModelPart part : PlayerModelPart.values()) if (p.isModelPartShown(part)) parts |= 1 << part.ordinal();
        state.addGeckolibData(AvatarTickets.PARTS, parts);
        Identifier src = FlightPoses.INSTANCE.source(p.getId());
        state.addGeckolibData(AvatarTickets.SOURCE, src.toString());
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
        state.addGeckolibData(AvatarTickets.MODE, pose.mode());
        state.addGeckolibData(AvatarTickets.LEAN, pose.pitch());
        state.addGeckolibData(AvatarTickets.BANK, pose.bank());
        state.addGeckolibData(AvatarTickets.SPEED, pose.speed01());
        float bodyYaw = Mth.rotLerp(pt, avatar.yBodyRotO, avatar.yBodyRot);
        float headYaw = Mth.wrapDegrees(Mth.rotLerp(pt, p.yHeadRotO, p.yHeadRot) - bodyYaw);
        state.addGeckolibData(AvatarTickets.LOOK_YAW, headYaw);
        state.addGeckolibData(AvatarTickets.LOOK_PITCH, p.getXRot(pt));
        state.addGeckolibData(AvatarTickets.TURN, Mth.wrapDegrees(avatar.yBodyRot - avatar.yBodyRotO));
        state.addGeckolibData(AvatarTickets.CLOCK, clock + pt * 0.05f);
        state.addGeckolibData(AvatarTickets.RUSH, FlightPoses.INSTANCE.rushing(p.getId()));
        state.addGeckolibData(AvatarTickets.SPIRIT, avatar.spirit);
        StandIn s = STAND_INS.get(p.getUUID());
        if (s != null) {
            Cape c = s.cape;
            state.addGeckolibData(AvatarTickets.CAPE_TOP, Mth.lerp(pt, c.topO, c.top));
            state.addGeckolibData(AvatarTickets.CAPE_MID, Mth.lerp(pt, c.midO, c.mid));
            state.addGeckolibData(AvatarTickets.CAPE_LOW, Mth.lerp(pt, c.lowO, c.low));
            state.addGeckolibData(AvatarTickets.CAPE_SIDE, Mth.lerp(pt, c.sideO, c.side));
        }
    }

    // ------------------------------------------------------------------ rendering

    /** Riders whose pose stack this frame was pushed in Pre (popped in Post). */
    private static final Set<Integer> RIDER_PUSHED = new HashSet<>();

    /**
     * A rider on a flying mount leans and banks with it. The lean is pushed on the pose stack here and popped in
     * {@link #onRenderPlayerPost}; this listener runs at the lowest priority (and not when the event was canceled), so
     * no later listener can cancel the event after the push and leave the stack unbalanced.
     */
    public static void onRenderRider(RenderPlayerEvent.Pre<?> e) {
        Minecraft mc = Minecraft.getInstance();
        AvatarRenderState state = e.getRenderState();
        if (mc.level == null || !(mc.level.getEntity(state.id) instanceof Player p)) return;
        if (FlightPoses.mounted(p)) {
            // a rider leans and banks with the mount under them (a little less than the mount: they sit into it)
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), e.getPartialTick());
            if (pose.active()) {
                e.getPoseStack().pushPose();
                RIDER_PUSHED.add(state.id);
                FlightView.orient(e.getPoseStack(), Mth.rotLerp(e.getPartialTick(), p.yBodyRotO, p.yBodyRot),
                        Mth.clamp(pose.path() * 0.5f, -20f, 25f), pose.bank() * 0.75f, 0.3f);
            }
        }
    }

    /** Draw the avatar instead of the player, or lean the regular model. */
    public static void onRenderPlayer(RenderPlayerEvent.Pre<?> e) {
        Minecraft mc = Minecraft.getInstance();
        AvatarRenderState state = e.getRenderState();
        if (mc.level == null || !(mc.level.getEntity(state.id) instanceof Player p) || FlightPoses.mounted(p)) return;
        StandIn s = STAND_INS.get(p.getUUID());
        if (s != null && avatarFor(p)) {
            e.setCanceled(true);
            // an invisible flier stays unseen, except a spirit to its own projector (drawn pale and see-through)
            boolean spirit = p == mc.player && FlightService.ASTRAL.equals(FlightPoses.INSTANCE.source(p.getId()));
            s.entity.spirit = spirit;
            if (state.isInvisible && !spirit) return;
            var dispatcher = mc.getEntityRenderDispatcher();
            var avatarState = dispatcher.extractEntity(s.entity, e.getPartialTick());
            // a spirit casts no shadow
            if (spirit) {
                avatarState.shadowPieces.clear();
                avatarState.shadowRadius = 0f;
            }
            avatarState.lightCoords = state.lightCoords;
            avatarState.nameTag = state.nameTag;
            avatarState.nameTagAttachment = state.nameTagAttachment;
            avatarState.outlineColor = state.outlineColor;
            var renderer = dispatcher.getRenderer(avatarState);
            submit(renderer, avatarState, e);
            return;
        }
        leanRegularModel(p, state, e.getPartialTick());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void submit(EntityRenderer renderer, EntityRenderState state, RenderPlayerEvent.Pre<?> e) {
        var camera = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        renderer.submit(state, e.getPoseStack(), e.getSubmitNodeCollector(), camera);
    }

    /**
     * The regular model in flight: vanilla's own elytra rotation lays the body along its lean and rolls it into the
     * bank, inside the model's pose (the name tag, cape and layers follow, and nothing else moves).
     */
    private static void leanRegularModel(Player p, AvatarRenderState state, float pt) {
        Identifier src = FlightPoses.INSTANCE.source(p.getId());
        if (FlightData.NONE.equals(src) || FlightService.BAT.equals(src) || FlightService.BIRD.equals(src)) return;
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
        if (!pose.active() || pose.mode() == FlightView.Mode.TAKEOFF || pose.mode() == FlightView.Mode.LANDING || pose.mode() == FlightView.Mode.FALL) return;
        float lean = pose.pitch();
        if (lean < 4f && Math.abs(pose.bank()) < 4f) return;
        state.isFallFlying = true;
        state.fallFlyingTimeInTicks = 30f;
        state.xRot = Mth.clamp(lean - 90f, -90f, 75f);
        state.shouldApplyFlyingYRot = true;
        state.flyingYRot = pose.bank() * Mth.DEG_TO_RAD;
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post<?> e) {
        if (RIDER_PUSHED.remove(e.getRenderState().id)) e.getPoseStack().popPose();
    }

    public static void clear() {
        STAND_INS.clear();
        RIDER_PUSHED.clear();
    }
}
