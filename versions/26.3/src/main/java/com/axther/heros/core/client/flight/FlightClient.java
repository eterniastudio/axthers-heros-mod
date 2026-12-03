package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.particle.CoreParticleProviders;
import com.axther.heros.core.client.particle.CoreRenderPipelines;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.client.flight.avatar.FlightAvatars;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightProfiles;
import com.axther.heros.core.flight.FlightRegistry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Client entry point of hero flight: the flight style key, the local prediction, the camera, sound, particles,
 * HUD, the pose tracker every renderer reads ({@link FlightView}) and the flight avatar. See README.md.
 */
@Mod(value = AxthersHeros.MODID, dist = Dist.CLIENT)
public final class FlightClient {

    public static final KeyMapping.Category CATEGORY = new KeyMapping.Category(AxthersHeros.id("flight"));
    /** Toggle between steady flight and sway (G by default). */
    public static final KeyMapping STYLE = new KeyMapping("key.axthers_heros.flight.style", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_G, CATEGORY);

    public static final KeyMapping TOGGLE = new KeyMapping("key.axthers_heros.flight.toggle", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_H, CATEGORY);

    public FlightClient(IEventBus modBus, ModContainer container) {
        modBus.addListener(CoreParticleProviders::register);
        modBus.addListener(CoreRenderPipelines::register);
        NeoForge.EVENT_BUS.addListener(ClientFx::onCameraAngles);
        NeoForge.EVENT_BUS.addListener(ClientFx::onClientTick);
        NeoForge.EVENT_BUS.addListener(ClientFx::onLogout);
        container.registerConfig(ModConfig.Type.CLIENT, FlightClientConfig.SPEC, "axthers_heros-flight-client.toml");
        FlightView.install(FlightPoses.INSTANCE);
        FlightAvatarRenderer.installControllers();
        modBus.addListener(FlightClient::keys);
        modBus.addListener(FlightClient::layers);
        modBus.addListener(FlightClient::payloads);
        modBus.addListener(FlightTrails::registerPipelines);
        modBus.addListener(FlightAvatarRenderer::registerPipelines);
        modBus.addListener((EntityRenderersEvent.RegisterRenderers e) -> e.registerEntityRenderer(FlightRegistry.AVATAR.get(), FlightAvatarRenderer::new));

        var bus = NeoForge.EVENT_BUS;
        bus.addListener((MovementInputUpdateEvent e) -> FlightController.onMovementInput(e));
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof LocalPlayer p && p == Minecraft.getInstance().player) FlightController.afterTick(p);
        });
        bus.addListener(FlightClient::onClientTick);
        bus.addListener((ViewportEvent.ComputeCameraAngles e) -> FlightCamera.onCameraAngles(e));
        bus.addListener((ComputeFovModifierEvent e) -> FlightCamera.onFovModifier(e));
        bus.addListener((CalculateDetachedCameraDistanceEvent e) -> FlightCamera.onCameraDistance(e));
        bus.addListener((SubmitCustomGeometryEvent e) -> FlightTrails.submit(e));
        bus.addListener((RenderPlayerEvent.Pre<?> e) -> FlightAvatars.onRenderPlayer(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Pre<?> e) -> FlightAvatars.onRenderRider(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Post<?> e) -> FlightAvatars.onRenderPlayerPost(e));
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> reset());
    }

    private static void keys(RegisterKeyMappingsEvent e) {
        e.registerCategory(CATEGORY);
        e.register(TOGGLE);
        e.register(STYLE);
    }

    private static void layers(RegisterGuiLayersEvent e) {
        e.registerBelow(VanillaGuiLayers.CROSSHAIR, FlightHud.LINES_ID, FlightHud::renderLines);
        e.registerAbove(VanillaGuiLayers.HOTBAR, FlightHud.LABELS_ID, FlightHud::renderLabels);
    }

    private static void payloads(RegisterClientPayloadHandlersEvent e) {
        e.register(FlightPayloads.Event.TYPE, (p, ctx) -> FlightFx.onEvent(p));
        e.register(FlightProfiles.Sync.TYPE, (p, ctx) -> FlightProfiles.accept(p.feels()));
    }

    private static void onClientTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        while (TOGGLE.consumeClick()) {
            if (mc.gui.screen() == null) ClientPacketDistributor.sendToServer(FlightPayloads.ToggleRequest.INSTANCE);
        }
        while (STYLE.consumeClick()) {
            if (mc.gui.screen() == null) FlightController.toggleStyle(mc.player);
        }
        if (mc.isPaused()) return;
        FlightPoses.INSTANCE.tick();
        FlightCamera.tick();
        FlightHud.tick();
        FlightAudio.tick();
        FlightFx.tick();
        FlightTrails.tick();
        FlightAvatars.tick();
    }

    private static void reset() {
        FlightController.reset();
        FlightPoses.INSTANCE.clear();
        FlightCamera.reset();
        FlightHud.reset();
        FlightAudio.reset();
        FlightFx.reset();
        FlightTrails.reset();
        FlightAvatars.clear();
    }
}
