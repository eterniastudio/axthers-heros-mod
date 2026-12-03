package com.axther.heros.core.flight;

import net.minecraft.world.entity.player.Player;

/**
 * Mixed into {@link Player}: a compact, one-block-tall hitbox while in powered flight, so a flier fits through 1x1 gaps.
 */
public interface FlightHitbox {
    boolean axthersHeros$compactFlight();

    void axthersHeros$setCompactFlight(boolean compact);

    static boolean compact(Player player) {
        return ((FlightHitbox) player).axthersHeros$compactFlight();
    }

    /** Recomputes whether {@code player} should use the compact hitbox; cheap enough to call every tick. */
    static void refresh(Player player) {
        if (!player.hasData(FlightRegistry.FLIGHT) && !compact(player)) return;
        ((FlightHitbox) player).axthersHeros$setCompactFlight(wantsCompact(player));
    }

    private static boolean wantsCompact(Player player) {
        FlightData flight = FlightManager.data(player);
        if (!flight.active() || !FlightConfig.get(FlightConfig.ENABLED)) return false;
        // Remote players' abilities are not synced; the attachment's airborne flag stands in for them.
        boolean flying = player.level().isClientSide && !player.isLocalPlayer() ? flight.airborne : player.getAbilities().flying;
        return flying && player.isAlive() && !player.isSpectator() && !player.isPassenger() && !player.isSleeping()
                && !player.isFallFlying() && FlightProfiles.feel(flight.source).powered();
    }
}
