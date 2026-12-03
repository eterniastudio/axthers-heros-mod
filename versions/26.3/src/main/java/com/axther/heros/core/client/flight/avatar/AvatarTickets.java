package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.geckolib.constant.dataticket.DataTicket;
import net.minecraft.resources.Identifier;

/** GeckoLib render-state data captured from a flier each frame for the flight avatar. */
public final class AvatarTickets {
    private AvatarTickets() {}

    public static final DataTicket<Identifier> SKIN = DataTicket.create("axthers_heros_flight_skin", Identifier.class);
    /** The player's cape texture, or absent when they have none or hide it. */
    public static final DataTicket<Identifier> CAPE = DataTicket.create("axthers_heros_flight_cape", Identifier.class);
    public static final DataTicket<Boolean> SLIM = DataTicket.create("axthers_heros_flight_slim", Boolean.class);
    /** Skin layers shown, a bit per {@code PlayerModelPart} ordinal. */
    public static final DataTicket<Integer> PARTS = DataTicket.create("axthers_heros_flight_parts", Integer.class);
    public static final DataTicket<String> SOURCE = DataTicket.create("axthers_heros_flight_source", String.class);
    public static final DataTicket<FlightView.Mode> MODE = DataTicket.create("axthers_heros_flight_mode", FlightView.Mode.class);
    public static final DataTicket<Float> LEAN = DataTicket.create("axthers_heros_flight_lean", Float.class);
    public static final DataTicket<Float> BANK = DataTicket.create("axthers_heros_flight_bank", Float.class);
    public static final DataTicket<Float> SPEED = DataTicket.create("axthers_heros_flight_speed", Float.class);
    /** Where the player looks, relative to the body: pitch (positive down) and yaw (positive right). */
    public static final DataTicket<Float> LOOK_PITCH = DataTicket.create("axthers_heros_flight_look_pitch", Float.class);
    public static final DataTicket<Float> LOOK_YAW = DataTicket.create("axthers_heros_flight_look_yaw", Float.class);
    /** The path's turn rate, degrees per tick (overlap: arms and cape lag behind a turn). */
    public static final DataTicket<Float> TURN = DataTicket.create("axthers_heros_flight_turn", Float.class);
    /** The cape's spring (degrees added to each band's clip pose; negative lifts it off the back). */
    public static final DataTicket<Float> CAPE_TOP = DataTicket.create("axthers_heros_flight_cape_top", Float.class);
    public static final DataTicket<Float> CAPE_MID = DataTicket.create("axthers_heros_flight_cape_mid", Float.class);
    public static final DataTicket<Float> CAPE_LOW = DataTicket.create("axthers_heros_flight_cape_low", Float.class);
    /** The cape's sideways swing out of a turn, degrees. */
    public static final DataTicket<Float> CAPE_SIDE = DataTicket.create("axthers_heros_flight_cape_side", Float.class);
    /** The landing recovery is being hurried (the player walked off): the one-shot clips play faster. */
    public static final DataTicket<Boolean> RUSH = DataTicket.create("axthers_heros_flight_rush", Boolean.class);
    /** The astral spirit seen by its own projector (drawn pale and see-through, culled). */
    public static final DataTicket<Boolean> SPIRIT = DataTicket.create("axthers_heros_flight_spirit", Boolean.class);
    /** Seconds since the render clock started, for the procedural cape flutter. */
    public static final DataTicket<Float> CLOCK = DataTicket.create("axthers_heros_flight_clock", Float.class);
}
