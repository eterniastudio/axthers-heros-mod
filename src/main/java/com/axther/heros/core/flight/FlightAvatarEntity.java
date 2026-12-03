package com.axther.heros.core.flight;

import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.level.Level;

import java.util.function.BiConsumer;

/**
 * The body a flying player is drawn with in the stylized flight poses: a client-only stand-in (never added to a
 * level, never saved) that copies the player's position, heading and equipment each tick, so GeckoLib can pose a
 * jointed copy of the player's skin with elbows and knees and still draw their armor and held items. The client
 * installs the animation controllers ({@link #CONTROLLERS}); the entity carries no logic of its own.
 */
public class FlightAvatarEntity extends net.minecraft.world.entity.PathfinderMob implements GeoEntity {
    /** Installed by the flight client: the avatar's animation controllers. */
    public static BiConsumer<FlightAvatarEntity, AnimatableManager.ControllerRegistrar> CONTROLLERS = (e, r) -> {};

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    /** Client: drawn as a pale, see-through spirit (an astral projection seen by its own projector). */
    public boolean spirit;
    public boolean coasting;
    public float previousSpeed;
    public int diveMemory, pullUpTicks;
    /** The player this avatar stands in for (entity id), set by the client. */
    public int playerId = -1;
    public HumanoidArm mainArm = HumanoidArm.RIGHT;

    public FlightAvatarEntity(EntityType<? extends FlightAvatarEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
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
