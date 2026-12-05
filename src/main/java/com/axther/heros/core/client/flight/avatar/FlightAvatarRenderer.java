package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.client.flight.avatar.FlightAvatars.AfterimageClips;
import com.axther.heros.core.client.flight.avatar.FlightAvatars.StandIn;
import com.axther.heros.core.client.flight.mixin.LivingRendererAccess;
import com.axther.heros.core.client.flight.mixin.PlayerRendererAccess;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.SonicPower;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.ints.IntIntImmutablePair;
import it.unimi.dsi.fastutil.ints.IntIntPair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ElytraModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.SkullModelBase;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ElytraItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.SkullBlock;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import software.bernie.geckolib.animatable.client.GeoRenderProvider;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.cache.object.GeoCube;
import software.bernie.geckolib.cache.object.GeoQuad;
import software.bernie.geckolib.cache.object.GeoVertex;
import software.bernie.geckolib.constant.DataTickets;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoArmorRenderer;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.GeoReplacedEntityRenderer;
import software.bernie.geckolib.renderer.layer.BlockAndItemGeoLayer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;
import software.bernie.geckolib.util.Color;
import software.bernie.geckolib.util.RenderUtil;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Draws a flier on the flight rig in place of the player model: their skin on a jointed GeckoLib rig, with their armor,
 * elytra, held items and cape, through GeckoLib's replaced-entity renderer, so it is the player itself that is drawn
 * (hurt flash, invisibility, glowing and the name tag all follow the real player) and no second body is drawn under
 * it. Three controllers play the clips ({@code main}: the sustained pose, {@code action}: takeoff, landings and the
 * brake, {@code gesture}: a swing, a cast, a flinch, a sonic break); {@link PoseBlender} crossfades every change
 * between them, and procedural layers add what clips cannot know: the bank of the turn, the shoulders following the
 * arms, the shiver of the wind at Mach, the head and neck following the aim and the cape following the air.
 */
public final class FlightAvatarRenderer extends GeoReplacedEntityRenderer<AbstractClientPlayer, HeroRig> {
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
    private static final ResourceLocation ELYTRA = ResourceLocation.withDefaultNamespace("textures/entity/elytra.png");
    private static final Color SPIRIT_TINT = Color.ofRGBA(188, 214, 244, 132);
    /** The regular model's alpha for an invisible player who is still seen (0x26 of 0xFF). */
    private static final Color INVISIBLE_SEEN = Color.ofRGBA(255, 255, 255, 0x26);

    static final String[] ACTIONS = {"takeoff", "land", "land_hard", "launch_stride", "touchdown_step", "landing_skid", "landing_crater", "brake",
            "water_dive", "water_breach", "reverse_turn", "touchdown_run", "takeoff_vertical"};
    static final String[] GESTURES = {"cast", "swing", "flinch", "release",
            // each power's own hand (art/powers/power_gestures.py), with a left-leading twin
            "cast_grip", "cast_flick", "cast_sweep", "cast_cut", "cast_level", "cast_raise", "cast_draw", "cast_turn",
            "cast_grip_mirror", "cast_flick_mirror", "cast_sweep_mirror", "cast_cut_mirror", "cast_level_mirror", "cast_raise_mirror",
            "cast_draw_mirror", "cast_turn_mirror"};
    /** One-shot sustained clips: played once and held on their last frame. */
    private static final Set<String> HELD = Set.of("afterimage_pullout");

    private static @Nullable FlightAvatarRenderer instance;
    /** The player being drawn (render thread only; the rig is shared, this says whose skin and state it wears). */
    static @Nullable AbstractClientPlayer drawing;

    /** The viewer cannot see this player's body (invisible): only what they wear and hold is drawn, as in vanilla. */
    private boolean skinHidden;
    private @Nullable ResourceLocation textureOverride;
    private static final Map<ResourceLocation, IntIntPair> TEXTURE_SIZES = new HashMap<>();
    private static final IntIntPair NO_SIZE = IntIntImmutablePair.of(0, 0);

    /** Built with the entity renderers (and again on every resource reload), so its baked armor models stay current. */
    public static void create(EntityRendererProvider.Context context) {
        instance = new FlightAvatarRenderer(context);
        TEXTURE_SIZES.clear();
    }

    public static @Nullable FlightAvatarRenderer instance() {
        return instance;
    }

    private FlightAvatarRenderer(EntityRendererProvider.Context context) {
        super(context, new Model(), HeroRig.INSTANCE);
        addRenderLayer(new RigArmorLayer(this, context));
        addRenderLayer(new BlockAndItemGeoLayer<>(this) {
            @Override
            protected @Nullable ItemStack getStackForBone(GeoBone bone, HeroRig rig) {
                AbstractClientPlayer p = drawing;
                if (p == null || spirit(p)) return null;
                HumanoidArm arm = switch (bone.getName()) {
                    case "right_item" -> HumanoidArm.RIGHT;
                    case "left_item" -> HumanoidArm.LEFT;
                    default -> null;
                };
                if (arm == null) return null;
                ItemStack stack = arm == p.getMainArm() ? p.getMainHandItem() : p.getOffhandItem();
                return stack.isEmpty() ? null : stack;
            }

            @Override
            protected void renderStackForBone(PoseStack stack, GeoBone bone, ItemStack item, HeroRig rig,
                                              MultiBufferSource buffers, float partial, int light, int overlay) {
                AbstractClientPlayer p = drawing;
                if (p == null) return;
                stack.pushPose();
                // the item bones point down the forearm; turn the stack to the vanilla hand's frame
                stack.mulPose(Axis.XN.rotationDegrees(90));
                stack.translate(0, 0.125, -0.0625);
                Minecraft.getInstance().getItemRenderer().renderStatic(p, item, getTransformTypeForStack(bone, item, rig),
                        bone.getName().equals("left_item"), stack, buffers, p.level(), light, overlay, p.getId());
                stack.popPose();
            }

            @Override
            protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack, HeroRig rig) {
                return bone.getName().equals("right_item") ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            }
        });
        addRenderLayer(new ElytraLayer(this, context));
    }

    static boolean spirit(AbstractClientPlayer p) {
        StandIn s = FlightAvatars.of(p.getId());
        return s != null && s.spirit;
    }

    // ------------------------------------------------------------------ drawing the player

    @Override
    public void render(AbstractClientPlayer p, float yaw, float pt, PoseStack stack, MultiBufferSource buffers, int light) {
        Minecraft mc = Minecraft.getInstance();
        drawing = p;
        skinHidden = p.isInvisible() && !spirit(p) && (mc.player == null || p.isInvisibleTo(mc.player)) && !mc.shouldEntityAppearGlowing(p);
        try {
            super.render(p, yaw, pt, stack, buffers, light);
        } finally {
            drawing = null;
            textureOverride = null;
            skinHidden = false;
        }
    }

    /**
     * The player's own name tag, drawn by their regular renderer (with its below-name score) after the rig, upright
     * over where the player is: the same tag, rules and event as when the regular model is drawn.
     */
    void nameTag(PlayerRenderer vanilla, AbstractClientPlayer p, float pt, PoseStack stack, MultiBufferSource buffers, int light) {
        RenderNameTagEvent event = new RenderNameTagEvent(p, p.getDisplayName(), vanilla, stack, buffers, light, pt);
        NeoForge.EVENT_BUS.post(event);
        if (event.canRender().isTrue() || event.canRender().isDefault() && ((LivingRendererAccess) vanilla).axh$shouldShowName(p)) {
            ((PlayerRendererAccess) vanilla).axh$renderNameTag(p, event.getContent(), stack, buffers, light, pt);
        }
    }

    /** The name tag is drawn by {@link #nameTag} outside the flight attitude, not here inside it. */
    @Override
    public void renderFinal(PoseStack stack, HeroRig rig, BakedGeoModel model, MultiBufferSource buffers, @Nullable VertexConsumer buffer,
                            float pt, int light, int overlay, int colour) {}

    /** The rig faces the flight heading (which leads the body in a turn), not the player's walking body yaw. */
    @Override
    protected void applyRotations(HeroRig rig, PoseStack stack, float age, float rotationYaw, float pt, float nativeScale) {
        StandIn s = currentEntity == null ? null : FlightAvatars.of(currentEntity.getId());
        super.applyRotations(rig, stack, age, s == null ? rotationYaw : Mth.rotLerp(pt, s.bodyYawO, s.bodyYaw), pt, nativeScale);
    }

    @Override
    public Color getRenderColor(HeroRig rig, float pt, int light) {
        AbstractClientPlayer p = drawing;
        if (p == null) return Color.WHITE;
        if (spirit(p)) return SPIRIT_TINT;
        // as on the regular model: an invisible player someone can still see (a spectator, a teammate) is drawn faint
        Minecraft mc = Minecraft.getInstance();
        if (p.isInvisible() && mc.player != null && !p.isInvisibleTo(mc.player)) return INVISIBLE_SEEN;
        return Color.WHITE;
    }

    @Override
    public @Nullable RenderType getRenderType(HeroRig rig, ResourceLocation texture, @Nullable MultiBufferSource buffers, float pt) {
        if (drawing != null && spirit(drawing)) return RenderType.entityTranslucent(texture);
        // invisible to the viewer: still hand the layers a buffer (the body's own cubes are skipped)
        if (skinHidden) return RenderType.entityCutoutNoCull(texture);
        return super.getRenderType(rig, texture, buffers, pt);
    }

    @Override
    public void renderCubesOfBone(PoseStack stack, GeoBone bone, VertexConsumer buffer, int light, int overlay, int colour) {
        if (!skinHidden) super.renderCubesOfBone(stack, bone, buffer, light, overlay, colour);
    }

    /** Per-bone textures: the cape wears the player's cape and the lich's shroud its own, on the skin's UV layout. */
    private @Nullable ResourceLocation textureForBone(GeoBone bone) {
        if (bone.getName().startsWith("shroud")) return SHROUD;
        AbstractClientPlayer p = drawing;
        if (bone.getName().startsWith("cape") && p != null) return p.getSkin().capeTexture();
        return null;
    }

    @Override
    public void renderRecursively(PoseStack stack, HeroRig rig, GeoBone bone, RenderType renderType, MultiBufferSource buffers,
                                  VertexConsumer buffer, boolean isReRender, float pt, int light, int overlay, int colour) {
        stack.pushPose();
        if (bone.isTrackingMatrices()) {
            RenderUtil.translateMatrixToBone(stack, bone);
            RenderUtil.translateToPivotPoint(stack, bone);
            RenderUtil.rotateMatrixAroundBone(stack, bone);
            RenderUtil.scaleMatrixForBone(stack, bone);
            Matrix4f poseState = new Matrix4f(stack.last().pose());
            Matrix4f localMatrix = RenderUtil.invertAndMultiplyMatrices(poseState, entityRenderTranslations);
            bone.setModelSpaceMatrix(RenderUtil.invertAndMultiplyMatrices(poseState, modelRenderTranslations));
            bone.setLocalSpaceMatrix(RenderUtil.translateMatrix(localMatrix, getRenderOffset(currentEntity, 1f).toVector3f()));
            bone.setWorldSpaceMatrix(RenderUtil.translateMatrix(new Matrix4f(localMatrix), currentEntity.position().toVector3f()));
            RenderUtil.translateAwayFromPivotPoint(stack, bone);
        } else {
            RenderUtil.prepMatrixForBone(stack, bone);
        }
        buffer = checkAndRefreshBuffer(isReRender, buffer, buffers, renderType);
        textureOverride = textureForBone(bone);
        RenderType override = textureOverride == null ? null : getRenderType(rig, textureOverride, buffers, pt);
        if (override != null) buffer = buffers.getBuffer(override);
        renderCubesOfBone(stack, bone, buffer, light, overlay, colour);
        if (override != null) buffer = buffers.getBuffer(renderType);
        textureOverride = null;
        if (!isReRender) applyRenderLayersForBone(stack, rig, bone, renderType, buffers, buffer, pt, light, overlay);
        buffer = checkAndRefreshBuffer(isReRender, buffer, buffers, renderType);
        renderChildBones(stack, rig, bone, renderType, buffers, buffer, isReRender, pt, light, overlay, colour);
        stack.popPose();
    }

    /** A bone drawn in another texture keeps the skin's UV layout: scale its UVs by the two textures' sizes. */
    @Override
    public void createVerticesOfQuad(GeoQuad quad, Matrix4f pose, Vector3f normal, VertexConsumer buffer, int light, int overlay, int colour) {
        if (textureOverride == null || currentEntity == null) {
            super.createVerticesOfQuad(quad, pose, normal, buffer, light, overlay, colour);
            return;
        }
        IntIntPair bone = textureSize(textureOverride), skin = textureSize(getTextureLocation(currentEntity));
        if (bone == NO_SIZE || skin == NO_SIZE) {
            super.createVerticesOfQuad(quad, pose, normal, buffer, light, overlay, colour);
            return;
        }
        Vector3f at = new Vector3f();
        for (GeoVertex vertex : quad.vertices()) {
            pose.transformPosition(vertex.position(), at);
            float u = vertex.texU() * skin.firstInt() / bone.firstInt();
            float v = vertex.texV() * skin.secondInt() / bone.secondInt();
            buffer.addVertex(at.x(), at.y(), at.z(), colour, u, v, overlay, light, normal.x(), normal.y(), normal.z());
        }
    }

    private static IntIntPair textureSize(ResourceLocation texture) {
        return TEXTURE_SIZES.computeIfAbsent(texture, id -> {
            IntIntPair size = RenderUtil.getTextureDimensions(id);
            return size == null ? NO_SIZE : size;
        });
    }

    // ------------------------------------------------------------------ what the player wears

    /**
     * Armor on the rig's armor bones: vanilla armor (dye, trims and glint), armor with its own model (NeoForge's
     * client item extensions, GeckoLib armor) and heads worn as helmets, each fitted to its bone like GeckoLib's own
     * armor layer, read from the player being drawn.
     */
    private static final class RigArmorLayer extends GeoRenderLayer<HeroRig> {
        private final HumanoidModel<LivingEntity> inner, outer;
        private final EntityModelSet models;

        RigArmorLayer(GeoRenderer<HeroRig> renderer, EntityRendererProvider.Context context) {
            super(renderer);
            models = context.getModelSet();
            inner = new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR));
            outer = new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
        }

        private static @Nullable EquipmentSlot slotFor(GeoBone bone) {
            return switch (bone.getName()) {
                case "armor_head" -> EquipmentSlot.HEAD;
                case "armor_body", "armor_right_arm", "armor_left_arm" -> EquipmentSlot.CHEST;
                case "armor_left_leg", "armor_right_leg" -> EquipmentSlot.LEGS;
                case "armor_left_foot", "armor_right_foot" -> EquipmentSlot.FEET;
                default -> null;
            };
        }

        private static ModelPart partFor(GeoBone bone, HumanoidModel<?> model) {
            return switch (bone.getName()) {
                case "armor_head" -> model.head;
                case "armor_right_arm" -> model.rightArm;
                case "armor_left_arm" -> model.leftArm;
                case "armor_right_leg", "armor_right_foot" -> model.rightLeg;
                case "armor_left_leg", "armor_left_foot" -> model.leftLeg;
                default -> model.body;
            };
        }

        @Override
        public void renderForBone(PoseStack stack, HeroRig rig, GeoBone bone, RenderType renderType, MultiBufferSource buffers,
                                  VertexConsumer buffer, float pt, int light, int overlay) {
            AbstractClientPlayer p = drawing;
            EquipmentSlot slot = slotFor(bone);
            if (p == null || slot == null || spirit(p)) return;
            ItemStack armor = p.getItemBySlot(slot);
            if (armor.isEmpty()) return;
            if (armor.getItem() instanceof BlockItem block && block.getBlock() instanceof AbstractSkullBlock skull) {
                if (slot == EquipmentSlot.HEAD) skull(stack, bone, armor, skull, buffers, light);
                return;
            }
            HumanoidModel<?> model = modelFor(p, armor, slot);
            ModelPart part = partFor(bone, model);
            if (part.cubes.isEmpty()) return;
            stack.pushPose();
            stack.scale(-1f, -1f, 1f);
            if (model instanceof GeoArmorRenderer<?> geo) {
                fit(stack, bone, part);
                geo.prepForRender(p, armor, slot, model, buffers, pt, 0f, 0f, 0f, 0f);
                geo.applyBoneVisibilityByPart(slot, part, model);
                geo.renderToBuffer(stack, null, light, overlay, Color.WHITE.argbInt());
            } else if (armor.getItem() instanceof ArmorItem item) {
                fit(stack, bone, part);
                vanillaPiece(stack, p, item, armor, slot, part, buffers, light, overlay);
            }
            stack.popPose();
        }

        private HumanoidModel<?> modelFor(AbstractClientPlayer p, ItemStack armor, EquipmentSlot slot) {
            HumanoidModel<LivingEntity> base = slot == EquipmentSlot.LEGS ? inner : outer;
            HumanoidModel<?> model = IClientItemExtensions.of(armor).getHumanoidArmorModel(p, armor, slot, base);
            if (model == base && GeoRenderProvider.of(armor).getGeoArmorRenderer(p, armor, slot, base) instanceof GeoArmorRenderer<?> geo) {
                return geo;
            }
            return model;
        }

        private static void vanillaPiece(PoseStack stack, AbstractClientPlayer p, ArmorItem item, ItemStack armor, EquipmentSlot slot,
                                         ModelPart part, MultiBufferSource buffers, int light, int overlay) {
            Holder<ArmorMaterial> material = item.getMaterial();
            boolean legs = slot == EquipmentSlot.LEGS;
            for (ArmorMaterial.Layer layer : material.value().layers()) {
                int color = layer.dyeable() ? DyedItemColor.getOrDefault(armor, -6265536) : -1;
                ResourceLocation texture = ClientHooks.getArmorTexture(p, armor, layer, legs, slot);
                part.render(stack, buffers.getBuffer(RenderType.armorCutoutNoCull(texture)), light, overlay, color);
            }
            ArmorTrim trim = armor.get(DataComponents.TRIM);
            if (trim != null) {
                TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager().getAtlas(Sheets.ARMOR_TRIMS_SHEET)
                        .getSprite(legs ? trim.innerTexture(material) : trim.outerTexture(material));
                part.render(stack, sprite.wrap(buffers.getBuffer(Sheets.armorTrimsSheet(trim.pattern().value().decal()))), light, overlay);
            }
            if (armor.hasFoil()) part.render(stack, buffers.getBuffer(RenderType.armorEntityGlint()), light, overlay);
        }

        /** Places and scales the armor part on the bone (GeckoLib's own fitting: the bone's first cube sets the size). */
        private static void fit(PoseStack stack, GeoBone bone, ModelPart part) {
            GeoCube cube = bone.getCubes().isEmpty() ? null : bone.getCubes().getFirst();
            ModelPart.Cube reference = part.cubes.getFirst();
            double sizeX = cube == null ? 1 : cube.size().x(), sizeY = cube == null ? 1 : cube.size().y(), sizeZ = cube == null ? 1 : cube.size().z();
            double armorX = Math.abs(reference.maxX - reference.minX), armorY = Math.abs(reference.maxY - reference.minY),
                    armorZ = Math.abs(reference.maxZ - reference.minZ);
            float scaleX = cube != null && armorX != 0 ? (float) (sizeX / armorX) : 1f;
            float scaleY = cube != null && armorY != 0 ? (float) (sizeY / armorY) : 1f;
            float scaleZ = cube != null && armorZ != 0 ? (float) (sizeZ / armorZ) : 1f;
            part.setPos(-(bone.getPivotX() - (bone.getPivotX() * scaleX - bone.getPivotX()) / scaleX),
                    -(bone.getPivotY() - (bone.getPivotY() * scaleY - bone.getPivotY()) / scaleY),
                    bone.getPivotZ() - (bone.getPivotZ() * scaleZ - bone.getPivotZ()) / scaleZ);
            part.xRot = -bone.getRotX();
            part.yRot = -bone.getRotY();
            part.zRot = bone.getRotZ();
            stack.scale(scaleX, scaleY, scaleZ);
        }

        private void skull(PoseStack stack, GeoBone bone, ItemStack armor, AbstractSkullBlock block, MultiBufferSource buffers, int light) {
            SkullBlock.Type type = block.getType();
            SkullModelBase model = SkullBlockRenderer.createSkullRenderers(models).get(type);
            RenderType renderType = SkullBlockRenderer.getRenderType(type, armor.get(DataComponents.PROFILE));
            stack.pushPose();
            RenderUtil.translateAndRotateMatrixForBone(stack, bone);
            stack.scale(1.1875f, 1.1875f, 1.1875f);
            stack.translate(-0.5f, 0f, -0.5f);
            SkullBlockRenderer.renderSkull(null, 0f, 0f, stack, buffers, light, model, renderType);
            stack.popPose();
        }
    }

    /** A worn elytra, folded on the back (the rig has no elytra glide of its own), in the player's elytra or cape texture. */
    private static final class ElytraLayer extends GeoRenderLayer<HeroRig> {
        private final ElytraModel<AbstractClientPlayer> model;

        ElytraLayer(GeoRenderer<HeroRig> renderer, EntityRendererProvider.Context context) {
            super(renderer);
            model = new ElytraModel<>(context.bakeLayer(ModelLayers.ELYTRA));
        }

        @Override
        public void renderForBone(PoseStack stack, HeroRig rig, GeoBone bone, RenderType renderType, MultiBufferSource buffers,
                                  VertexConsumer buffer, float pt, int light, int overlay) {
            AbstractClientPlayer p = drawing;
            if (p == null || !bone.getName().equals("armor_body") || spirit(p)) return;
            ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
            if (!(chest.getItem() instanceof ElytraItem)) return;
            PlayerSkin skin = p.getSkin();
            ResourceLocation texture = skin.elytraTexture() != null ? skin.elytraTexture()
                    : skin.capeTexture() != null && p.isModelPartShown(PlayerModelPart.CAPE) ? skin.capeTexture() : ELYTRA;
            stack.pushPose();
            // to the neck pivot, into the vanilla model's frame (y down), then the vanilla layer's offset
            stack.translate(bone.getPivotX() / 16f, bone.getPivotY() / 16f, bone.getPivotZ() / 16f);
            stack.scale(-1f, -1f, 1f);
            stack.translate(0f, 0f, 0.125f);
            // a model starts out young (the baby layout: half size, dropped); the regular renderer copies this every frame
            model.young = p.isBaby();
            model.setupAnim(p, 0f, 0f, p.tickCount + pt, 0f, 0f);
            model.renderToBuffer(stack, ItemRenderer.getArmorFoilBuffer(buffers, RenderType.armorCutoutNoCull(texture), chest.hasFoil()),
                    light, OverlayTexture.NO_OVERLAY);
            stack.popPose();
        }
    }

    // ------------------------------------------------------------------ the model and its procedural layers

    static final class Model extends GeoModel<HeroRig> {
        @Override
        public ResourceLocation getModelResource(HeroRig rig) {
            return AxthersHeros.id("geo/hero_flight.geo.json");
        }

        @Override
        public ResourceLocation getAnimationResource(HeroRig rig) {
            return AxthersHeros.id("animations/hero_flight.animation.json");
        }

        @Override
        public ResourceLocation getTextureResource(HeroRig rig) {
            AbstractClientPlayer p = drawing;
            return p == null ? FALLBACK_SKIN : p.getSkin().texture();
        }

        @Override
        public void setCustomAnimations(HeroRig rig, long instance, AnimationState<HeroRig> state) {
            if (!(state.getData(DataTickets.ENTITY) instanceof AbstractClientPlayer p)) return;
            float pt = state.getPartialTick();
            int id = p.getId();
            boolean lich = FlightService.LICH.equals(FlightPoses.INSTANCE.source(id));
            boolean hero = FlightService.HERO.equals(FlightPoses.INSTANCE.source(id));
            StandIn s = FlightAvatars.of(id);
            showParts(s, p, lich);
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(id, pt);
            double time = (p.tickCount + pt) / 20.0;
            String playing = playing(instance);
            if (s != null) s.blender.apply(this, time, playing, FlightAvatarRenderer::blendSeconds);
            if (lich && (pose.mode() == FlightView.Mode.TAKEOFF || pose.mode() == FlightView.Mode.LANDING)) flareShroud();
            girdle(pose, hero);
            if (hero && s != null) {
                bankLayer(s, pose, time, playing);
                machShiver(pose, time, id);
                String[] parts = playing.split("\\|", -1);
                boolean beat = parts.length > 1 && !(parts[1].isEmpty() && parts[2].isEmpty());
                boolean trail = logical(parts[0]).equals("afterimage_skim_trail") && !beat;
                HandReach.apply(this, s, p, pose, Mth.rotLerp(pt, s.bodyYawO, s.bodyYaw), pt, time, trail, parts[0].endsWith("_mirror"));
            }
            head(s, p, pose, pt, hero);
            FlightAvatars.Cape cape = FlightAvatars.cape(p);
            if (cape != null) {
                addRotX("cape", cape.top);
                addRotX("cape_mid", cape.mid);
                addRotX("cape_low", cape.low);
            }
        }

        private void showParts(@Nullable StandIn s, AbstractClientPlayer p, boolean lich) {
            boolean spirit = s != null && s.spirit;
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
            boolean noCape = lich || spirit || p.getSkin().capeTexture() == null || !p.isModelPartShown(PlayerModelPart.CAPE)
                    || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
            hide("cape", noCape);
        }

        /**
         * The shoulder girdle. Each shoulder rises with its arm's elevation (about a tenth of it past 50 degrees; the
         * arm hands the same angle back, so its direction is unchanged and only the joint lifts, the way a raised arm
         * shrugs the collarbone). In a carve the outside shoulder reaches forward and the inside one draws back, and at
         * speed the wind presses both back and down. Angles are set, not added: no clip keys these bones.
         */
        private void girdle(FlightView.Pose pose, boolean hero) {
            float lead = hero ? Mth.clamp(pose.bank() / 30f, -1f, 1f) : 0f;
            float press = hero ? smooth((pose.speed01() - 0.5f) / 0.5f) : 0f;
            for (int side = -1; side <= 1; side += 2) {
                // side +1: the right shoulder (render-space +x); its lift and reach are +z and +y
                String name = side > 0 ? "right" : "left";
                GeoBone shoulder = getBone(name + "_shoulder").orElse(null);
                GeoBone arm = getBone(name + "_arm").orElse(null);
                if (shoulder == null || arm == null) continue;
                Vector3f hand = new Vector3f(0f, -1f, 0f).rotateX(arm.getRotX()).rotateY(arm.getRotY()).rotateZ(arm.getRotZ());
                float elevation = (float) Math.acos(Mth.clamp(-hand.y, -1f, 1f)) * Mth.RAD_TO_DEG;
                float lift = smooth((elevation - 50f) / 130f) * 12f - press * 4f;
                float reach = -lead * 7f - press * 5f * side;
                shoulder.setRotX(0f);
                shoulder.setRotY(reach * Mth.DEG_TO_RAD);
                shoulder.setRotZ(side * lift * Mth.DEG_TO_RAD);
                // Z turns compose by adding: hand the lift back so the arm keeps its authored direction
                arm.setRotZ(arm.getRotZ() - side * lift * Mth.DEG_TO_RAD);
            }
        }

        private static float smooth(float t) {
            t = Mth.clamp(t, 0f, 1f);
            return t * t * (3f - 2f * t);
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

        /** The neck's share of a look; the head turns the rest on top of it. */
        private static final float NECK_SHARE = 0.4f;

        /**
         * The head looks where the player looks, within what the neck allows from the body's lean and heading. The
         * look is split between the neck and the head, so a nod bends at the base of the head instead of hinging it
         * like a lid.
         */
        private void head(@Nullable StandIn s, AbstractClientPlayer p, FlightView.Pose pose, float pt, boolean hero) {
            GeoBone head = getBone("head").orElse(null);
            GeoBone neck = getBone("neck").orElse(null);
            if (head == null) return;
            float bodyYaw = s == null ? p.yBodyRot : Mth.rotLerp(pt, s.bodyYawO, s.bodyYaw);
            if (neck == null) {
                neck = head;
            } else {
                neck.setRotX(0f);
                neck.setRotY(0f);
            }
            if (!hero) {
                float pitch = Mth.clamp(pose.pitch() - p.getXRot(), -35, 70) * Mth.DEG_TO_RAD;
                float yaw = -Mth.clamp(Mth.wrapDegrees(p.yHeadRot - bodyYaw), -55, 55) * Mth.DEG_TO_RAD;
                look(neck, head, pitch, yaw, true);
                return;
            }
            switch (pose.mode()) {
                case CRUISE, SWAY, SURGE, DIVE, HOVER -> {
                    float aimed = Aerobatics.bodyAim(p, pt);
                    float aimPitch = Mth.lerp(pt, p.xRotO, p.getXRot());
                    float lean = Mth.clamp(pose.pitch() - aimPitch, -24f, 73f);
                    // assigned relative to the parent once: the rig itself already rotates through a loop
                    float yaw = Mth.rotLerp(pt, p.yRotO, p.getYRot());
                    look(neck, head, Mth.lerp(aimed, lean, 67f) * Mth.DEG_TO_RAD,
                            -Mth.clamp(Mth.wrapDegrees(yaw - bodyYaw), -22f, 22f) * (1 - aimed) * Mth.DEG_TO_RAD, false);
                }
                default -> {}
            }
        }

        /** Shares a look between the neck and the head (added to the clip's head angles, or replacing them). */
        private static void look(GeoBone neck, GeoBone head, float pitch, float yaw, boolean add) {
            float share = neck == head ? 0f : NECK_SHARE;
            if (neck != head) {
                neck.setRotX(pitch * share);
                neck.setRotY(yaw * share);
            }
            head.setRotX((add ? head.getRotX() : 0f) + pitch * (1 - share));
            head.setRotY((add ? head.getRotY() : 0f) + yaw * (1 - share));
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

    /**
     * "main|action|gesture": the clips a player's controllers play this frame (empty when a one-shot controller is
     * idle). {@code instance} is the player's entity id.
     */
    private static String playing(long instance) {
        AnimatableManager<HeroRig> m = (AnimatableManager<HeroRig>) HeroRig.INSTANCE.getAnimatableInstanceCache().<HeroRig>getManagerForId(instance);
        Map<String, AnimationController<HeroRig>> controllers = m.getAnimationControllers();
        return name(controllers.get("main")) + "|" + name(controllers.get("action")) + "|" + name(controllers.get("gesture"));
    }

    private static String name(@Nullable AnimationController<HeroRig> c) {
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

    /** The sustained clip for a flier (the logical name; {@link AfterimageClips#variant} picks the twin). */
    static String flyingClip(AbstractClientPlayer p) {
        FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1);
        if (pose.mode() == FlightView.Mode.FALL) return "fall_soft";
        ResourceLocation source = FlightPoses.INSTANCE.source(p.getId());
        boolean still = switch (pose.mode()) {
            case HOVER, TAKEOFF, LANDING -> true;
            default -> false;
        };
        if (FlightService.LEVITATION.equals(source)) return still ? "levitate_hover" : "levitate_drift";
        if (FlightService.LICH.equals(source)) return still ? "lich_hover" : "lich_drift";
        if (FlightService.ASTRAL.equals(source)) return still ? "astral_hover" : "astral_drift";
        if (FlightService.HERO.equals(source)) return heroClip(p, p.getId());
        return otherClip(p, pose, p.getId(), FlightAvatars.of(p.getId()));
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

    /**
     * A player's controllers (GeckoLib builds a set per player the first time the rig is drawn for them). The rig is
     * shared, so the predicates read which player they are posing from the animation state, and the speed handlers
     * from the player being drawn.
     */
    static void controllers(AnimatableManager.ControllerRegistrar controllers) {
        Map<String, RawAnimation> clips = new HashMap<>();
        // transitions are 0: PoseBlender crossfades every change, in and out, from what was on screen
        AnimationController<HeroRig> main = new AnimationController<>(HeroRig.INSTANCE, "main", 0, state -> {
            if (!(state.getData(DataTickets.ENTITY) instanceof AbstractClientPlayer p)) return PlayState.STOP;
            String clip = AfterimageClips.variant(flyingClip(p), FlightAvatars.of(p.getId()));
            return state.setAndContinue(clips.computeIfAbsent(clip, name -> HELD.contains(name)
                    ? RawAnimation.begin().thenPlayAndHold(name) : RawAnimation.begin().thenLoop(name)));
        });
        main.setAnimationSpeedHandler(rig -> {
            StandIn s = drawing == null ? null : FlightAvatars.of(drawing.getId());
            return s == null ? 1.0 : (double) s.tempo;
        });
        controllers.add(main);

        AnimationController<HeroRig> action = new AnimationController<>(HeroRig.INSTANCE, "action", 0, state -> PlayState.STOP);
        for (String name : ACTIONS) action.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
        action.setAnimationSpeedHandler(rig -> drawing != null && FlightPoses.INSTANCE.rushing(drawing.getId()) ? 3.0 : 1.0);
        controllers.add(action);

        AnimationController<HeroRig> gesture = new AnimationController<>(HeroRig.INSTANCE, "gesture", 0, state -> PlayState.STOP);
        for (String name : GESTURES) gesture.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
        for (SonicPower power : SonicPower.values()) {
            if (power.gesture != null) gesture.triggerableAnim(power.gesture, RawAnimation.begin().thenPlay(power.gesture));
        }
        controllers.add(gesture);
    }
}
