package com.axther.heros.core.power;

import com.axther.heros.AxthersHeros;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The powers' own sounds: original recordings made for this mod by {@code art/powers/make_sounds.py} (synthesised, no
 * outside samples). Everything else a power plays is a vanilla sound event, referenced and never copied.
 */
public final class PowerSounds {
    private PowerSounds() {}

    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, AxthersHeros.MODID);

    /** A string taking load as telekinesis grips. */
    public static final DeferredHolder<SoundEvent, SoundEvent> TK_TENSION = sound("core.power.tk_tension");
    /** The lines snapping straight on a release or a throw's contact. */
    public static final DeferredHolder<SoundEvent, SoundEvent> TK_SNAP = sound("core.power.tk_snap");
    /** Singularity: a narrowing, rising whistle that cuts off. */
    public static final DeferredHolder<SoundEvent, SoundEvent> SINGULARITY_WHISTLE = sound("core.power.singularity_whistle");
    /** Singularity: the one dry click after it. */
    public static final DeferredHolder<SoundEvent, SoundEvent> SINGULARITY_CLICK = sound("core.power.singularity_click");
    /** Black Sun: a deep choral tone that loses its higher notes as the disk closes. */
    public static final DeferredHolder<SoundEvent, SoundEvent> BLACK_SUN_CHOIR = sound("core.power.black_sun_choir");
    /** Stasis: an escapement ticking, then stopping. */
    public static final DeferredHolder<SoundEvent, SoundEvent> STASIS_ESCAPEMENT = sound("core.power.stasis_escapement");
    /** Stasis: the single tick as time restarts. */
    public static final DeferredHolder<SoundEvent, SoundEvent> STASIS_RESTART = sound("core.power.stasis_restart");
    /** Horizon Cleave: a high wire travelling outward. */
    public static final DeferredHolder<SoundEvent, SoundEvent> CLEAVE_WIRE = sound("core.power.cleave_wire");
    /** Zenith: the held chord while the sun grows. */
    public static final DeferredHolder<SoundEvent, SoundEvent> ZENITH_CHORD = sound("core.power.zenith_chord");
    /** Starfall: the falling rock's howl. */
    public static final DeferredHolder<SoundEvent, SoundEvent> STARFALL_HOWL = sound("core.power.starfall_howl");
    /** Rewind: the clock hand turning back. */
    public static final DeferredHolder<SoundEvent, SoundEvent> REWIND_HAND = sound("core.power.rewind_hand");
    /** Rewind: one forward tick when the work really ends. */
    public static final DeferredHolder<SoundEvent, SoundEvent> REWIND_TICK = sound("core.power.rewind_tick");

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(AxthersHeros.id(name)));
    }

    public static void init(IEventBus modBus) {
        SOUNDS.register(modBus);
    }
}
