package com.axther.heros.core.power;

import com.axther.heros.core.client.power.SpellFx;
import com.axther.heros.core.power.test.PowerGameTests;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Entry point of powers (common side). The client half is {@code core.client.power.PowerClient}. */
public final class PowerModule {
    /** Bump when any power payload's wire format changes. */
    private static final String PROTOCOL = "4";

    private PowerModule() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, PowerConfig.SPEC, "axthers_heros-powers-server.toml");
        PowerSounds.init(modBus);
        modBus.addListener(PowerModule::registerPayloads);
        modBus.addListener((net.neoforged.fml.event.config.ModConfigEvent.Reloading e) -> {
            if (e.getConfig().getSpec() == PowerConfig.SPEC) PowerManager.sendRules();
        });
        PowerManager.init();
        PowerGameTests.register();
    }

    // Client handlers run only on a client, so the client classes they name never load on a dedicated server.
    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL);
        registrar.playToServer(PowerPayloads.Cast.TYPE, PowerPayloads.Cast.CODEC, (msg, ctx) -> {
            if (ctx.player() instanceof ServerPlayer p) PowerManager.INSTANCE.cast(p, msg.power(), msg.action());
        });
        registrar.playToClient(PowerPayloads.Spell.TYPE, PowerPayloads.Spell.CODEC, (msg, ctx) -> SpellFx.onSpell(msg));
        registrar.playToClient(PowerPayloads.Charge.TYPE, PowerPayloads.Charge.CODEC, (msg, ctx) -> com.axther.heros.core.client.power.Charges.onCharge(msg));
        registrar.playToClient(PowerPayloads.Beat.TYPE, PowerPayloads.Beat.CODEC, (msg, ctx) -> SpellFx.onBeat(msg));
        registrar.playToClient(PowerPayloads.Returns.TYPE, PowerPayloads.Returns.CODEC, (msg, ctx) -> com.axther.heros.core.client.power.Returns.onReturns(msg));
        registrar.playToClient(PowerPayloads.Grip.TYPE, PowerPayloads.Grip.CODEC, (msg, ctx) -> SpellFx.onGrip(msg));
        registrar.playToClient(PowerPayloads.Strike.TYPE, PowerPayloads.Strike.CODEC, (msg, ctx) -> SpellFx.onStrike(msg));
        registrar.playToClient(PowerPayloads.Marked.TYPE, PowerPayloads.Marked.CODEC, (msg, ctx) -> SpellFx.onMarked(msg));
        registrar.playToClient(PowerPayloads.Front.TYPE, PowerPayloads.Front.CODEC, (msg, ctx) -> com.axther.heros.core.client.power.Distant.onFront(msg));
        registrar.playToClient(PowerPayloads.Rules.TYPE, PowerPayloads.Rules.CODEC, (msg, ctx) -> com.axther.heros.core.client.power.PowerClient.onRules(msg));
        registrar.playToClient(PowerPayloads.Cooldown.TYPE, PowerPayloads.Cooldown.CODEC, (msg, ctx) -> SpellFx.onCooldown(msg));
    }
}
