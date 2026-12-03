package com.axther.heros.core.client.fx;

import com.axther.heros.core.client.flight.FlightClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.TickRateManager;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.ArrayList;
import java.util.List;

/** Flight impact shake, landing hit-stop and particle density. */
public final class ClientFx {
    private ClientFx() {}

    // ------------------------------------------------------------------ shake

    private record Shake(float intensity, int duration, int start) {}

    private static final List<Shake> SHAKES = new ArrayList<>();
    private static final float MAX_YAW = 4.5f, MAX_PITCH = 3.5f, MAX_ROLL = 6.0f;
    private static final float SHAKE_FREQ = 13f;
    private static int clientTicks;

    public static void addShake(float intensity, int duration) {
        float scale = (float) FlightClientConfig.get(FlightClientConfig.SHAKE_SCALE);
        if (scale <= 0 || intensity <= 0.005f) return;
        if (SHAKES.size() > 32) SHAKES.removeFirst();
        SHAKES.add(new Shake(intensity * scale, Math.max(1, duration), clientTicks));
    }

    /** Current trauma: each shake contributes its intensity easing out quadratically over its duration. */
    static float trauma(float partial) {
        float t = 0;
        float now = clientTicks + partial;
        for (Shake s : SHAKES) {
            float k = 1f - (now - s.start) / s.duration;
            if (k > 0) t += s.intensity * k * k;
        }
        return Math.min(t, 1.6f);
    }

    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (SHAKES.isEmpty()) return;
        float trauma = trauma((float) event.getPartialTick());
        if (trauma <= 0.001f) return;
        float amp = (float) Math.pow(trauma, 1.6);
        float time = (clientTicks + (float) event.getPartialTick()) / 20f * SHAKE_FREQ;
        event.setYaw(event.getYaw() + MAX_YAW * amp * SmoothNoise.sample(time, 1));
        event.setPitch(event.getPitch() + MAX_PITCH * amp * SmoothNoise.sample(time, 2));
        event.setRoll(event.getRoll() + MAX_ROLL * amp * SmoothNoise.sample(time * 0.8f, 3));
    }

    // ------------------------------------------------------------------ hit-stop

    private static int hitStopLeft;
    private static boolean weFroze;
    private static ClientLevel frozenLevel;

    /** Freezes entity motion, interpolation and particles (not the local player) for a few ticks. */
    public static void hitStop(int ticks) {
        if (ticks <= 0) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        TickRateManager trm = level.tickRateManager();
        if (hitStopLeft <= 0) {
            if (trm.isFrozen()) return; // the server froze the game; leave it alone
            trm.setFrozen(true);
            weFroze = true;
            frozenLevel = level;
        }
        hitStopLeft = Math.max(hitStopLeft, Math.min(ticks, 8));
    }

    private static void releaseHitStop() {
        if (weFroze && frozenLevel != null && frozenLevel == Minecraft.getInstance().level) {
            frozenLevel.tickRateManager().setFrozen(false);
        }
        weFroze = false;
        frozenLevel = null;
        hitStopLeft = 0;
    }

    public static float particleDensity() {
        return switch (Minecraft.getInstance().options.particles().get()) {
            case ALL -> 1.0f;
            case DECREASED -> 0.55f;
            case MINIMAL -> 0.25f;
        };
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        clientTicks++;
        if (hitStopLeft > 0 && --hitStopLeft <= 0) releaseHitStop();
        SHAKES.removeIf(s -> clientTicks - s.start >= s.duration);
    }

    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        releaseHitStop();
        SHAKES.clear();
    }
}
