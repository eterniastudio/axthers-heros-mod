package com.axther.heros.core.flight;

import com.axther.heros.core.flight.test.FlightGameTests;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Entry point of hero flight (common): config, registry, payloads, the server manager and its GameTests. The
 * client half is {@code core.client.flight.FlightClient}. See README.md.
 */
public final class FlightModule {
    private FlightModule() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SYNCED, FlightConfig.SPEC, "axthers_heros-flight-server.toml");
        FlightRegistry.init(modBus);
        modBus.addListener(FlightModule::registerPayloads);
        FlightManager.init();
        FlightProfiles.init();
        FlightGameTests.register();
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(FlightPayloads.ToggleRequest.TYPE, FlightPayloads.ToggleRequest.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player) FlightManager.INSTANCE.toggleHero(player);
                }));
        r.playToServer(FlightPayloads.StyleRequest.TYPE, FlightPayloads.StyleRequest.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> FlightManager.onStyleRequest(msg, ctx)));
        r.playToClient(FlightPayloads.Event.TYPE, FlightPayloads.Event.CODEC);
        r.playToClient(FlightProfiles.Sync.TYPE, FlightProfiles.Sync.CODEC);
    }
}
