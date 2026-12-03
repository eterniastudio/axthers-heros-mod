package com.axther.heros.core.client.fx;

import com.axther.heros.api.service.FlightService;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/**
 * Every visual decision that depends on what carries a flier, in one table instead of if-chains spread across the
 * trail, HUD and particle code.
 *
 * @param trail      RGB of the air wake ribbon
 * @param trailAlpha peak alpha of the wake
 * @param trailWidth wake width in blocks (soft edges included)
 * @param trailLife  ticks of path the wake shows
 * @param torn       the wake breaks up like smoke instead of reading as a contrail
 * @param energy     RGB of the emissive core (0 = no glow); drawn into the HDR glow buffer
 * @param lines      RGB of the speed streaks
 * @param fuse       RGB of the "flight is ending" fuse
 * @param light      RGB of the dynamic light a fast flier casts (0 = none)
 */
public record SourceLook(int trail, float trailAlpha, float trailWidth, int trailLife, boolean torn,
                         int energy, int lines, int fuse, int light) {

    public static final SourceLook HERO = new SourceLook(0xC8CCD4, 0.34f, 0.56f, 16, false,
            0x9FD4FF, 0xE8ECF4, 0xE8C98A, 0xA8C8FF);
    private static final SourceLook DEFAULT = new SourceLook(0xDDE3EA, 0.24f, 0.56f, 16, false,
            0, 0xE8E4DA, 0xE8C98A, 0);

    private static final Map<ResourceLocation, SourceLook> LOOKS = Map.of(
            FlightService.HERO, HERO,
            FlightService.LICH, new SourceLook(0x8FA890, 0.28f, 0.74f, 16, false, 0x7FE0A0, 0xD8E4D4, 0xA8C4A6, 0x6FD08A),
            FlightService.ASTRAL, new SourceLook(0xB8D8E8, 0.34f, 0.56f, 16, false, 0x9FE8FF, 0xC9D6EE, 0xD4DCE6, 0x9FD8FF),
            // near-black smoke with a breath of blood: red at partial alpha over a blue sky would read pink
            FlightService.BAT, new SourceLook(0x22080C, 0.70f, 0.36f, 5, true, 0, 0xD9C6BE, 0xC23A3A, 0),
            FlightService.BIRD, new SourceLook(0xDDE3EA, 0.24f, 0.56f, 16, false, 0, 0xE4E0CF, 0xE8C98A, 0),
            FlightService.LEVITATION, new SourceLook(0xDDE3EA, 0.24f, 0.56f, 16, false, 0, 0xE8E4DA, 0xD4DCE6, 0));

    public static SourceLook of(ResourceLocation source) {
        return source == null ? DEFAULT : LOOKS.getOrDefault(source, DEFAULT);
    }

    public boolean glows() {
        return energy != 0;
    }

    // ------------------------------------------------------------------ colour helpers shared by the FX code

    public static float r(int rgb) { return ((rgb >> 16) & 255) / 255f; }
    public static float g(int rgb) { return ((rgb >> 8) & 255) / 255f; }
    public static float b(int rgb) { return (rgb & 255) / 255f; }

    /** {@code a} with {@code f} of {@code b} mixed in, per channel. */
    public static int mix(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = Math.round(((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return (r << 16) | (g << 8) | bl;
    }

    /** Scales an RGB colour by {@code k} (clamped per channel). */
    public static int scale(int rgb, float k) {
        int r = Math.min(255, Math.round(((rgb >> 16) & 255) * k));
        int g = Math.min(255, Math.round(((rgb >> 8) & 255) * k));
        int b = Math.min(255, Math.round((rgb & 255) * k));
        return (r << 16) | (g << 8) | b;
    }

    public static int argb(int rgb, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255)));
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}
