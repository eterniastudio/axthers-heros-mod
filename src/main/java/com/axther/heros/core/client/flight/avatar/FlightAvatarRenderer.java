package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.core.flight.SonicPower;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.client.flight.FlightPoses;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import software.bernie.geckolib.animation.*;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.layer.ItemArmorGeoLayer;
import software.bernie.geckolib.renderer.layer.BlockAndItemGeoLayer;
import software.bernie.geckolib.renderer.specialty.DynamicGeoEntityRenderer;
import java.util.HashMap;
import java.util.Map;

public final class FlightAvatarRenderer extends DynamicGeoEntityRenderer<FlightAvatarEntity> {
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
    static final ResourceLocation SHROUD = AxthersHeros.id("textures/entity/core/flight_shroud.png");


    public FlightAvatarRenderer(EntityRendererProvider.Context context) {
        super(context, new Model());
        addRenderLayer(new ItemArmorGeoLayer<>(this) {
            @Override protected ItemStack getArmorItemForBone(GeoBone bone, FlightAvatarEntity e) {
                return switch (bone.getName()) {
                    case "armor_head" -> e.getItemBySlot(EquipmentSlot.HEAD);
                    case "armor_body", "armor_right_arm", "armor_left_arm" -> e.getItemBySlot(EquipmentSlot.CHEST);
                    case "armor_left_leg", "armor_right_leg" -> e.getItemBySlot(EquipmentSlot.LEGS);
                    case "armor_left_foot", "armor_right_foot" -> e.getItemBySlot(EquipmentSlot.FEET);
                    default -> null;
                };
            }
            @Override protected ModelPart getModelPartForBone(GeoBone bone, EquipmentSlot slot, ItemStack stack, FlightAvatarEntity e, HumanoidModel<?> model) {
                return switch (bone.getName()) {
                    case "armor_head" -> model.head;
                    case "armor_right_arm" -> model.rightArm;
                    case "armor_left_arm" -> model.leftArm;
                    case "armor_right_leg", "armor_right_foot" -> model.rightLeg;
                    case "armor_left_leg", "armor_left_foot" -> model.leftLeg;
                    default -> model.body;
                };
            }
        });
        addRenderLayer(new BlockAndItemGeoLayer<>(this) {
            @Override protected ItemStack getStackForBone(GeoBone bone, FlightAvatarEntity avatar) {
                HumanoidArm arm = switch(bone.getName()) {
                    case "right_item" -> HumanoidArm.RIGHT;
                    case "left_item" -> HumanoidArm.LEFT;
                    default -> null;
                };
                return arm == null ? null : arm == avatar.mainArm ? avatar.getMainHandItem() : avatar.getOffhandItem();
            }
            @Override protected void renderStackForBone(com.mojang.blaze3d.vertex.PoseStack stack, GeoBone bone,
                    ItemStack item, FlightAvatarEntity avatar, net.minecraft.client.renderer.MultiBufferSource buffers,
                    float partial, int light, int overlay) {
                stack.pushPose();
                stack.mulPose(com.mojang.math.Axis.XN.rotationDegrees(90));
                stack.translate(0, 0.125, -0.0625);
                super.renderStackForBone(stack, bone, item, avatar, buffers, partial, light, overlay);
                stack.popPose();
            }
            @Override protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack, FlightAvatarEntity avatar) {
                return bone.getName().equals("right_item") ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            }
        });
    }

    @Override public software.bernie.geckolib.util.Color getRenderColor(FlightAvatarEntity avatar, float pt, int light) {
        return avatar.spirit ? software.bernie.geckolib.util.Color.ofRGBA(188, 214, 244, 132)
                : software.bernie.geckolib.util.Color.WHITE;
    }

    @Override public net.minecraft.client.renderer.RenderType getRenderType(FlightAvatarEntity avatar, ResourceLocation texture,
            net.minecraft.client.renderer.MultiBufferSource buffers, float pt) {
        return avatar.spirit ? net.minecraft.client.renderer.RenderType.entityTranslucent(texture)
                : super.getRenderType(avatar, texture, buffers, pt);
    }

    static AbstractClientPlayer player(FlightAvatarEntity e) {
        return e.level().getEntity(e.playerId) instanceof AbstractClientPlayer p ? p : null;
    }

    @Override protected ResourceLocation getTextureOverrideForBone(GeoBone bone, FlightAvatarEntity e, float partialTick) {
        if (bone.getName().startsWith("shroud")) return SHROUD;
        var p = player(e);
        if (bone.getName().startsWith("cape") && p != null) return p.getSkin().capeTexture();
        return null;
    }

    static final class Model extends GeoModel<FlightAvatarEntity> {
        @Override public ResourceLocation getModelResource(FlightAvatarEntity e) { return AxthersHeros.id("geo/hero_flight.geo.json"); }
        @Override public ResourceLocation getAnimationResource(FlightAvatarEntity e) { return AxthersHeros.id("animations/hero_flight.animation.json"); }
        @Override public ResourceLocation getTextureResource(FlightAvatarEntity e) {
            var p = player(e);
            return p == null ? ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png") : p.getSkin().texture();
        }
        private void hide(String name, boolean hidden) {
            getBone(name).ifPresent(b -> b.setHidden(hidden));
        }
        @Override public void setCustomAnimations(FlightAvatarEntity e, long instance, AnimationState<FlightAvatarEntity> state) {
            var p = player(e);
            if (p == null) return;
            boolean slim = p.getSkin().model() == PlayerSkin.Model.SLIM;
            for (String side : new String[]{"left", "right"}) {
                for (String segment : new String[]{"_arm", "_forearm"}) {
                    hide(side + segment + "_w", slim);
                    hide(side + segment + "_s", !slim);
                }
            }
            for (String[] layer : LAYERS) hide(layer[0], !p.isModelPartShown(PlayerModelPart.valueOf(layer[1])));
            boolean lich = FlightPoses.INSTANCE.source(e.playerId).getPath().equals("lich");
            for (String bone : SHROUD_BONES) hide(bone, !lich);
            hide("shroud", !lich);
            hide("cape", lich || e.spirit || p.getSkin().capeTexture() == null || !p.isModelPartShown(PlayerModelPart.CAPE) || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty());
            var pose = FlightPoses.INSTANCE.pose(e.playerId, state.getPartialTick());
            if (lich && (pose.mode() == FlightView.Mode.TAKEOFF || pose.mode() == FlightView.Mode.LANDING)) {
                for (String panel : SHROUD_PANELS) {
                    getBone(panel).ifPresent(b -> b.setRotX(b.getRotX() - 20 * Mth.DEG_TO_RAD));
                    getBone(panel + "_hem").ifPresent(b -> b.setRotX(b.getRotX() - 75 * Mth.DEG_TO_RAD));
                }
            }
            getBone("head").ifPresent(b -> {
                if (FlightService.HERO.equals(FlightPoses.INSTANCE.source(e.playerId))) {
                    switch (pose.mode()) {
                        case CRUISE, SWAY, SURGE, DIVE, HOVER -> {
                            float pt = state.getPartialTick();
                            float turn = Aerobatics.bodyAim(p, pt);
                            float aimPitch = Mth.lerp(pt, p.xRotO, p.getXRot());
                            float lean = Mth.clamp(pose.pitch() - aimPitch, -24f, 73f);
                            // Assign the neck relative to its parent once. The rig already rotates through the loop.
                            b.setRotX(Mth.lerp(turn, lean, 67f) * Mth.DEG_TO_RAD);
                            float yaw = Mth.rotLerp(pt, p.yRotO, p.getYRot());
                            float modelYaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
                            b.setRotY(-Mth.clamp(Mth.wrapDegrees(yaw - modelYaw), -22f, 22f) * (1 - turn) * Mth.DEG_TO_RAD);
                        }
                        default -> {}
                    }
                    return;
                }
                b.setRotX(b.getRotX() + Mth.clamp(pose.pitch() - p.getXRot(), -35, 70) * Mth.DEG_TO_RAD);
                b.setRotY(b.getRotY() - Mth.clamp(Mth.wrapDegrees(p.yHeadRot - e.yBodyRot), -55, 55) * Mth.DEG_TO_RAD);
            });
            var cape = FlightAvatars.cape(p);
            if (cape != null) {
                getBone("cape").ifPresent(b -> b.setRotX(b.getRotX() + cape.top * Mth.DEG_TO_RAD));
                getBone("cape_mid").ifPresent(b -> b.setRotX(b.getRotX() + cape.mid * Mth.DEG_TO_RAD));
                getBone("cape_low").ifPresent(b -> b.setRotX(b.getRotX() + cape.low * Mth.DEG_TO_RAD));
            }
        }
    }

    static String flyingClip(FlightAvatarEntity e) {
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(e.playerId, 1);
        if (pose.mode() == FlightView.Mode.FALL) return "fall_soft";
        var flightSource = FlightPoses.INSTANCE.source(e.playerId);
        String source = flightSource.getPath();
        boolean still = pose.mode() == FlightView.Mode.HOVER || pose.mode() == FlightView.Mode.TAKEOFF || pose.mode() == FlightView.Mode.LANDING;
        if (source.equals("levitation")) return still ? "levitate_hover" : "levitate_drift";
        if (source.equals("lich") || source.equals("astral")) return source + (still ? "_hover" : "_drift");
        var p = player(e);
        if (p == null) return "hover";
        if (FlightService.HERO.equals(flightSource)) {
            var trick = Aerobatics.trick(p);
            if (trick != null) return switch (trick) {
                case FRONT -> "front_tuck";
                case BACK -> "back_layout";
                case LEFT_ROLL -> "roll_left";
                default -> "roll_right";
            };
            String loop = Aerobatics.loopClip(p);
            if (loop != null) return loop;
            return FlightPoses.INSTANCE.travelClip(e.playerId);
        }
        if (pose.mode() == FlightView.Mode.DIVE) {
            return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -6, 0)) ? "dive" : "dive_brace";
        }
        if (e.pullUpTicks > 0) return "pull_up";
        var power = FlightPoses.INSTANCE.sonicPower(e.playerId);
        boolean highSpeed = power == SonicPower.SECOND || power == SonicPower.THIRD;
        if (Math.abs(pose.bank()) > 16 && highSpeed) return pose.bank() > 0 ? "sonic_carve_right" : "sonic_carve_left";
        if (Math.abs(pose.bank()) > 16) return pose.bank() > 0 ? "bank_right" : "bank_left";
        boolean local = p == Minecraft.getInstance().player;
        if (pose.speed01() > 0.36 && (local ? FlightController.lastInput().forward() == 0 : e.coasting)) return highSpeed ? "sonic_airbrake" : "coast";
        if (pose.mode() == FlightView.Mode.SURGE) return power == SonicPower.FIRST ? "surge_peak" : "surge_build";
        if (pose.climb() > 0.12f) return "rise";
        if (pose.climb() < -0.12f) return "sink";
        return switch (pose.mode()) {
            case SWAY, GLIDE -> "sway";
            case CRUISE -> "cruise";
            default -> "hover";
        };
    }

    public static void installControllers() {
        FlightAvatarEntity.CONTROLLERS = (avatar, controllers) -> {
            Map<String, RawAnimation> loops = new HashMap<>();
            controllers.add(new AnimationController<>(avatar, "main", 4, state ->
                    state.setAndContinue(loops.computeIfAbsent(flyingClip(avatar), name -> name.equals("afterimage_pullout")
                            ? RawAnimation.begin().thenPlayAndHold(name) : RawAnimation.begin().thenLoop(name)))));
            var action = new AnimationController<FlightAvatarEntity>(avatar, "action", 2, state -> PlayState.STOP);
            for (String name : new String[]{"takeoff","land","land_hard","launch_stride","touchdown_step","landing_skid","landing_crater","brake"}) {
                action.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
            }
            action.setAnimationSpeedHandler(a -> FlightPoses.INSTANCE.rushing(a.playerId) ? 3.0 : 1.0);
            controllers.add(action);
            var gesture = new AnimationController<FlightAvatarEntity>(avatar, "gesture", 2, state -> PlayState.STOP);
            for (String name : new String[]{"cast", "swing", "flinch", "release"}) {
                gesture.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
            }
            for (var power : SonicPower.values()) {
                if (power.gesture != null) gesture.triggerableAnim(power.gesture, RawAnimation.begin().thenPlay(power.gesture));
            }
            controllers.add(gesture);
        };
    }
}
