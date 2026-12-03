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
        container.registerConfig(ModConfig.Type.SERVER, FlightConfig.SPEC, "axthers_heros-flight-server.toml");
        FlightRegistry.init(modBus);
        modBus.addListener(FlightModule::registerPayloads);
        FlightManager.init();
        FlightProfiles.init();
        FlightGameTests.register();
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("7");
        r.playToServer(FlightPayloads.Command.TYPE, FlightPayloads.Command.CODEC,
                (msg, ctx) -> FlightManager.INSTANCE.command((net.minecraft.server.level.ServerPlayer)ctx.player(), msg));
        r.playToClient(FlightPayloads.ActionStarted.TYPE, FlightPayloads.ActionStarted.CODEC,
                (msg, ctx) -> com.axther.heros.core.client.flight.Aerobatics.start(msg));
        r.playToServer(FlightPayloads.ToggleRequest.TYPE, FlightPayloads.ToggleRequest.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player) FlightManager.INSTANCE.toggleHero(player);
                }));
        r.playToServer(FlightPayloads.StyleRequest.TYPE, FlightPayloads.StyleRequest.CODEC,
                (msg, ctx) -> ctx.enqueueWork(() -> FlightManager.onStyleRequest(msg, ctx)));
        r.playToServer(FlightPayloads.Keys.TYPE, FlightPayloads.Keys.CODEC,
                (msg, ctx) -> FlightManager.INSTANCE.keys((net.minecraft.server.level.ServerPlayer) ctx.player(), msg.mask()));
        r.playToClient(FlightPayloads.SonicBoom.TYPE, FlightPayloads.SonicBoom.CODEC,
                (msg, ctx) -> com.axther.heros.core.client.flight.FlightFx.onSonicBoom(msg));
        r.playToClient(FlightPayloads.Event.TYPE, FlightPayloads.Event.CODEC,
                (msg, ctx) -> com.axther.heros.core.client.flight.FlightFx.onEvent(msg));
        r.playToClient(FlightProfiles.Sync.TYPE, FlightProfiles.Sync.CODEC, (msg, ctx) -> FlightProfiles.accept(msg.feels()));
    }
}
