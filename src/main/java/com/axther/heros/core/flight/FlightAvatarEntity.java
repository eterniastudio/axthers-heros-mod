package com.axther.heros.core.flight;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.Level;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.function.BiConsumer;

/**
 * The body a flying player is drawn with in the flight poses: a client-only stand-in (never added to a level, never
 * saved) that copies the player's position, heading and equipment each tick so GeckoLib can pose a jointed copy of the
 * player's skin and still draw their armor and held items. It carries no logic; the client installs its animation
 * controllers through {@link #CONTROLLERS}.
 */
public class FlightAvatarEntity extends PathfinderMob implements GeoEntity {
    /** Installed by the flight client. */
    public static BiConsumer<FlightAvatarEntity, AnimatableManager.ControllerRegistrar> CONTROLLERS = (e, r) -> {};

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    /** Drawn as a pale, see-through spirit. */
    public boolean spirit;
    /** Entity id of the player this avatar stands in for. */
    public int playerId = -1;
    public HumanoidArm mainArm = HumanoidArm.RIGHT;

    public FlightAvatarEntity(EntityType<? extends FlightAvatarEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    @Override
    public HumanoidArm getMainArm() {
        return mainArm;
    }

    @Override
    public boolean hurt(DamageSource source, float damage) {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        CONTROLLERS.accept(this, controllers);
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
