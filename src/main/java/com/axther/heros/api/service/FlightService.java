package com.axther.heros.api.service;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * the mod's shared flight controller (core): camera-steered flight with momentum, banking, a speed surge and a
 * swaying carve style, plus takeoff, landing, camera, sound and pose for every source. A module that lets a player
 * fly grants a <b>source</b> instead of touching {@code Abilities.mayfly}; core owns the creative-flight modifier, the
 * physics, the server's movement check, fall damage while flying, and the visuals. Install: core.
 * <p>
 * Each source picks a flight profile (speed, agility, hover or glide, wing flaps) and a pose set. A player may hold
 * several grants at once; the one with the highest {@link #priority} flies. Grants are not saved: a temporary source re-grants
 * on its own tick (a form, an effect) or for a fixed time (a spell), so a logout or crash never leaves a survival
 * player able to fly.
 */
public interface FlightService {
    /** Hero flight: balanced, quick, with a full surge. */
    ResourceLocation HERO = ResourceLocation.fromNamespaceAndPath("axthers_heros", "hero");
    /** A sorcerer's self-cast levitation: a slow, steerable float with no surge. */
    ResourceLocation LEVITATION = ResourceLocation.fromNamespaceAndPath("axthers_heros", "levitation");
    /** Necromancy capstone Pale Ascension: a slow, heavy drift. */
    ResourceLocation LICH = ResourceLocation.fromNamespaceAndPath("axthers_heros", "lich");
    /** Vampire Bat Form: twitchy, tight turns, wing flaps. */
    ResourceLocation BAT = ResourceLocation.fromNamespaceAndPath("axthers_heros", "bat");
    /** Witchcraft bird form (Wings of the Rook): long glides, wing flaps, fast dives. */
    ResourceLocation BIRD = ResourceLocation.fromNamespaceAndPath("axthers_heros", "bird");
    /** Astral projection: a frictionless spirit drift. */
    ResourceLocation ASTRAL = ResourceLocation.fromNamespaceAndPath("axthers_heros", "astral");
    /** Unpowered glide (the Bat-wing Cloak): no climbing, speed comes from height. */
    ResourceLocation GLIDE = ResourceLocation.fromNamespaceAndPath("axthers_heros", "glide");
    /**
     * Not a grant: the pose source of a player riding a flying mount (an entity type in the tag
     * {@code axthers_heros:flight_mounts}, such as the witch's broom). The mount flies itself; core gives its rider the
     * flight camera, wind, speed lines and a banked pose.
     */
    ResourceLocation MOUNT = ResourceLocation.fromNamespaceAndPath("axthers_heros", "mount");

    /**
     * Grant flight from {@code source} for {@code ticks} (0 or less: until {@link #revoke}d, or until the source stops
     * re-granting it; a grant without a time lasts {@link #HELD_TICKS} after the last call, so call it every tick or
     * second while it should hold). Granting does not lift the player; {@link #takeOff} does.
     */
    void grant(ServerPlayer player, ResourceLocation source, int ticks);

    /**
     * Take back the flight {@code source} granted. A player left without any grant in mid-air falls slowly until they
     * land (they never die of a flight ending).
     */
    void revoke(ServerPlayer player, ResourceLocation source);

    /** Whether {@code source} currently grants this player flight (server side). */
    boolean granted(Player player, ResourceLocation source);

    /** The source flying the player right now, on either side (synced to every client that sees the player). */
    Optional<ResourceLocation> source(Player player);

    /** True while the player is airborne under hero flight (powered or gliding), on either side. */
    boolean flying(Player player);

    /** Lift the player into the air now with the takeoff beat (a transformation, a cast). Needs a grant. */
    void takeOff(ServerPlayer player);

    /**
     * End {@code source}'s flight with a deliberate set-down: a release beat everyone near sees and hears (a gesture
     * and a sound), then the same safe fall as {@link #revoke}. Use it when the player chose to stop flying.
     */
    default void setDown(ServerPlayer player, ResourceLocation source) {
        revoke(player, source);
    }

    /**
     * Warn the flier that their flight ends in {@code ticksLeft} ticks (an upkeep about to run dry, an effect's remaining
     * time). It may be called every tick with the time left: the warning only shows once that falls within the
     * configured window. 0 clears it. Timed grants warn on their own. An end that moves later by a second or less keeps
     * the earlier one (a trickle of regained Aether or Vitae does not jitter it), so the warning errs early, never late.
     */
    default void warn(ServerPlayer player, int ticksLeft) {}

    /**
     * Push a flier (a spell's blast, a gust): applies the push and lets the server's movement check allow it, which a
     * plain {@code push} on a flier would trip.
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

    /** How long a grant without a time holds after the last {@link #grant} call. */
    int HELD_TICKS = 40;
}
