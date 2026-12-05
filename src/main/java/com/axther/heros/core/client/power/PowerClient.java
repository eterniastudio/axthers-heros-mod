package com.axther.heros.core.client.power;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
import com.axther.heros.core.power.PowerTabs;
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
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * Client entry point of powers: the wheel key (hold to choose, tap for the next power on the equipped page), the cast
 * key, the wheel's own page and step keys (live only while the wheel is open), the wheel and HUD layers, and the spell
 * look.
 *
 * <p>The cast key is read as a physical press paired with its release: the press carries the power equipped at that
 * moment, and the release (or a cancel) carries the same one. The wheel never turns a held cast into a release: while a
 * cast press is held the wheel does not open, until the cast key is let go and the wheel key pressed afresh. Losing focus,
 * opening a screen or leaving the world cancels a held cast (a charge is dropped, a grip lets go without a throw).
 */
public final class PowerClient {
    public static final String CATEGORY = "key.categories.axthers_heros.powers";

    /** Live only while the wheel is open, so its keys can share a key with something else (Tab and the player list). */
    static final IKeyConflictContext WHEEL_OPEN = new IKeyConflictContext() {
        @Override
        public boolean isActive() {
            return PowerWheel.isOpen();
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return other == this;
        }
    };

    public static final KeyMapping WHEEL = new KeyMapping("key.axthers_heros.power.wheel", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_Z, CATEGORY);
    public static final KeyMapping CAST = new KeyMapping("key.axthers_heros.power.cast", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_V, CATEGORY);
    public static final KeyMapping WHEEL_TAB = new KeyMapping("key.axthers_heros.power.wheel_tab", WHEEL_OPEN,
            InputConstants.Type.KEYSYM, InputConstants.KEY_TAB, CATEGORY);
    public static final KeyMapping WHEEL_LEFT = new KeyMapping("key.axthers_heros.power.wheel_left", WHEEL_OPEN,
            InputConstants.Type.KEYSYM, InputConstants.KEY_LEFT, CATEGORY);
    public static final KeyMapping WHEEL_RIGHT = new KeyMapping("key.axthers_heros.power.wheel_right", WHEEL_OPEN,
            InputConstants.Type.KEYSYM, InputConstants.KEY_RIGHT, CATEGORY);

    static final ResourceLocation WHEEL_LAYER = AxthersHeros.id("power_wheel"), HUD_LAYER = AxthersHeros.id("power_hud");

    private static boolean castDown, castStale, wheelWas, focusWas = true;
    private static Power castPower = Power.TELEKINESIS;
    private static PowerPayloads.Rules rules = defaults();

    private PowerClient() {}

    private static PowerPayloads.Rules defaults() {
        return new PowerPayloads.Rules(true, true, true, 2.5f);
    }

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, PowerClientConfig.SPEC, "axthers_heros-powers-client.toml");
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.register(WHEEL);
            e.register(CAST);
            e.register(WHEEL_TAB);
            e.register(WHEEL_LEFT);
            e.register(WHEEL_RIGHT);
        });
        modBus.addListener((RegisterGuiLayersEvent e) -> {
            e.registerAbove(VanillaGuiLayers.HOTBAR, HUD_LAYER, PowerHud::render);
            e.registerAbove(VanillaGuiLayers.CROSSHAIR, WHEEL_LAYER, PowerWheel::render);
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(PowerClient::tick);
        bus.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
                SpellFx.marks(e.getPoseStack(), e.getCamera().getPosition(), e.getPartialTick().getGameTimeDeltaPartialTick(false));
            } else if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
                com.axther.heros.core.client.fx.HeroCamera.capture(e);
                SpellFx.frame(e.getPartialTick().getGameTimeDeltaPartialTick(false));
            }
        });
        bus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, (net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov e) -> {
            if (e.usedConfiguredFov() && PowerClientConfig.fovEffects()) e.setFOV(e.getFOV() * Charges.fovScale((float) e.getPartialTick()));
        });
        bus.addListener((InputEvent.MouseScrollingEvent e) -> {
            if (PowerWheel.open()) {
                PowerWheel.scroll(e.getScrollDeltaY());
                e.setCanceled(true);
            }
        });
        // the wheel's page key may be Tab: the player list waits while the wheel owns it
        bus.addListener((RenderGuiLayerEvent.Pre e) -> {
            if (PowerWheel.isOpen() && e.getName().equals(VanillaGuiLayers.TAB_LIST)) e.setCanceled(true);
        });
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            SpellFx.clear();
            PowerWheel.cancel();
            castDown = castStale = wheelWas = false;
            rules = defaults();
        });
    }

    public static void onRules(PowerPayloads.Rules msg) {
        rules = msg;
    }

    static PowerPayloads.Rules rules() {
        return rules;
    }

    /** The equipped power (saved), whatever the server allows. */
    public static Power selected() {
        return PowerClientConfig.selected();
    }

    /** What the cast key uses this session: the equipped power, or a legal fallback; null when powers are off. */
    static @Nullable Power usable() {
        return PowerTabs.usable(selected(), PowerClientConfig.favorite(PowerTabs.Tab.POWERS), rules.enabled(), rules.ultimates());
    }

    static boolean pageAllowed(PowerTabs.Tab tab) {
        return rules.enabled() && (tab == PowerTabs.Tab.POWERS || rules.ultimates());
    }

    static boolean mayEquip(Power p) {
        return pageAllowed(PowerTabs.of(p));
    }

    /** Equips a power as the wheel would (also used by automated tests). */
    public static void choose(Power power) {
        select(power);
    }

    static void select(Power power) {
        if (power != selected()) PowerHud.announce(power);
        PowerClientConfig.select(power);
    }

    private static void send(Power power, byte action) {
        PacketDistributor.sendToServer(new PowerPayloads.Cast(power, action));
    }

    private static void tick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        // losing focus abandons what is held (the moment it goes); an unfocused window simply receives no presses
        boolean focused = mc.isWindowActive();
        boolean lostFocus = focusWas && !focused;
        focusWas = focused;
        boolean inGame = mc.screen == null && !lostFocus;

        // ---- the cast key: a real press, paired with its own release
        boolean castKey = CAST.isDown();
        while (CAST.consumeClick()) {
            // read as held state
        }
        if (castDown && !inGame) {
            // focus lost, a screen opened: the press is abandoned, never turned into a release
            send(castPower, PowerPayloads.Cast.CANCEL);
            castDown = false;
            castStale = castKey;
        } else if (inGame) {
            if (!castKey) castStale = false;
            if (castKey && !castDown && !castStale) {
                Power p = usable();
                if (p != null) {
                    castPower = p;
                    send(p, PowerPayloads.Cast.PRESS);
                    castDown = true;
                } else {
                    PowerHud.refused();
                    castStale = true;
                }
            } else if (!castKey && castDown) {
                send(castPower, PowerPayloads.Cast.RELEASE);
                castDown = false;
            }
        }

        // ---- the wheel key: opens on a fresh press, never while a cast is held
        boolean wheelKey = WHEEL.isDown();
        while (WHEEL.consumeClick()) {
            // presses are read as held state
        }
        if (wheelKey && !wheelWas && inGame && !castDown) {
            if (rules.enabled()) {
                Power at = usable();
                PowerWheel.openAt(at == null ? selected() : (PowerTabs.of(selected()) == PowerTabs.of(at) ? selected() : at));
            } else {
                PowerWheel.openStatus();
            }
            // presses of the wheel's own keys made before it opened do not count
            while (WHEEL_TAB.consumeClick()) { }
            while (WHEEL_LEFT.consumeClick()) { }
            while (WHEEL_RIGHT.consumeClick()) { }
        }
        if (PowerWheel.isOpen()) {
            if (!inGame) {
                PowerWheel.cancel();
            } else if (!wheelKey) {
                Power equipped = usable();
                Power picked = PowerWheel.closeAndPick(equipped == null ? selected() : equipped);
                if (picked != null && mayEquip(picked)) select(picked);
            } else {
                while (WHEEL_TAB.consumeClick()) PowerWheel.switchPage();
                while (WHEEL_LEFT.consumeClick()) PowerWheel.step(-1);
                while (WHEEL_RIGHT.consumeClick()) PowerWheel.step(1);
            }
        }
        // a key still held through a screen or a lost focus is not a fresh press when the game comes back
        wheelWas = wheelKey;

        if (mc.isPaused()) return;
        PowerHud.tick();
        SpellFx.tick();
    }

    /** Whether a cast press is being held (for the test harness). */
    public static boolean casting() {
        return castDown;
    }
}
