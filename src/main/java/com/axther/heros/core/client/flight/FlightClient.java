package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.client.flight.avatar.FlightAvatars;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.fx.VisualConfig;
import com.axther.heros.core.client.particle.CoreParticleProviders;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightRegistry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client entry point of hero flight: key bindings, the local prediction, camera, sound, FX, HUD, the pose tracker every
 * renderer reads ({@link FlightView}) and the flight avatar.
 */
@Mod(value = AxthersHeros.MODID, dist = Dist.CLIENT)
public final class FlightClient {
    public static final String CATEGORY = "key.categories.axthers_heros.flight";

    public static final KeyMapping TOGGLE = binding("toggle", InputConstants.KEY_H);
    /** Toggle between Steady and Fluent handling. */
    public static final KeyMapping STYLE = binding("style", InputConstants.KEY_G);
    public static final KeyMapping BOOM = binding("boom", InputConstants.KEY_R);
    /** Held, it turns a tap of a movement key into that direction's trick: forward flips, back backflips, sideways rolls. */
    public static final KeyMapping TRICK = binding("trick", InputConstants.KEY_LALT);

    private static KeyMapping binding(String name, int key) {
        return new KeyMapping("key.axthers_heros.flight." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key, CATEGORY);
    }

    public FlightClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, FlightClientConfig.SPEC, "axthers_heros-flight-client.toml");
        container.registerConfig(ModConfig.Type.CLIENT, VisualConfig.SPEC, "axthers_heros-visuals-client.toml");
        FlightView.install(FlightPoses.INSTANCE);
        com.axther.heros.core.client.power.PowerClient.init(modBus, container);

        modBus.addListener(CoreParticleProviders::register);
        modBus.addListener(FlightClient::keys);
        modBus.addListener(FlightClient::layers);
        modBus.addListener((EntityRenderersEvent.AddLayers e) -> FlightAvatarRenderer.create(e.getContext()));

        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener(ClientFx::onCameraAngles);
        bus.addListener(ClientFx::onClientTick);
        bus.addListener(ClientFx::onLogout);
        bus.addListener((MovementInputUpdateEvent e) -> FlightController.onMovementInput(e));
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof LocalPlayer p && p == Minecraft.getInstance().player) FlightController.afterTick(p);
        });
        bus.addListener(FlightClient::onClientTick);
        bus.addListener((RenderLevelStageEvent e) -> FlightFx.render(e));
        bus.addListener((ViewportEvent.ComputeCameraAngles e) -> FlightCamera.onCameraAngles(e));
        bus.addListener((ViewportEvent.ComputeFov e) -> FlightCamera.onFov(e));
        bus.addListener((ComputeFovModifierEvent e) -> FlightCamera.onFovModifier(e));
        bus.addListener((CalculateDetachedCameraDistanceEvent e) -> FlightCamera.onCameraDistance(e));
        bus.addListener((RenderPlayerEvent.Pre e) -> FlightAvatars.onRenderPlayer(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Pre e) -> FlightAvatars.onRenderRider(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Post e) -> FlightAvatars.onRenderPlayerPost(e));
        bus.addListener((ClientPlayerNetworkEvent.LoggingIn e) -> {
            FlightLights.prepare();
            KeyConflicts.reset();
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> reset());
    }

    private static void keys(RegisterKeyMappingsEvent e) {
        e.register(TOGGLE);
        e.register(STYLE);
        e.register(BOOM);
        e.register(TRICK);
    }

    private static void layers(RegisterGuiLayersEvent e) {
        e.registerBelow(VanillaGuiLayers.CROSSHAIR, FlightHud.LINES_ID, FlightHud::renderLines);
        e.registerAbove(VanillaGuiLayers.HOTBAR, FlightHud.LABELS_ID, FlightHud::renderLabels);
    }

    private static void onClientTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        KeyConflicts.check(mc, TOGGLE, STYLE, BOOM, TRICK);
        while (TOGGLE.consumeClick()) {
            if (mc.screen == null) PacketDistributor.sendToServer(FlightPayloads.ToggleRequest.INSTANCE);
        }
        while (STYLE.consumeClick()) {
            if (mc.screen == null) FlightController.toggleStyle(mc.player);
        }
        while (BOOM.consumeClick()) command(mc, AirAction.BOOM);
        while (TRICK.consumeClick()) {
            // the modifier does nothing on its own
        }
        AirAction trick = trickTap(mc);
        if (trick != null) command(mc, trick);
        if (mc.isPaused()) return;
        FlightPoses.INSTANCE.tick();
        Aerobatics.tick(mc.level);
        FlightCamera.tick();
        FlightHud.tick();
        FlightAudio.tick();
        FlightFx.tick();
        FlightTrails.tick();
        LandingNova.tick(mc.level);
        FlightAvatars.tick();
    }

    /** The trick key flips by default; held strafe rolls that way, held back flips backward. */
    /**
     * The trick for a movement key tapped while the trick modifier is held, or null. Taps are counted as presses since
     * the last tick (a quick tap can be shorter than a tick); presses made without the modifier are dropped. Vanilla
     * reads the movement keys only as held, never as presses, so draining their press counts changes nothing else.
     */
    private static @org.jetbrains.annotations.Nullable AirAction trickTap(Minecraft mc) {
        var o = mc.options;
        KeyMapping[] keys = {o.keyUp, o.keyDown, o.keyLeft, o.keyRight};
        AirAction[] tricks = {AirAction.FRONT, AirAction.BACK, AirAction.LEFT_ROLL, AirAction.RIGHT_ROLL};
        AirAction picked = null;
        for (int i = 0; i < keys.length; i++) {
            boolean pressed = false;
            while (keys[i].consumeClick()) pressed = true;
            if (pressed && picked == null && TRICK.isDown()) picked = tricks[i];
        }
        return picked;
    }

    private static void command(Minecraft mc, AirAction action) {
        if (mc.screen != null || !FlightController.powered()) return;
        FlightHud.coachUsed(action == AirAction.BOOM ? FlightHud.Control.BOOM : FlightHud.Control.TRICK);
        PacketDistributor.sendToServer(new FlightPayloads.Command(action, mc.player.getYRot(), mc.player.getXRot()));
    }

    private static void reset() {
        Aerobatics.reset();
        FlightController.reset();
        FlightPoses.INSTANCE.clear();
        FlightCamera.reset();
        FlightHud.reset();
        FlightAudio.reset();
        FlightFx.reset();
        FlightTrails.reset();
        LandingNova.clear();
        FlightAvatars.clear();
    }
}
