package com.axther.heros.core.client.power;

import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerTabs;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.jetbrains.annotations.Nullable;

/**
 * The player's own power settings ({@code axthers_heros-powers-client.toml}): what the wheel last equipped, the last
 * deliberate choice on each page (saved by the power's stable id, never by slot), and how strong the screen effects are.
 */
public final class PowerClientConfig {
    public static final ModConfigSpec SPEC;
    /** The equipped power (the key predates the two pages; its value is the enum name, a stable id). */
    public static final ModConfigSpec.EnumValue<Power> SELECTED;
    public static final ModConfigSpec.ConfigValue<String> PAGE, FAVORITE_POWER, FAVORITE_ULTIMATE;
    public static final ModConfigSpec.BooleanValue TAUGHT_TABS;
    public static final ModConfigSpec.BooleanValue IMPACT_FRAMES;
    public static final ModConfigSpec.BooleanValue HIT_STOP;
    public static final ModConfigSpec.BooleanValue REDUCED_EFFECTS;
    public static final ModConfigSpec.BooleanValue FLASHES;
    public static final ModConfigSpec.BooleanValue FOV_EFFECTS;
    public static final ModConfigSpec.DoubleValue SCREEN_SHAKE;
    public static final ModConfigSpec.BooleanValue COMPACT_WHEEL;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("powers");
        SELECTED = b.comment("The power the cast key uses (chosen on the power wheel)").translation("axthers_heros.power.config.selected")
                .defineEnum("selected", Power.TELEKINESIS);
        PAGE = b.comment("The wheel page last used: powers or ultimates (worked out from the chosen power when blank)")
                .translation("axthers_heros.power.config.page").define("page", "");
        FAVORITE_POWER = b.comment("The last power deliberately chosen on the Powers page (its id)")
                .translation("axthers_heros.power.config.favorite_power").define("favorite_power", "");
        FAVORITE_ULTIMATE = b.comment("The last ultimate deliberately chosen on the Ultimates page (its id)")
                .translation("axthers_heros.power.config.favorite_ultimate").define("favorite_ultimate", "");
        TAUGHT_TABS = b.comment("The wheel has shown how to switch pages (shown once)")
                .translation("axthers_heros.power.config.taught_tabs").define("taught_tabs", false);
        COMPACT_WHEEL = b.comment("A smaller wheel: the name, its state and the controls, without the description and diagram "
                + "(also used on its own when the window is small)").translation("axthers_heros.power.config.compact_wheel").define("compact_wheel", false);
        // the effect switches stay in the same section as before, so a saved config keeps its choices
        REDUCED_EFFECTS = b.comment("Reduced effects: no flashes, whiteouts, inverted ink frames, colour grades, fringe, lens kicks or "
                + "hit-stop. Every shape and warning is still drawn").translation("axthers_heros.power.config.reduced_effects").define("reduced_effects", false);
        IMPACT_FRAMES = b.comment("Big hits flash a few frames of black-and-white ink and speed lines, like an anime impact frame. "
                + "Turn off if flashing images bother you").translation("axthers_heros.power.config.impact_frames").define("impact_frames", true);
        HIT_STOP = b.comment("Big hits freeze the world for a beat").translation("axthers_heros.power.config.hit_stop").define("hit_stop", true);
        FLASHES = b.comment("Bright flashes and whiteouts on big hits").translation("axthers_heros.power.config.flashes").define("flashes", true);
        FOV_EFFECTS = b.comment("The lens narrowing and kicking wide around big hits and charges").translation("axthers_heros.power.config.fov_effects")
                .define("fov_effects", true);
        SCREEN_SHAKE = b.comment("How hard big hits shake the camera (0 turns it off)").translation("axthers_heros.power.config.screen_shake")
                .defineInRange("screen_shake", 1.0, 0.0, 1.0);
        b.pop();
        SPEC = b.build();
    }

    private static Power current;
    private static PowerTabs.Tab page;

    private PowerClientConfig() {}

    private static boolean loaded() {
        return SPEC.isLoaded();
    }

    static boolean reduced() {
        return loaded() && REDUCED_EFFECTS.get();
    }

    static boolean impactFrames() {
        return !reduced() && (!loaded() || IMPACT_FRAMES.get());
    }

    static boolean hitStop() {
        return !reduced() && (!loaded() || HIT_STOP.get());
    }

    static boolean flashes() {
        return !reduced() && (!loaded() || FLASHES.get());
    }

    static boolean fovEffects() {
        return !reduced() && (!loaded() || FOV_EFFECTS.get());
    }

    static float shake() {
        return loaded() ? (float) (double) SCREEN_SHAKE.get() * (reduced() ? 0.5f : 1f) : 1f;
    }

    static boolean compact() {
        return loaded() && COMPACT_WHEEL.get();
    }

    static Power selected() {
        if (current == null) current = loaded() ? SELECTED.get() : Power.TELEKINESIS;
        return current;
    }

    /** The page last used; when never saved, the equipped power's page (a legacy config opens where it left off). */
    static PowerTabs.Tab page() {
        if (page == null) {
            String saved = loaded() ? PAGE.get() : "";
            page = saved == null || saved.isBlank() ? PowerTabs.of(selected()) : PowerTabs.Tab.byId(saved);
        }
        return page;
    }

    static @Nullable Power favorite(PowerTabs.Tab tab) {
        Power p = loaded() ? PowerTabs.byId(tab == PowerTabs.Tab.POWERS ? FAVORITE_POWER.get() : FAVORITE_ULTIMATE.get()) : null;
        if (p == null && PowerTabs.of(selected()) == tab) p = selected();
        return p != null && PowerTabs.of(p) == tab ? p : null;
    }

    /** Equips {@code power}: the power, its page and the page's favourite are saved together. */
    static void select(Power power) {
        current = power;
        page = PowerTabs.of(power);
        if (!loaded()) return;
        SELECTED.set(power);
        PAGE.set(page.id);
        (page == PowerTabs.Tab.POWERS ? FAVORITE_POWER : FAVORITE_ULTIMATE).set(power.id);
    }

    static boolean taughtTabs() {
        return loaded() && TAUGHT_TABS.get();
    }

    static void taughtTabs(boolean v) {
        if (loaded()) TAUGHT_TABS.set(v);
    }
}
