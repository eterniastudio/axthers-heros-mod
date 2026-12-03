package com.axther.heros.core.flight;

import net.minecraft.world.entity.player.Player;

public interface FlightHitbox {
    boolean axthersHeros$compactFlight();

    void axthersHeros$setCompactFlight(boolean compact);

    static boolean compact(Player player) {
        return ((FlightHitbox) player).axthersHeros$compactFlight();
    }

    static void refresh(Player player) {
        if (!player.hasData(FlightRegistry.FLIGHT) && !compact(player)) return;
        FlightData flight = FlightManager.data(player);
        boolean flying = player.level().isClientSide && !player.isLocalPlayer()
                ? flight.airborne : player.getAbilities().flying;
        boolean compact = flying && flight.active() && FlightConfig.get(FlightConfig.ENABLED)
                && player.isAlive() && !player.isSpectator() && !player.isPassenger()
                && !player.isSleeping() && !player.isFallFlying() && FlightProfiles.feel(flight.source).powered();
        ((FlightHitbox) player).axthersHeros$setCompactFlight(compact);
    }
}
