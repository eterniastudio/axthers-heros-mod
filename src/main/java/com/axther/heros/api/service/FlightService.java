package com.axther.heros.api.service;

import com.axther.heros.AxthersHeros;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * Camera-steered flight with momentum, banking, a speed surge and a swaying carve style, shared by every flight source.
 * A feature that lets a player fly <b>grants</b> a source instead of touching {@code Abilities.mayfly}; the flight core
 * owns the creative-flight modifier, the physics, the server's movement check, fall damage while flying and the visuals.
 * <p>
 * Each source has a flight profile (speed, agility, hover or glide, wing flaps). A player may hold several grants at once;
 * the one with the highest {@link #priority} flies. Grants are never saved: a temporary source re-grants on its own tick
 * or for a fixed time, so a logout or crash never leaves a survival player able to fly.
 */
public interface FlightService {
    /** Hero flight: balanced, quick, with a full surge. */
    ResourceLocation HERO = AxthersHeros.id("hero");
    /** A slow, steerable float with no surge. */
    ResourceLocation LEVITATION = AxthersHeros.id("levitation");
    /** A slow, heavy drift with no surge. */
    ResourceLocation LICH = AxthersHeros.id("lich");
    /** Twitchy, tight turns, wing flaps. */
    ResourceLocation BAT = AxthersHeros.id("bat");
    /** Long glides, wing flaps, fast dives. */
    ResourceLocation BIRD = AxthersHeros.id("bird");
    /** A fast, frictionless spirit drift. */
    ResourceLocation ASTRAL = AxthersHeros.id("astral");
    /** Unpowered glide: no climbing, speed comes from height. */
    ResourceLocation GLIDE = AxthersHeros.id("glide");
    /**
     * Not a grant: the pose source of a player riding a flying mount (an entity type in the tag
     * {@code axthers_heros:flight_mounts}). The mount flies itself; its rider gets the flight camera, wind and a banked pose.
     */
    ResourceLocation MOUNT = AxthersHeros.id("mount");

    /** How long a grant without a time holds after the last {@link #grant} call. */
    int HELD_TICKS = 40;

    /**
     * Grant flight from {@code source} for {@code ticks}. With {@code ticks <= 0} the grant holds for {@link #HELD_TICKS}
     * after the last call, so call it every tick (or second) while it should hold, or until {@link #revoke}. Granting
     * does not lift the player; {@link #takeOff} does.
     */
    void grant(ServerPlayer player, ResourceLocation source, int ticks);

    /** Take back {@code source}'s grant. A player left without any grant in mid-air falls slowly until they land. */
    void revoke(ServerPlayer player, ResourceLocation source);

    /** Whether {@code source} currently grants this player flight (server side). */
    boolean granted(Player player, ResourceLocation source);

    /** The source flying the player right now, on either side (synced to every client that sees the player). */
    Optional<ResourceLocation> source(Player player);

    /** True while the player is airborne under flight (powered or gliding), on either side. */
    boolean flying(Player player);

    /** Lift the player into the air now with the takeoff beat. Needs a grant. */
    void takeOff(ServerPlayer player);

    /**
     * End {@code source}'s flight with a deliberate set-down: a release beat everyone near sees and hears, then the
     * same safe fall as {@link #revoke}. Use it when the player chose to stop flying.
     */
    default void setDown(ServerPlayer player, ResourceLocation source) {
        revoke(player, source);
    }

    /**
     * Warn the flier that their flight ends in {@code ticksLeft} ticks. Safe to call every tick: the warning only shows
     * once the time left falls within the configured window, and 0 clears it. Timed grants warn on their own. An end
     * that moves later by a second or less keeps the earlier one, so a slowly refilling resource does not jitter it.
     */
    default void warn(ServerPlayer player, int ticksLeft) {}

    /**
     * Push a flier (a blast, a gust). Unlike a plain {@code push}, the server's movement check is told to allow it.
     */
    default void impulse(ServerPlayer player, Vec3 push) {
        player.push(push.x, push.y, push.z);
        player.hurtMarked = true;
    }

    /** Higher wins when a player holds several grants. Unknown sources rank 0. */
    static int priority(ResourceLocation source) {
        if (ASTRAL.equals(source)) return 60;
        if (BAT.equals(source) || BIRD.equals(source)) return 50;
        if (LICH.equals(source)) return 40;
        if (HERO.equals(source)) return 30;
        if (LEVITATION.equals(source)) return 20;
        if (GLIDE.equals(source)) return 10;
        return 0;
    }
}
