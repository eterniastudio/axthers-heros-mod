package com.axther.heros.core.client.flight.avatar;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import software.bernie.geckolib.animatable.GeoReplacedEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animatable.instance.SingletonAnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;

/**
 * The flight rig as GeckoLib's replacement for the player model: one shared animatable whose animation state is kept
 * per player (GeckoLib keys a replaced entity's controllers by that entity's id), so the rig is drawn for the real
 * player, not a stand-in entity, and one flier's clips never move another's bones.
 */
public final class HeroRig implements GeoReplacedEntity {
    public static final HeroRig INSTANCE = new HeroRig();

    private final Cache cache = new Cache(this);

    private HeroRig() {}

    @Override
    public EntityType<?> getReplacingEntityType() {
        return EntityType.PLAYER;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        FlightAvatarRenderer.controllers(controllers);
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    /** The player's animation state (created on first use). */
    AnimatableManager<?> manager(Player p) {
        return cache.getManagerForId(p.getId());
    }

    /** Drops a player's animation state, so their next flight starts from fresh controllers. */
    void forget(int playerId) {
        cache.forget(playerId);
    }

    void forgetAll() {
        cache.forgetAll();
    }

    private static final class Cache extends SingletonAnimatableInstanceCache {
        Cache(HeroRig rig) {
            super(rig);
        }

        void forget(long id) {
            managers.remove(id);
        }

        void forgetAll() {
            managers.clear();
        }
    }
}
