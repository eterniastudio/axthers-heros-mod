package com.axther.heros.core.client.fx;

import com.axther.heros.AxthersHeros;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.dynamicbuffer.DynamicBufferType;
import foundry.veil.api.client.render.light.data.PointLightData;
import foundry.veil.api.client.render.light.renderer.LightRenderHandle;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Veil deferred point lights: a glow that rides with fast heroes, and short flashes for booms, takeoffs and landings.
 * <p>
 * Veil switches its albedo/normal buffers on the first time a light shows up, which recompiles the world shaders. We
 * request those buffers once on joining a world, so the hitch happens behind the loading screen and never mid-flight.
 */
public final class FlightLights {
    private static final ResourceLocation BUFFERS = AxthersHeros.id("flight_lights");
    private static final int MAX_FLASHES = 12;

    private static final class Flash {
        final LightRenderHandle<PointLightData> handle;
        final Vec3 at;
        final float brightness, radiusFrom, radiusTo, life, born;

        Flash(LightRenderHandle<PointLightData> handle, Vec3 at, float brightness, float radiusFrom, float radiusTo, float life, float born) {
            this.handle = handle;
            this.at = at;
            this.brightness = brightness;
            this.radiusFrom = radiusFrom;
            this.radiusTo = radiusTo;
            this.life = life;
            this.born = born;
        }
    }

    private static final List<Flash> FLASHES = new ArrayList<>();
    private static final Map<Integer, LightRenderHandle<PointLightData>> AURAS = new HashMap<>();
    private static final Map<Integer, Float> AURA_SEEN = new HashMap<>();
    private static boolean buffersRequested, broken;

    private FlightLights() {}

    public static boolean enabled() {
        return !broken && VisualConfig.on(VisualConfig.DYNAMIC_LIGHTS);
    }

    /** Called on joining a world (and when the option is turned on). */
    public static void prepare() {
        if (!enabled() || buffersRequested) return;
        guard(() -> {
            VeilRenderSystem.renderer().enableBuffers(BUFFERS, DynamicBufferType.ALBEDO, DynamicBufferType.NORMAL);
            buffersRequested = true;
        });
    }

    private static float now(float partialTick) {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime() + partialTick;
    }

    /** A light that blooms from {@code radiusFrom} to {@code radiusTo} blocks and fades over {@code ticks}. */
    public static void flash(Vec3 at, int rgb, float brightness, float radiusFrom, float radiusTo, int ticks) {
        if (!enabled()) return;
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        if (cam.distanceToSqr(at) > 128 * 128) return;
        prepare();
        guard(() -> {
            if (FLASHES.size() >= MAX_FLASHES) FLASHES.removeFirst().handle.free();
            PointLightData data = new PointLightData();
            data.setPosition(at.x, at.y, at.z);
            data.setColor(SourceLook.r(rgb), SourceLook.g(rgb), SourceLook.b(rgb));
            data.setRadius(radiusFrom);
            data.setBrightness(brightness);
            FLASHES.add(new Flash(VeilRenderSystem.renderer().getLightRenderer().addLight(data), at, brightness,
                    radiusFrom, radiusTo, Math.max(2, ticks), now(0)));
        });
    }

    /**
     * Keeps a light riding with entity {@code id} at {@code at} for this frame; {@code intensity} 0 lets it go out.
     * Call every frame for every flier that should glow.
     */
    public static void aura(int id, Vec3 at, int rgb, float intensity) {
        if (!enabled()) return;
        if (intensity <= 0.02f) {
            LightRenderHandle<PointLightData> old = AURAS.remove(id);
            if (old != null) guard(old::free);
            return;
        }
        prepare();
        guard(() -> {
            LightRenderHandle<PointLightData> handle = AURAS.get(id);
            if (handle == null || !handle.isValid()) {
                PointLightData data = new PointLightData();
                handle = VeilRenderSystem.renderer().getLightRenderer().addLight(data);
                AURAS.put(id, handle);
            }
            PointLightData data = handle.getLightData();
            data.setPosition(at.x, at.y, at.z);
            data.setColor(SourceLook.r(rgb), SourceLook.g(rgb), SourceLook.b(rgb));
            data.setRadius(4f + 9f * intensity);
            data.setBrightness(0.35f + 1.4f * intensity);
            handle.markDirty();
            AURA_SEEN.put(id, now(0));
        });
    }

    /** Ages flashes; call every frame. */
    public static void frame(float partialTick) {
        if (FLASHES.isEmpty() && AURAS.isEmpty()) return;
        float t = now(partialTick);
        guard(() -> {
            for (Iterator<Flash> it = FLASHES.iterator(); it.hasNext(); ) {
                Flash f = it.next();
                float k = (t - f.born) / f.life;
                if (k >= 1f || !f.handle.isValid()) {
                    f.handle.free();
                    it.remove();
                    continue;
                }
                PointLightData data = f.handle.getLightData();
                float ease = 1f - (1f - k) * (1f - k);
                data.setRadius(Mth.lerp(ease, f.radiusFrom, f.radiusTo));
                data.setBrightness(f.brightness * (1f - k) * (1f - k));
                f.handle.markDirty();
            }
            // an aura nobody refreshed for a moment (the flier left view or landed) goes out
            AURAS.entrySet().removeIf(e -> {
                Float seen = AURA_SEEN.get(e.getKey());
                if (seen != null && t - seen < 2f && e.getValue().isValid()) return false;
                e.getValue().free();
                AURA_SEEN.remove(e.getKey());
                return true;
            });
        });
    }

    private static void guard(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            AxthersHeros.LOGGER.error("Veil lights failed; dynamic flight lights disabled for this session", e);
            broken = true;
            clear();
        }
    }

    public static void clear() {
        for (Flash f : FLASHES) safeFree(f.handle);
        FLASHES.clear();
        AURAS.values().forEach(FlightLights::safeFree);
        AURAS.clear();
        AURA_SEEN.clear();
    }

    /** Leaving a world: Veil frees its lights itself, and our buffer request goes with the level. */
    public static void reset() {
        clear();
        if (buffersRequested) {
            try {
                VeilRenderSystem.renderer().disableBuffers(BUFFERS);
            } catch (RuntimeException ignored) {
                // renderer already gone
            }
            buffersRequested = false;
        }
    }

    private static void safeFree(LightRenderHandle<PointLightData> handle) {
        try {
            handle.free();
        } catch (RuntimeException ignored) {
            // already released by Veil on disconnect
        }
    }
}
