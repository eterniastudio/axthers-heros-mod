package com.axther.heros.common.security;

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Server-tick cooldowns for flight key presses. */
public final class RateLimiter {
    /** Upper bound on distinct keys tracked per player; beyond it the player's oldest state is reset. */
    public static final int MAX_KEYS_PER_PLAYER = 256;

    private static final Map<UUID, Object2LongOpenHashMap<String>> NEXT_ALLOWED = new HashMap<>();
    private RateLimiter() {}

    /**
     * True (and the cooldown starts) if {@code key} is off cooldown for {@code player}; false if the call came
     * too soon. {@code cooldownTicks <= 0} always allows.
     */
    public static boolean tryAcquire(ServerPlayer player, String key, int cooldownTicks) {
        if (cooldownTicks <= 0) return true;
        long now = now(player);
        Object2LongOpenHashMap<String> map = NEXT_ALLOWED.computeIfAbsent(player.getUUID(), u -> new Object2LongOpenHashMap<>());
        long next = map.getOrDefault(key, Long.MIN_VALUE);
        if (now < next) return false;
        if (map.size() >= MAX_KEYS_PER_PLAYER && !map.containsKey(key)) map.clear();
        map.put(key, now + cooldownTicks);
        return true;
    }

    /** Drop everything tracked for {@code player} (called on logout). */
    public static void forget(UUID player) {
        NEXT_ALLOWED.remove(player);
    }

    public static void clear() {
        NEXT_ALLOWED.clear();
    }

    private static long now(ServerPlayer player) {
        return player.level().getServer().getTickCount();
    }
}
