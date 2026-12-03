package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.geckolib.animation.AnimationController;
import com.geckolib.cache.model.GeoBone;
import com.geckolib.animation.RawAnimation;
import com.geckolib.animation.object.PlayState;
import com.geckolib.constant.DataTickets;
import com.geckolib.model.GeoModel;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.builtin.BlockAndItemGeoLayer;
import com.geckolib.renderer.layer.builtin.CustomBoneTextureGeoLayer;
import com.geckolib.renderer.layer.builtin.ItemArmorGeoLayer;
import com.geckolib.renderer.layer.builtin.TextureLayerGeoLayer;
import com.geckolib.util.RenderUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Draws the flight avatar: a jointed copy of the player (elbows, knees, a waist and a three-part cape) wearing their
 * own skin, cape, armor and held items, posed by the keyed flight clips (art/core/flight_avatar.bbmodel). The body's
 * lean and bank are applied in world space before the model is drawn (so the name tag stays upright), and the head
 * keeps looking where the player looks, so a flier lying flat still faces their path.
 */
public class FlightAvatarRenderer extends GeoEntityRenderer<FlightAvatarEntity, FlightAvatarRenderer.State> {
    public static final Identifier MODEL = AxthersHeros.id("core/flight_avatar");
    private static final Identifier STEVE = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");

    /** A humanoid render state typed as GeckoLib's (GeckoLib injects the interface at runtime; this makes it visible). */
    public static class State extends HumanoidRenderState implements GeoRenderState {}

    private static final List<ItemArmorGeoLayer.RenderData> ARMOR = List.of(
            ItemArmorGeoLayer.RenderData.head("armor_head"), ItemArmorGeoLayer.RenderData.body("armor_body"),
            ItemArmorGeoLayer.RenderData.rightArm("armor_right_arm"), ItemArmorGeoLayer.RenderData.leftArm("armor_left_arm"),
            ItemArmorGeoLayer.RenderData.rightLeg("armor_right_leg"), ItemArmorGeoLayer.RenderData.leftLeg("armor_left_leg"),
            ItemArmorGeoLayer.RenderData.rightFoot("armor_right_foot"), ItemArmorGeoLayer.RenderData.leftFoot("armor_left_foot"));

    /** Skin-layer bones and the model part that shows or hides each. */
    private static final String[][] LAYERS = {
            {"head_layer", "HAT"}, {"chest_layer", "JACKET"}, {"hips_layer", "JACKET"},
            {"right_arm_w_layer", "RIGHT_SLEEVE"}, {"right_arm_s_layer", "RIGHT_SLEEVE"},
            {"right_forearm_w_layer", "RIGHT_SLEEVE"}, {"right_forearm_s_layer", "RIGHT_SLEEVE"},
            {"left_arm_w_layer", "LEFT_SLEEVE"}, {"left_arm_s_layer", "LEFT_SLEEVE"},
            {"left_forearm_w_layer", "LEFT_SLEEVE"}, {"left_forearm_s_layer", "LEFT_SLEEVE"},
            {"right_thigh_layer", "RIGHT_PANTS_LEG"}, {"right_shin_layer", "RIGHT_PANTS_LEG"},
            {"left_thigh_layer", "LEFT_PANTS_LEG"}, {"left_shin_layer", "LEFT_PANTS_LEG"}};
    static final String[] CAPE_BONES = {"cape", "cape_mid", "cape_low"};
    /**
     * The lich's shroud, drawn in its own texture and only for the lich: a hood (open at the face), the chest and sleeves
     * wrapped to the wrists, and a ragged skirt from the hips in four panels with hems hanging past the feet.
     */
    static final String[] SHROUD_BONES = {"shroud_hood", "shroud_hood_tip", "shroud_hood_tail", "shroud_chest",
            "shroud_sleeve_right", "shroud_cuff_right", "shroud_sleeve_left", "shroud_cuff_left",
            "shroud_front", "shroud_front_hem", "shroud_back", "shroud_back_hem", "shroud_left", "shroud_left_hem",
            "shroud_right", "shroud_right_hem"};
    static final String[] SHROUD_PANELS = {"shroud_front", "shroud_back", "shroud_left", "shroud_right"};
    static final Identifier SHROUD = AxthersHeros.id("textures/entity/core/flight_shroud.png");

    /**
     * Under classic transparency, blending puts the spirit's depth-only base pass in the translucent phase.
     * Minecraft runs it at order 0 before GeckoLib's tinted texture layer at order 1.
     */
    public static final RenderPipeline SPIRIT_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
            .withLocation(AxthersHeros.id("pipeline/core/flight_spirit_depth"))
            .withShaderDefine("ALPHA_CUTOUT", 0.1F)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
            .withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT), GpuFormat.RGBA8_UNORM,
                    ColorTargetState.WRITE_NONE))
            .build();
    static final Function<Identifier, RenderType> SPIRIT_DEPTH = Util.memoize(texture -> RenderType.create(
            "axthers_heros_flight_spirit_depth",
            RenderSetup.builder(SPIRIT_DEPTH_PIPELINE).withTexture("Sampler0", texture).useLightmap().useOverlay()
                    .createRenderSetup()));

    public static void registerPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(SPIRIT_DEPTH_PIPELINE);
    }

    public FlightAvatarRenderer(EntityRendererProvider.Context context) {
        super(context, new Model());
        withRenderLayer(new ItemArmorGeoLayer<FlightAvatarEntity, Void, State>(this, context) {
            @Override
            protected List<RenderData> getRelevantBones(RenderPassInfo<State> renderPassInfo) {
                return ARMOR;
            }
        });
        withRenderLayer(new HeldItems(context, this));
        for (String bone : CAPE_BONES) withRenderLayer(new CapeLayer(this, bone));
        for (String bone : SHROUD_BONES) withRenderLayer(new ShroudLayer(this, bone));
        withRenderLayer(new SpiritLayer(this));
        this.shadowRadius = 0.5f;
    }

    @Override
    public State createRenderState(FlightAvatarEntity animatable, Void relatedObject) {
        return new State();
    }

    @Override
    public @Nullable RenderType getRenderType(State renderState, Identifier texture) {
        if (renderState.getOrDefaultGeckolibData(AvatarTickets.SPIRIT, false)) {
            // Improved transparency requires an OIT pipeline for each translucent submit. The vanilla cull type
            // participates in all OIT stages and lets glass, water, and the spirit blend together.
            if (Minecraft.getInstance().gameRenderer.useImprovedTransparency()) return RenderTypes.entityTranslucentCull(texture);
            return SPIRIT_DEPTH.apply(texture);
        }
        return RenderTypes.entityTranslucent(texture);
    }

    @Override
    protected float getDeathMaxRotation(GeoRenderState renderState) {
        return 0f;
    }

    @Override
    public void addRenderData(FlightAvatarEntity avatar, Void relatedObject, State state, float partialTick) {
        FlightAvatars.fill(avatar, state, partialTick);
    }

    /**
     * Before GeckoLib turns the model to the body's heading: lie the body along its path (lean) and roll it into the
     * turn (bank), about the hips, in world axes. Lean tilts the top toward the heading; bank rolls about the forward
     * axis while upright and about the spine once flat or diving.
     */
    @Override
    public void preRenderPass(RenderPassInfo<State> info, SubmitNodeCollector renderTasks) {
        super.preRenderPass(info, renderTasks);
        State s = info.renderState();
        float lean = s.getOrDefaultGeckolibData(AvatarTickets.LEAN, 0f);
        float bank = s.getOrDefaultGeckolibData(AvatarTickets.BANK, 0f);
        float yaw = s.getOrDefaultGeckolibData(DataTickets.ENTITY_BODY_YAW, 0f);
        FlightView.orient(info.poseStack(), yaw, lean, bank, 0.8f);
    }

    /** The astral spirit, seen by its own projector: pale and see-through (the skin already draws translucent). */
    @Override
    public int getRenderColor(FlightAvatarEntity avatar, Void relatedObject, float partialTick) {
        return avatar.spirit ? 0x80D8E6F0 : super.getRenderColor(avatar, relatedObject, partialTick);
    }

    @Override
    public void adjustModelBonesForRender(RenderPassInfo<State> info, BoneSnapshots snapshots) {
        State s = info.renderState();
        boolean slim = s.getOrDefaultGeckolibData(AvatarTickets.SLIM, false);
        for (String side : new String[]{"right", "left"}) {
            for (String seg : new String[]{"_arm", "_forearm"}) {
                String hide = side + seg + (slim ? "_w" : "_s");
                snapshots.get(hide).ifPresent(b -> b.skipRender(true).skipChildrenRender(true));
            }
        }
        int parts = s.getOrDefaultGeckolibData(AvatarTickets.PARTS, -1);
        for (String[] l : LAYERS) {
            if ((parts & (1 << PlayerModelPart.valueOf(l[1]).ordinal())) == 0) snapshots.get(l[0]).ifPresent(b -> b.skipRender(true));
        }
        boolean lich = s.getOrDefaultGeckolibData(AvatarTickets.SOURCE, "").endsWith(":lich");
        // the lich wears its shroud instead of the cape; everyone else has no shroud
        if (!s.hasGeckolibData(AvatarTickets.CAPE) || lich) {
            snapshots.get("cape").ifPresent(b -> b.skipRender(true).skipChildrenRender(true));
        }
        // the cowl sits close over the head: the skin's hat layer would poke through it
        if (lich) snapshots.get("head_layer").ifPresent(b -> b.skipRender(true));
        if (!lich) {
            // the shroud's bones hang off the head, torso, arms and hips: hide each one
            snapshots.get("shroud").ifPresent(b -> b.skipRender(true).skipChildrenRender(true));
            for (String bone : SHROUD_BONES) snapshots.get(bone).ifPresent(b -> b.skipRender(true).skipChildrenRender(true));
        } else {
            // the skirt hangs past the feet: near the ground (takeoff and landing) the panels and hems swing back so the
            // cloth trails instead of sinking into the ground
            FlightView.Mode mode = s.getOrDefaultGeckolibData(AvatarTickets.MODE, FlightView.Mode.HOVER);
            if (mode == FlightView.Mode.TAKEOFF || mode == FlightView.Mode.LANDING) {
                for (String panel : SHROUD_PANELS) {
                    snapshots.get(panel).ifPresent(b -> b.setRotX(b.getRotX() - Mth.DEG_TO_RAD * 20f));
                    snapshots.get(panel + "_hem").ifPresent(b -> b.setRotX(b.getRotX() - Mth.DEG_TO_RAD * 75f));
                }
            }
        }
        // the head keeps looking where the player looks, whatever the body does (a flat flier faces its path)
        float lean = s.getOrDefaultGeckolibData(AvatarTickets.LEAN, 0f);
        float lookPitch = s.getOrDefaultGeckolibData(AvatarTickets.LOOK_PITCH, 0f);
        float lookYaw = s.getOrDefaultGeckolibData(AvatarTickets.LOOK_YAW, 0f);
        float effLean = Math.min(lean, 120f);
        float headBack = Mth.clamp(effLean - lookPitch, -35f, 70f);
        float headTurn = Mth.clamp(-lookYaw, -55f, 55f);
        // the neck takes a share through the chest so the bend reads as a spine, not a broken neck
        snapshots.get("chest").ifPresent(b -> b.setRotX(b.getRotX() + Mth.DEG_TO_RAD * headBack * 0.18f));
        snapshots.get("head").ifPresent(b -> b.setRotX(b.getRotX() + Mth.DEG_TO_RAD * headBack * 0.82f)
                .setRotY(b.getRotY() + Mth.DEG_TO_RAD * headTurn));
        // the cape: the clip's drape plus a chained spring driven by the flight (see FlightAvatars.Cape)
        float top = s.getOrDefaultGeckolibData(AvatarTickets.CAPE_TOP, 0f);
        float mid = s.getOrDefaultGeckolibData(AvatarTickets.CAPE_MID, 0f);
        float low = s.getOrDefaultGeckolibData(AvatarTickets.CAPE_LOW, 0f);
        float side = s.getOrDefaultGeckolibData(AvatarTickets.CAPE_SIDE, 0f);
        snapshots.get("cape").ifPresent(b -> b.setRotX(b.getRotX() + Mth.DEG_TO_RAD * top).setRotZ(b.getRotZ() + Mth.DEG_TO_RAD * side));
        snapshots.get("cape_mid").ifPresent(b -> b.setRotX(b.getRotX() + Mth.DEG_TO_RAD * mid));
        snapshots.get("cape_low").ifPresent(b -> b.setRotX(b.getRotX() + Mth.DEG_TO_RAD * low));
    }

    // ------------------------------------------------------------------ model and clips

    static final class Model extends GeoModel<FlightAvatarEntity> {
        @Override
        public Identifier getModelResource(GeoRenderState renderState) {
            return MODEL;
        }

        @Override
        public Identifier getTextureResource(GeoRenderState renderState) {
            return renderState.getOrDefaultGeckolibData(AvatarTickets.SKIN, STEVE);
        }

        @Override
        public Identifier getAnimationResource(FlightAvatarEntity animatable) {
            return MODEL;
        }
    }

    private static RawAnimation loop(String name) {
        return RawAnimation.begin().thenLoop(name);
    }

    static final RawAnimation HOVER = loop("hover"), CRUISE = loop("cruise"), SURGE = loop("surge"), DIVE = loop("dive"), SWAY = loop("sway");
    static final RawAnimation LEVITATE_HOVER = loop("levitate_hover"), LEVITATE_DRIFT = loop("levitate_drift");
    static final RawAnimation LICH_HOVER = loop("lich_hover"), LICH_DRIFT = loop("lich_drift");
    static final RawAnimation TAKEOFF = RawAnimation.begin().thenPlay("takeoff");
    static final RawAnimation LAND = RawAnimation.begin().thenPlay("land");
    static final RawAnimation LAND_HARD = RawAnimation.begin().thenPlay("land_hard");
    static final RawAnimation CAST = RawAnimation.begin().thenPlay("cast");
    static final RawAnimation SWING = RawAnimation.begin().thenPlay("swing");
    static final RawAnimation FLINCH = RawAnimation.begin().thenPlay("flinch");
    static final RawAnimation RELEASE = RawAnimation.begin().thenPlay("release");
    static final RawAnimation BRAKE = RawAnimation.begin().thenPlay("brake");
    static final RawAnimation ASTRAL_HOVER = loop("astral_hover"), ASTRAL_DRIFT = loop("astral_drift");
    static final RawAnimation FALL_SOFT = loop("fall_soft");

    /** The loop for a source in a mode. */
    static RawAnimation clipFor(String source, FlightView.Mode mode) {
        // the safe fall after a flight: the same for every source (the body is no longer flying)
        if (mode == FlightView.Mode.FALL) return FALL_SOFT;
        boolean still = mode == FlightView.Mode.HOVER || mode == FlightView.Mode.TAKEOFF || mode == FlightView.Mode.LANDING;
        if (source.endsWith(":levitation")) return still ? LEVITATE_HOVER : LEVITATE_DRIFT;
        if (source.endsWith(":lich")) return still ? LICH_HOVER : LICH_DRIFT;
        if (source.endsWith(":astral")) return still ? ASTRAL_HOVER : ASTRAL_DRIFT;
        return switch (mode) {
            case CRUISE -> CRUISE;
            case SURGE -> SURGE;
            case DIVE -> DIVE;
            case SWAY, GLIDE -> SWAY;
            default -> HOVER;
        };
    }

    /**
     * Installed into {@link FlightAvatarEntity#CONTROLLERS}: the pose loop; the one-shot takeoff and landings (played
     * faster when the player walks off a landing, so the recovery finishes on the standing pose instead of popping);
     * and the gestures over both (a swing, a cast, a flinch), which move only the bones they need.
     */
    public static void installControllers() {
        FlightAvatarEntity.CONTROLLERS = (avatar, controllers) -> {
            controllers.add(new AnimationController<FlightAvatarEntity>("main", 5, test -> {
                GeoRenderState st = test.renderState();
                String src = st.getOrDefaultGeckolibData(AvatarTickets.SOURCE, "");
                FlightView.Mode mode = st.getOrDefaultGeckolibData(AvatarTickets.MODE, FlightView.Mode.HOVER);
                float speed = st.getOrDefaultGeckolibData(AvatarTickets.SPEED, 0f);
                // loops run a little faster at speed (the cape and the limbs work harder), never slower than written;
                // the lich moves at a heavier, slower beat
                float rate = mode == FlightView.Mode.HOVER ? 1f : 0.85f + speed * 0.45f;
                test.setControllerSpeed(src.endsWith(":lich") ? rate * 0.7f : rate);
                return test.setAndContinue(clipFor(src, mode));
            }));
            controllers.add(new AnimationController<FlightAvatarEntity>("action", 2, test -> {
                test.setControllerSpeed(test.renderState().getOrDefaultGeckolibData(AvatarTickets.RUSH, false) ? 3f : 1f);
                return PlayState.STOP;
            })
                    .triggerableAnim("takeoff", TAKEOFF)
                    .triggerableAnim("land", LAND)
                    .triggerableAnim("land_hard", LAND_HARD)
                    .triggerableAnim("brake", BRAKE));
            controllers.add(new AnimationController<FlightAvatarEntity>("gesture", 2, test -> PlayState.STOP)
                    .triggerableAnim("cast", CAST)
                    .triggerableAnim("swing", SWING)
                    .triggerableAnim("flinch", FLINCH)
                    .triggerableAnim("release", RELEASE));
        };
    }

    // ------------------------------------------------------------------ layers

    /** The player's own cape on the three cape bones (their cape texture, 64 x 32). */
    static final class CapeLayer extends CustomBoneTextureGeoLayer<FlightAvatarEntity, Void, State> {
        CapeLayer(FlightAvatarRenderer renderer, String bone) {
            super(renderer, bone, STEVE);
        }

        @Override
        public boolean shouldRenderBone(State state) {
            return state.hasGeckolibData(AvatarTickets.CAPE);
        }

        @Override
        protected Identifier getTextureResource(State state) {
            return state.getOrDefaultGeckolibData(AvatarTickets.CAPE, STEVE);
        }

        @Override
        protected @Nullable RenderType getRenderType(State state, Identifier texture) {
            return RenderTypes.entitySolid(texture);
        }
    }

    /** The lich's shroud bands in their own texture (a torn hem: cut out, and seen from both sides). */
    static final class ShroudLayer extends CustomBoneTextureGeoLayer<FlightAvatarEntity, Void, State> {
        ShroudLayer(FlightAvatarRenderer renderer, String bone) {
            super(renderer, bone, SHROUD);
        }

        @Override
        public boolean shouldRenderBone(State state) {
            return state.getOrDefaultGeckolibData(AvatarTickets.SOURCE, "").endsWith(":lich");
        }

        @Override
        protected Identifier getTextureResource(State state) {
            return SHROUD;
        }

        @Override
        protected @Nullable RenderType getRenderType(State state, Identifier texture) {
            return RenderTypes.entityCutout(texture); // not culled: the bands are seen from both sides
        }
    }

    /**
     * The astral spirit's tinted skin at submit order 1. The base pass limits it to the body's nearest surface.
     */
    static final class SpiritLayer extends TextureLayerGeoLayer<FlightAvatarEntity, Void, State> {
        SpiritLayer(FlightAvatarRenderer renderer) {
            super(renderer, STEVE, RenderTypes::entityTranslucentCull);
        }

        @Override
        protected Identifier getTextureResource(State state) {
            return state.getOrDefaultGeckolibData(AvatarTickets.SKIN, STEVE);
        }

        @Override
        public void submitRenderTask(RenderPassInfo<State> info, SubmitNodeCollector renderTasks) {
            if (info.renderState().getOrDefaultGeckolibData(AvatarTickets.SPIRIT, false)
                    && !Minecraft.getInstance().gameRenderer.useImprovedTransparency()) {
                super.submitRenderTask(info, renderTasks);
            }
        }
    }

    /** Held items in the avatar's hands, like the vanilla model holds them. */
    static final class HeldItems extends BlockAndItemGeoLayer<FlightAvatarEntity, Void, State> {
        HeldItems(EntityRendererProvider.Context context, FlightAvatarRenderer renderer) {
            super(context, renderer);
        }

        @Override
        protected List<RenderData> getRelevantBones(FlightAvatarEntity avatar, @Nullable Void relatedObject, State state, float partialTick) {
            List<RenderData> out = new ArrayList<>(2);
            HumanoidArm main = avatar.getMainArm();
            for (HumanoidArm arm : HumanoidArm.values()) {
                ItemStack stack = avatar.getItemBySlot(arm == main ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
                if (stack.isEmpty()) continue;
                ItemDisplayContext ctx = arm == HumanoidArm.RIGHT ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                ItemStackRenderState item = RenderUtil.createRenderStateForItem(stack, itemModelResolver, ctx, avatar);
                out.add(RenderData.item(arm == HumanoidArm.RIGHT ? "right_item" : "left_item", ctx, item));
            }
            return out;
        }

        @Override
        public void addRenderData(FlightAvatarEntity avatar, @Nullable Void relatedObject, State state, float partialTick) {
            List<RenderData> contents = getRelevantBones(avatar, relatedObject, state, partialTick);
            if (!contents.isEmpty()) state.addGeckolibData(BlockAndItemGeoLayer.CONTENTS, contents);
        }

        @Override
        protected void submitItemStackRender(PoseStack poseStack, GeoBone bone, ItemStackRenderState stackState,
                                             ItemDisplayContext displayContext, State renderState, SubmitNodeCollector renderTasks, int packedLight) {
            poseStack.pushPose();
            poseStack.rotateDegrees(Axis.XN, 90f);
            poseStack.translate(0, 0.125f, -0.0625f);
            super.submitItemStackRender(poseStack, bone, stackState, displayContext, renderState, renderTasks, packedLight);
            poseStack.popPose();
        }
    }
}
