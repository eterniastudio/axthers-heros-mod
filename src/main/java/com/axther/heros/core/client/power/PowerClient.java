package com.axther.heros.core.client.power;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client entry point of powers: the wheel key (hold to choose, tap for the next power), the cast key (press to cast;
 * telekinesis holds while it is down and throws on release), the wheel and HUD layers, and the spell look.
 */
public final class PowerClient {
    public static final String CATEGORY = "key.categories.axthers_heros.powers";
    public static final KeyMapping WHEEL = new KeyMapping("key.axthers_heros.power.wheel", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_Z, CATEGORY);
    public static final KeyMapping CAST = new KeyMapping("key.axthers_heros.power.cast", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_V, CATEGORY);

    static final ResourceLocation WHEEL_LAYER = AxthersHeros.id("power_wheel"), HUD_LAYER = AxthersHeros.id("power_hud");

    private static boolean castDown, wheelDown;
    private static Power castPower = Power.TELEKINESIS;

    private PowerClient() {}

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, PowerClientConfig.SPEC, "axthers_heros-powers-client.toml");
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.register(WHEEL);
            e.register(CAST);
        });
        modBus.addListener((RegisterGuiLayersEvent e) -> {
            e.registerAbove(VanillaGuiLayers.HOTBAR, HUD_LAYER, PowerHud::render);
            e.registerAbove(VanillaGuiLayers.CROSSHAIR, WHEEL_LAYER, PowerWheel::render);
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(PowerClient::tick);
        bus.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
                com.axther.heros.core.client.fx.HeroCamera.capture(e);
                SpellFx.frame(e.getPartialTick().getGameTimeDeltaPartialTick(false));
            }
        });
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, (net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov e) -> {
            if (e.usedConfiguredFov()) e.setFOV(e.getFOV() * Charges.fovScale((float) e.getPartialTick()));
        });
        bus.addListener((InputEvent.MouseScrollingEvent e) -> {
            if (PowerWheel.open()) {
                PowerWheel.scroll(e.getScrollDeltaY());
                e.setCanceled(true);
            }
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            SpellFx.clear();
            PowerWheel.close();
            castDown = wheelDown = false;
        });
    }

    public static Power selected() {
        return PowerClientConfig.selected();
    }

    /** Chooses a power as the wheel would (also used by automated tests). */
    public static void choose(Power power) {
        select(power);
    }

    static void select(Power power) {
        if (power != selected()) PowerHud.announce(power);
        PowerClientConfig.select(power);
    }

    private static void tick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        boolean inGame = mc.screen == null;

        boolean wheel = WHEEL.isDown() && inGame;
        while (WHEEL.consumeClick()) {
            // presses are read as held state below
        }
        if (wheel && !wheelDown) PowerWheel.openAt(selected());
        if (!wheel && wheelDown) {
            Power picked = PowerWheel.closeAndPick();
            select(picked == null ? Power.byIndex(selected().ordinal() + 1) : picked);
        }
        wheelDown = wheel;

        boolean cast = CAST.isDown() && inGame && !PowerWheel.open();
        while (CAST.consumeClick()) {
            // read as held state
        }
        if (cast && !castDown) {
            castPower = selected();
            PacketDistributor.sendToServer(new PowerPayloads.Cast(castPower, true));
        } else if (!cast && castDown) {
            PacketDistributor.sendToServer(new PowerPayloads.Cast(castPower, false));
        }
        castDown = cast;

        if (mc.isPaused()) return;
        PowerHud.tick();
        SpellFx.tick();
    }
}
