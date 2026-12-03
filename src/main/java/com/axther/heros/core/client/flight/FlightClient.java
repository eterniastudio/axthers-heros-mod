package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.particle.CoreParticleProviders;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.PacketDistributor;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.client.flight.avatar.FlightAvatars;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.AirAction;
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
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Client entry point of hero flight: the flight style key, the local prediction, the camera, sound, particles,
 * HUD, the pose tracker every renderer reads ({@link FlightView}) and the flight avatar. See README.md.
 */
@Mod(value = AxthersHeros.MODID, dist = Dist.CLIENT)
public final class FlightClient {

    public static final String CATEGORY = "key.categories.axthers_heros.flight";
    /** Toggle between steady flight and sway (G by default). */
    public static final KeyMapping STYLE = new KeyMapping("key.axthers_heros.flight.style", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_G, CATEGORY);

    public static final KeyMapping TOGGLE = new KeyMapping("key.axthers_heros.flight.toggle", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_H, CATEGORY);

    public static final KeyMapping BOOM = binding("boom", InputConstants.KEY_B);
    public static final KeyMapping TRICK = binding("trick", InputConstants.KEY_R);

    private static KeyMapping binding(String name, int key) {
        return new KeyMapping("key.axthers_heros.flight." + name, KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM, key, CATEGORY);
    }

    public FlightClient(IEventBus modBus, ModContainer container) {
        modBus.addListener(CoreParticleProviders::register);
        NeoForge.EVENT_BUS.addListener(ClientFx::onCameraAngles);
        NeoForge.EVENT_BUS.addListener(ClientFx::onClientTick);
        NeoForge.EVENT_BUS.addListener(ClientFx::onLogout);
        container.registerConfig(ModConfig.Type.CLIENT, FlightClientConfig.SPEC, "axthers_heros-flight-client.toml");
        FlightView.install(FlightPoses.INSTANCE);
        FlightAvatarRenderer.installControllers();
        modBus.addListener(FlightClient::keys);
        modBus.addListener(FlightClient::layers);
        modBus.addListener((EntityRenderersEvent.RegisterRenderers e) -> e.registerEntityRenderer(FlightRegistry.AVATAR.get(), FlightAvatarRenderer::new));

        var bus = NeoForge.EVENT_BUS;
        bus.addListener((MovementInputUpdateEvent e) -> FlightController.onMovementInput(e));
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof LocalPlayer p && p == Minecraft.getInstance().player) FlightController.afterTick(p);
        });
        bus.addListener(FlightClient::onClientTick);
        bus.addListener(LandingNova::renderPulse);
        bus.addListener(FlightHud::renderWind);
        bus.addListener((ViewportEvent.ComputeCameraAngles e) -> FlightCamera.onCameraAngles(e));
        bus.addListener((ComputeFovModifierEvent e) -> FlightCamera.onFovModifier(e));
        bus.addListener((CalculateDetachedCameraDistanceEvent e) -> FlightCamera.onCameraDistance(e));
        bus.addListener((RenderLevelStageEvent e) -> FlightTrails.submit(e));
        bus.addListener((RenderPlayerEvent.Pre e) -> FlightAvatars.onRenderPlayer(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Pre e) -> FlightAvatars.onRenderRider(e));
        bus.addListener(EventPriority.LOWEST, (RenderPlayerEvent.Post e) -> FlightAvatars.onRenderPlayerPost(e));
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
        while (TOGGLE.consumeClick()) {
            if (mc.screen == null) PacketDistributor.sendToServer(FlightPayloads.ToggleRequest.INSTANCE);
        }
        while (STYLE.consumeClick()) {
            if (mc.screen == null) FlightController.toggleStyle(mc.player);
        }
        while (BOOM.consumeClick()) command(mc, AirAction.BOOM);
        while (TRICK.consumeClick()) {
            AirAction action = mc.options.keyLeft.isDown() ? AirAction.LEFT_ROLL
                    : mc.options.keyRight.isDown() ? AirAction.RIGHT_ROLL
                    : mc.options.keyDown.isDown() ? AirAction.BACK : AirAction.FRONT;
            command(mc, action);
        }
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

    private static void command(Minecraft mc, AirAction action) {
        if (mc.screen != null || !FlightController.powered()) return;
        FlightHud.coachUsed(switch (action) {
            case BOOM -> FlightHud.Control.BOOM;
            default -> FlightHud.Control.TRICK;
        });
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
