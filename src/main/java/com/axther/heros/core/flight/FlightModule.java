package com.axther.heros.core.flight;

import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightFx;
import com.axther.heros.core.flight.test.FlightGameTests;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.Consumer;

/**
 * Entry point of flight (common side): config, registry, payloads, the server manager and its GameTests. The client
 * half is {@code core.client.flight.FlightClient}.
 */
public final class FlightModule {
    /** Bump when any flight payload's wire format changes. */
    private static final String PROTOCOL = "8";

    private FlightModule() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, FlightConfig.SPEC, "axthers_heros-flight-server.toml");
        FlightRegistry.init(modBus);
        modBus.addListener(FlightModule::registerPayloads);
        FlightManager.init();
        FlightProfiles.init();
        FlightGameTests.register();
    }

    // Handlers run on the main thread (the registrar's default). Client handlers are only invoked on a client, so the
    // client classes they name are never loaded on a dedicated server.
    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL);
        FlightManager manager = FlightManager.INSTANCE;

        registrar.playToServer(FlightPayloads.Keys.TYPE, FlightPayloads.Keys.CODEC,
                (msg, ctx) -> withPlayer(ctx, p -> manager.keys(p, msg.mask())));
        registrar.playToServer(FlightPayloads.Command.TYPE, FlightPayloads.Command.CODEC,
                (msg, ctx) -> withPlayer(ctx, p -> manager.command(p, msg)));
        registrar.playToServer(FlightPayloads.ToggleRequest.TYPE, FlightPayloads.ToggleRequest.CODEC,
                (msg, ctx) -> withPlayer(ctx, manager::toggleHero));
        registrar.playToServer(FlightPayloads.StyleRequest.TYPE, FlightPayloads.StyleRequest.CODEC,
                (msg, ctx) -> withPlayer(ctx, p -> manager.requestStyle(p, msg.style())));

        registrar.playToClient(FlightPayloads.ActionStarted.TYPE, FlightPayloads.ActionStarted.CODEC,
                (msg, ctx) -> Aerobatics.start(msg));
        registrar.playToClient(FlightPayloads.SonicBoom.TYPE, FlightPayloads.SonicBoom.CODEC,
                (msg, ctx) -> FlightFx.onSonicBoom(msg));
        registrar.playToClient(FlightPayloads.Event.TYPE, FlightPayloads.Event.CODEC,
                (msg, ctx) -> FlightFx.onEvent(msg));
        registrar.playToClient(FlightProfiles.Sync.TYPE, FlightProfiles.Sync.CODEC,
                (msg, ctx) -> FlightProfiles.accept(msg.feels()));
    }

    private static void withPlayer(IPayloadContext ctx, Consumer<ServerPlayer> action) {
        if (ctx.player() instanceof ServerPlayer player) action.accept(player);
    }
}
