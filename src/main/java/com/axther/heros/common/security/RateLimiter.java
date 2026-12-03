package com.axther.heros.common.security;

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-player cooldowns, in server ticks, for client requests that must not be spammed. */
public final class RateLimiter {
    /** Bound on distinct keys tracked per player, so a misbehaving caller cannot grow the map without limit. */
    public static final int MAX_KEYS_PER_PLAYER = 256;

    private static final Map<UUID, Object2LongOpenHashMap<String>> NEXT_ALLOWED = new HashMap<>();

    private RateLimiter() {}

    /**
     * True (and the cooldown starts) if {@code key} is off cooldown for {@code player}; false if the call came too soon.
     * {@code cooldownTicks <= 0} always allows.
     */
    public static boolean tryAcquire(ServerPlayer player, String key, int cooldownTicks) {
        if (cooldownTicks <= 0) return true;
        long now = player.server.getTickCount();
        Object2LongOpenHashMap<String> next = NEXT_ALLOWED.computeIfAbsent(player.getUUID(), id -> new Object2LongOpenHashMap<>());
        if (now < next.getOrDefault(key, Long.MIN_VALUE)) return false;
        if (next.size() >= MAX_KEYS_PER_PLAYER && !next.containsKey(key)) next.clear();
        next.put(key, now + cooldownTicks);
        return true;
    }

    /** Drops everything tracked for {@code player} (on logout). */
    public static void forget(UUID player) {
        NEXT_ALLOWED.remove(player);
    }

    /** Drops everything (on server stop). */
    public static void clear() {
        NEXT_ALLOWED.clear();
    }
}
