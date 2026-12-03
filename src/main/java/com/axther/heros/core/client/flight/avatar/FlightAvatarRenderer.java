package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.client.flight.avatar.FlightAvatars.AfterimageClips;
import com.axther.heros.core.client.flight.avatar.FlightAvatars.StandIn;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.FlightAvatarEntity;
import com.axther.heros.core.flight.SonicPower;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.layer.BlockAndItemGeoLayer;
import software.bernie.geckolib.renderer.layer.ItemArmorGeoLayer;
import software.bernie.geckolib.renderer.specialty.DynamicGeoEntityRenderer;
import software.bernie.geckolib.util.Color;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Draws the flight avatar: the player's skin on a jointed GeckoLib rig, with their armor, held items and cape. Three
 * controllers play the clips ({@code main}: the sustained pose, {@code action}: takeoff, landings and the brake,
 * {@code gesture}: a swing, a cast, a flinch, a sonic break); {@link PoseBlender} crossfades every change between them,
 * and procedural layers add what clips cannot know: the bank of the turn, the shiver of the wind at Mach, the head
 * following the aim and the cape following the air.
 */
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
    /** The lich's shroud, drawn in its own texture and only for the lich. */
    static final String[] SHROUD_BONES = {"shroud_hood", "shroud_hood_tip", "shroud_hood_tail", "shroud_chest",
            "shroud_sleeve_right", "shroud_cuff_right", "shroud_sleeve_left", "shroud_cuff_left",
            "shroud_front", "shroud_front_hem", "shroud_back", "shroud_back_hem", "shroud_left", "shroud_left_hem",
            "shroud_right", "shroud_right_hem"};
    static final String[] SHROUD_PANELS = {"shroud_front", "shroud_back", "shroud_left", "shroud_right"};
    static final ResourceLocation SHROUD = AxthersHeros.id("textures/entity/core/flight_shroud.png");
    private static final ResourceLocation FALLBACK_SKIN = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private static final Color SPIRIT_TINT = Color.ofRGBA(188, 214, 244, 132);

    static final String[] ACTIONS = {"takeoff", "land", "land_hard", "launch_stride", "touchdown_step", "landing_skid", "landing_crater", "brake",
            "water_dive", "water_breach", "reverse_turn", "touchdown_run", "takeoff_vertical"};
    static final String[] GESTURES = {"cast", "swing", "flinch", "release"};
    /** One-shot sustained clips: played once and held on their last frame. */
    private static final Set<String> HELD = Set.of("afterimage_pullout");

    public FlightAvatarRenderer(EntityRendererProvider.Context context) {
        super(context, new Model());
        addRenderLayer(new ItemArmorGeoLayer<>(this) {
            @Override
            protected @Nullable ItemStack getArmorItemForBone(GeoBone bone, FlightAvatarEntity e) {
                return switch (bone.getName()) {
                    case "armor_head" -> e.getItemBySlot(EquipmentSlot.HEAD);
                    case "armor_body", "armor_right_arm", "armor_left_arm" -> e.getItemBySlot(EquipmentSlot.CHEST);
                    case "armor_left_leg", "armor_right_leg" -> e.getItemBySlot(EquipmentSlot.LEGS);
                    case "armor_left_foot", "armor_right_foot" -> e.getItemBySlot(EquipmentSlot.FEET);
                    default -> null;
                };
            }

            @Override
            protected ModelPart getModelPartForBone(GeoBone bone, EquipmentSlot slot, ItemStack stack, FlightAvatarEntity e, HumanoidModel<?> model) {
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
            @Override
            protected @Nullable ItemStack getStackForBone(GeoBone bone, FlightAvatarEntity avatar) {
                HumanoidArm arm = switch (bone.getName()) {
                    case "right_item" -> HumanoidArm.RIGHT;
                    case "left_item" -> HumanoidArm.LEFT;
                    default -> null;
                };
                if (arm == null) return null;
                return arm == avatar.mainArm ? avatar.getMainHandItem() : avatar.getOffhandItem();
            }

            @Override
            protected void renderStackForBone(PoseStack stack, GeoBone bone, ItemStack item, FlightAvatarEntity avatar,
                                              MultiBufferSource buffers, float partial, int light, int overlay) {
                stack.pushPose();
                // the item bones point down the forearm; turn the stack to the vanilla hand's frame
                stack.mulPose(Axis.XN.rotationDegrees(90));
                stack.translate(0, 0.125, -0.0625);
                super.renderStackForBone(stack, bone, item, avatar, buffers, partial, light, overlay);
                stack.popPose();
            }

            @Override
            protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack, FlightAvatarEntity avatar) {
                return bone.getName().equals("right_item") ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            }
        });
    }

    @Override
    public Color getRenderColor(FlightAvatarEntity avatar, float pt, int light) {
        return avatar.spirit ? SPIRIT_TINT : Color.WHITE;
    }

    @Override
    public RenderType getRenderType(FlightAvatarEntity avatar, ResourceLocation texture, MultiBufferSource buffers, float pt) {
        return avatar.spirit ? RenderType.entityTranslucent(texture) : super.getRenderType(avatar, texture, buffers, pt);
    }

    @Override
    protected @Nullable ResourceLocation getTextureOverrideForBone(GeoBone bone, FlightAvatarEntity e, float partialTick) {
        if (bone.getName().startsWith("shroud")) return SHROUD;
        AbstractClientPlayer p = player(e);
        if (bone.getName().startsWith("cape") && p != null) return p.getSkin().capeTexture();
        return null;
    }

    static @Nullable AbstractClientPlayer player(FlightAvatarEntity e) {
        return e.level().getEntity(e.playerId) instanceof AbstractClientPlayer p ? p : null;
    }

    // ------------------------------------------------------------------ the model and its procedural layers

    static final class Model extends GeoModel<FlightAvatarEntity> {
        @Override
        public ResourceLocation getModelResource(FlightAvatarEntity e) {
            return AxthersHeros.id("geo/hero_flight.geo.json");
        }

        @Override
        public ResourceLocation getAnimationResource(FlightAvatarEntity e) {
            return AxthersHeros.id("animations/hero_flight.animation.json");
        }

        @Override
        public ResourceLocation getTextureResource(FlightAvatarEntity e) {
            AbstractClientPlayer p = player(e);
            return p == null ? FALLBACK_SKIN : p.getSkin().texture();
        }

        @Override
        public void setCustomAnimations(FlightAvatarEntity e, long instance, AnimationState<FlightAvatarEntity> state) {
            AbstractClientPlayer p = player(e);
            if (p == null) return;
            float pt = state.getPartialTick();
            boolean lich = FlightService.LICH.equals(FlightPoses.INSTANCE.source(e.playerId));
            boolean hero = FlightService.HERO.equals(FlightPoses.INSTANCE.source(e.playerId));
            showParts(e, p, lich);
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(e.playerId, pt);
            StandIn s = FlightAvatars.of(e);
            double time = (e.tickCount + pt) / 20.0;
            String playing = playing(e, instance);
            if (s != null) s.blender.apply(this, time, playing, FlightAvatarRenderer::blendSeconds);
            if (lich && (pose.mode() == FlightView.Mode.TAKEOFF || pose.mode() == FlightView.Mode.LANDING)) flareShroud();
            if (hero && s != null) {
                bankLayer(s, pose, time, playing);
                machShiver(pose, time, e.playerId);
                String[] parts = playing.split("\\|", -1);
                boolean beat = parts.length > 1 && !(parts[1].isEmpty() && parts[2].isEmpty());
                boolean trail = logical(parts[0]).equals("afterimage_skim_trail") && !beat;
                HandReach.apply(this, s, p, pose, Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot), pt, time, trail, parts[0].endsWith("_mirror"));
            }
            head(e, p, pose, pt, hero);
            FlightAvatars.Cape cape = FlightAvatars.cape(p);
            if (cape != null) {
                addRotX("cape", cape.top);
                addRotX("cape_mid", cape.mid);
                addRotX("cape_low", cape.low);
            }
        }

        private void showParts(FlightAvatarEntity e, AbstractClientPlayer p, boolean lich) {
            boolean slim = p.getSkin().model() == PlayerSkin.Model.SLIM;
            for (String side : new String[]{"left", "right"}) {
                for (String segment : new String[]{"_arm", "_forearm"}) {
                    hide(side + segment + "_w", slim);
                    hide(side + segment + "_s", !slim);
                }
            }
            for (String[] layer : LAYERS) hide(layer[0], !p.isModelPartShown(PlayerModelPart.valueOf(layer[1])));
            for (String bone : SHROUD_BONES) hide(bone, !lich);
            hide("shroud", !lich);
            boolean noCape = lich || e.spirit || p.getSkin().capeTexture() == null || !p.isModelPartShown(PlayerModelPart.CAPE)
                    || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
            hide("cape", noCape);
        }

        /** The lich's skirt flares out as it lifts off and settles. */
        private void flareShroud() {
            for (String panel : SHROUD_PANELS) {
                addRotX(panel, -20f);
                addRotX(panel + "_hem", -75f);
            }
        }

        /**
         * Bank intensity: below the bank where a carve clip takes over, the travel pose leans toward the carve by the
         * left/right-antisymmetric half of the authored carve pair, so a gentle turn already reads as one.
         */
        private void bankLayer(StandIn s, FlightView.Pose pose, double time, String playing) {
            String[] parts = playing.split("\\|", -1);
            // off while a beat (takeoff, landing, brake) owns the body
            boolean beat = parts.length > 1 && !parts[1].isEmpty();
            float target = BANK_LAYER_CLIPS.contains(logical(parts[0])) && !beat ? 1f : 0f;
            double dt = Double.isNaN(s.bankLayerTime) ? 0 : Mth.clamp(time - s.bankLayerTime, 0, 0.1);
            s.bankLayerTime = time;
            s.bankLayer += (target - s.bankLayer) * (float) (1 - Math.exp(-dt / 0.15));
            float k = Mth.clamp(pose.bank() / BANK_LAYER_FULL, -1f, 1f) * BANK_LAYER_SHARE * s.bankLayer;
            if (Math.abs(k) < 1e-3f) return;
            for (Map.Entry<String, float[]> entry : CARVE_ANTISYMMETRY.entrySet()) {
                float[] d = entry.getValue();
                // the clip's degrees, converted the way GeckoLib converts Bedrock rotations (x and y negated)
                getBone(entry.getKey()).ifPresent(b -> {
                    b.setRotX(b.getRotX() - d[0] * k * Mth.DEG_TO_RAD);
                    b.setRotY(b.getRotY() - d[1] * k * Mth.DEG_TO_RAD);
                    b.setRotZ(b.getRotZ() + d[2] * k * Mth.DEG_TO_RAD);
                });
            }
        }

        /** Past Mach the air pressure makes the limbs shiver, faintly. */
        private void machShiver(FlightView.Pose pose, double time, int seed) {
            float amount = Mth.clamp((pose.speed01() - 0.8f) / 0.2f, 0f, 1f);
            if (amount <= 0f) return;
            double t = time * Mth.TWO_PI * 9.0 + seed * 1.7;
            addRotX("left_forearm", (float) Math.sin(t) * 0.9f * amount);
            addRotX("right_forearm", (float) Math.sin(t * 1.13 + 1) * 0.9f * amount);
            addRotX("left_shin", (float) Math.sin(t * 0.91 + 2) * 1.1f * amount);
            addRotX("right_shin", (float) Math.sin(t * 1.07 + 3) * 1.1f * amount);
        }

        /** The head looks where the player looks, within what the neck allows from the body's lean and heading. */
        private void head(FlightAvatarEntity e, AbstractClientPlayer p, FlightView.Pose pose, float pt, boolean hero) {
            GeoBone head = getBone("head").orElse(null);
            if (head == null) return;
            if (!hero) {
                head.setRotX(head.getRotX() + Mth.clamp(pose.pitch() - p.getXRot(), -35, 70) * Mth.DEG_TO_RAD);
                head.setRotY(head.getRotY() - Mth.clamp(Mth.wrapDegrees(p.yHeadRot - e.yBodyRot), -55, 55) * Mth.DEG_TO_RAD);
                return;
            }
            switch (pose.mode()) {
                case CRUISE, SWAY, SURGE, DIVE, HOVER -> {
                    float aimed = Aerobatics.bodyAim(p, pt);
                    float aimPitch = Mth.lerp(pt, p.xRotO, p.getXRot());
                    float lean = Mth.clamp(pose.pitch() - aimPitch, -24f, 73f);
                    // assigned relative to the parent once: the rig itself already rotates through a loop
                    head.setRotX(Mth.lerp(aimed, lean, 67f) * Mth.DEG_TO_RAD);
                    float yaw = Mth.rotLerp(pt, p.yRotO, p.getYRot());
                    float modelYaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
                    head.setRotY(-Mth.clamp(Mth.wrapDegrees(yaw - modelYaw), -22f, 22f) * (1 - aimed) * Mth.DEG_TO_RAD);
                }
                default -> {}
            }
        }

        private void hide(String name, boolean hidden) {
            getBone(name).ifPresent(b -> b.setHidden(hidden));
        }

        private void addRotX(String name, float degrees) {
            getBone(name).ifPresent(b -> b.setRotX(b.getRotX() + degrees * Mth.DEG_TO_RAD));
        }
    }

    /** Travel clips the bank layer leans (logical names). */
    private static final Set<String> BANK_LAYER_CLIPS = Set.of("anime_rush", "afterimage_drive", "afterimage_drift",
            "afterimage_mach", "afterimage_skim", "afterimage_climb", "afterimage_dive", "afterimage_boost", "afterimage_low_pass",
            "afterimage_skim_fast");
    /** Bank (degrees) at which the layer is fully on, and its share of the carve pose then. */
    private static final float BANK_LAYER_FULL = 30f, BANK_LAYER_SHARE = 0.55f;
    /**
     * (afterimage_carve_right - afterimage_carve_left) / 2, time-averaged, in the clips' Bedrock degrees: the part of
     * the authored carve that flips with the side of the turn.
     */
    private static final Map<String, float[]> CARVE_ANTISYMMETRY = Map.of(
            "chest", new float[]{0f, 22f, -10f},
            "hips", new float[]{0f, -8f, 2.5f},
            "left_arm", new float[]{22.8f, 11.5f, 20.8f},
            "left_forearm", new float[]{17.2f, -3.8f, 4.3f},
            "left_thigh", new float[]{36.2f, -2f, 2f},
            "left_shin", new float[]{-35.3f, 0f, 1.5f},
            "right_arm", new float[]{-22.7f, 11.5f, 20.7f},
            "right_forearm", new float[]{-17.3f, -3.7f, 4.3f},
            "right_thigh", new float[]{-36.2f, -2f, 2f},
            "right_shin", new float[]{35.2f, 0f, 1.5f});

    // ------------------------------------------------------------------ what plays and how it blends

    /** "main|action|gesture": the clips the controllers play this frame (empty when a one-shot controller is idle). */
    private static String playing(FlightAvatarEntity e, long instance) {
        AnimatableManager<FlightAvatarEntity> m = e.getAnimatableInstanceCache().getManagerForId(instance);
        Map<String, AnimationController<FlightAvatarEntity>> controllers = m.getAnimationControllers();
        return name(controllers.get("main")) + "|" + name(controllers.get("action")) + "|" + name(controllers.get("gesture"));
    }

    private static String name(@Nullable AnimationController<FlightAvatarEntity> c) {
        if (c == null || c.getCurrentAnimation() == null || c.getAnimationState() == AnimationController.State.STOPPED) return "";
        return c.getCurrentAnimation().animation().name();
    }

    private static String logical(String clip) {
        return clip.endsWith("_mirror") ? clip.substring(0, clip.length() - "_mirror".length()) : clip;
    }

    /** Seconds to crossfade a change: impacts land fast, recoveries and weight shifts ease out slowly. */
    static double blendSeconds(String before, String after) {
        String[] b = before.split("\\|", -1), a = after.split("\\|", -1);
        if (b.length < 3 || a.length < 3) return 0.25;
        double length = Double.MAX_VALUE;
        if (!a[2].equals(b[2])) length = Math.min(length, a[2].isEmpty() ? 0.22 : 0.07);
        if (!a[1].equals(b[1])) length = Math.min(length, a[1].isEmpty() ? 0.3 : 0.08);
        if (!a[0].equals(b[0])) length = Math.min(length, mainBlend(b[0], a[0]));
        return length == Double.MAX_VALUE ? 0 : length;
    }

    private static double mainBlend(String from, String to) {
        if (logical(from).equals(logical(to))) return 0.9; // a weight shift between twins
        if (to.startsWith("afterimage_carve") || from.startsWith("afterimage_carve")) return 0.2;
        if (to.startsWith("loop_") || isTrick(to) || isTrick(from)) return 0.14;
        if (to.equals("afterimage_pullout")) return 0.12;
        if (to.startsWith(AfterimageClips.HOVER)) return 0.45;
        if (to.startsWith("afterimage_mach")) return 0.25;
        return 0.3;
    }

    private static boolean isTrick(String clip) {
        return switch (clip) {
            case "front_tuck", "back_layout", "roll_left", "roll_right" -> true;
            default -> false;
        };
    }

    /** The sustained clip for an avatar (the logical name; {@link AfterimageClips#variant} picks the twin). */
    static String flyingClip(FlightAvatarEntity e) {
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(e.playerId, 1);
        if (pose.mode() == FlightView.Mode.FALL) return "fall_soft";
        ResourceLocation source = FlightPoses.INSTANCE.source(e.playerId);
        boolean still = switch (pose.mode()) {
            case HOVER, TAKEOFF, LANDING -> true;
            default -> false;
        };
        if (FlightService.LEVITATION.equals(source)) return still ? "levitate_hover" : "levitate_drift";
        if (FlightService.LICH.equals(source)) return still ? "lich_hover" : "lich_drift";
        if (FlightService.ASTRAL.equals(source)) return still ? "astral_hover" : "astral_drift";
        AbstractClientPlayer p = player(e);
        if (p == null) return "hover";
        if (FlightService.HERO.equals(source)) return heroClip(p, e.playerId);
        StandIn s = FlightAvatars.of(e);
        return otherClip(p, pose, e.playerId, s);
    }

    private static String heroClip(AbstractClientPlayer p, int id) {
        AirAction trick = Aerobatics.trick(p);
        if (trick != null) {
            return switch (trick) {
                case FRONT -> "front_tuck";
                case BACK -> "back_layout";
                case LEFT_ROLL -> "roll_left";
                default -> "roll_right";
            };
        }
        String loop = Aerobatics.loopClip(p);
        return loop != null ? loop : FlightPoses.INSTANCE.travelClip(id);
    }

    /** The generic avatar's clip set (kept for any humanoid source drawn on the rig other than the hero). */
    private static String otherClip(AbstractClientPlayer p, FlightView.Pose pose, int id, @Nullable StandIn s) {
        if (pose.mode() == FlightView.Mode.DIVE) {
            return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -6, 0)) ? "dive" : "dive_brace";
        }
        if (s != null && s.pullUpTicks > 0) return "pull_up";
        SonicPower power = FlightPoses.INSTANCE.sonicPower(id);
        boolean highSpeed = power == SonicPower.SECOND || power == SonicPower.THIRD;
        if (Math.abs(pose.bank()) > 16) {
            String side = pose.bank() > 0 ? "right" : "left";
            return (highSpeed ? "sonic_carve_" : "bank_") + side;
        }
        boolean local = p == Minecraft.getInstance().player;
        boolean coasting = local ? FlightController.lastInput().forward() == 0 : s != null && s.coasting;
        if (pose.speed01() > 0.36 && coasting) return highSpeed ? "sonic_airbrake" : "coast";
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
            Map<String, RawAnimation> clips = new HashMap<>();
            // transitions are 0: PoseBlender crossfades every change, in and out, from what was on screen
            AnimationController<FlightAvatarEntity> main = new AnimationController<>(avatar, "main", 0, state -> {
                String clip = AfterimageClips.variant(flyingClip(avatar), FlightAvatars.of(avatar));
                return state.setAndContinue(clips.computeIfAbsent(clip, name -> HELD.contains(name)
                        ? RawAnimation.begin().thenPlayAndHold(name) : RawAnimation.begin().thenLoop(name)));
            });
            main.setAnimationSpeedHandler(a -> {
                StandIn s = FlightAvatars.of(a);
                return s == null ? 1.0 : (double) s.tempo;
            });
            controllers.add(main);

            AnimationController<FlightAvatarEntity> action = new AnimationController<>(avatar, "action", 0, state -> PlayState.STOP);
            for (String name : ACTIONS) action.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
            action.setAnimationSpeedHandler(a -> FlightPoses.INSTANCE.rushing(a.playerId) ? 3.0 : 1.0);
            controllers.add(action);

            AnimationController<FlightAvatarEntity> gesture = new AnimationController<>(avatar, "gesture", 0, state -> PlayState.STOP);
            for (String name : GESTURES) gesture.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
            for (SonicPower power : SonicPower.values()) {
                if (power.gesture != null) gesture.triggerableAnim(power.gesture, RawAnimation.begin().thenPlay(power.gesture));
            }
            controllers.add(gesture);
        };
    }
}
