package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.network.payload.SyncAttachmentsPayload;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Flight's registered content: the synced flight state, its sounds and the client-only pose stand-in. */
public final class FlightRegistry {
    private FlightRegistry() {}

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, AxthersHeros.MODID);
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, AxthersHeros.MODID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, AxthersHeros.MODID);

    /** Entity types whose riders get the flight camera, wind and a banked pose. */
    public static final TagKey<EntityType<?>> MOUNTS = TagKey.create(Registries.ENTITY_TYPE, AxthersHeros.id("flight_mounts"));

    /** Synced to every client tracking the player (only to clients with the sync channel); the style is saved. */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<FlightData>> FLIGHT = ATTACHMENTS.register("flight",
            () -> AttachmentType.builder(FlightData::new)
                    .serialize(FlightData.CODEC)
                    .copyOnDeath()
                    .sync((holder, to) -> to.connection != null && to.connection.hasChannel(SyncAttachmentsPayload.TYPE),
                            FlightData.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<SoundEvent, SoundEvent> WIND = sound("core.flight.wind");
    public static final DeferredHolder<SoundEvent, SoundEvent> DIVE = sound("core.flight.dive");
    public static final DeferredHolder<SoundEvent, SoundEvent> TAKEOFF = sound("core.flight.takeoff");
    public static final DeferredHolder<SoundEvent, SoundEvent> LAND = sound("core.flight.land");
    public static final DeferredHolder<SoundEvent, SoundEvent> LAND_HARD = sound("core.flight.land_hard");
    public static final DeferredHolder<SoundEvent, SoundEvent> SURGE = sound("core.flight.surge");
    public static final DeferredHolder<SoundEvent, SoundEvent> HERO_LAUNCH = sound("core.flight.hero_launch");
    public static final DeferredHolder<SoundEvent, SoundEvent> HERO_TOUCH = sound("core.flight.hero_touch");
    public static final DeferredHolder<SoundEvent, SoundEvent> HERO_BRACE = sound("core.flight.hero_brace");
    public static final DeferredHolder<SoundEvent, SoundEvent> HERO_NOVA = sound("core.flight.hero_nova");
    /** Another flier rushing past the listener. */
    public static final DeferredHolder<SoundEvent, SoundEvent> PASS_BY = sound("core.flight.pass_by");
    public static final DeferredHolder<SoundEvent, SoundEvent> BURST = sound("core.flight.burst");
    public static final DeferredHolder<SoundEvent, SoundEvent> CRASH = sound("core.flight.crash");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLAP = sound("core.flight.flap");
    public static final DeferredHolder<SoundEvent, SoundEvent> FEATHER = sound("core.flight.feather");
    public static final DeferredHolder<SoundEvent, SoundEvent> STYLE = sound("core.flight.style");
    public static final DeferredHolder<SoundEvent, SoundEvent> FADE = sound("core.flight.fade");
    /** Tonal layers under the wind, one per source family; they rise with speed. */
    public static final DeferredHolder<SoundEvent, SoundEvent> HUM_SORCERY = sound("core.flight.hum_sorcery");
    public static final DeferredHolder<SoundEvent, SoundEvent> HUM_LEVITATION = sound("core.flight.hum_levitation");
    public static final DeferredHolder<SoundEvent, SoundEvent> BREATH_LICH = sound("core.flight.breath_lich");
    public static final DeferredHolder<SoundEvent, SoundEvent> SQUEAK = sound("core.flight.squeak");
    /** A soft touchdown for fliers that do not thump. */
    public static final DeferredHolder<SoundEvent, SoundEvent> SETTLE = sound("core.flight.settle");
    /** The flight is about to run out. */
    public static final DeferredHolder<SoundEvent, SoundEvent> WARN = sound("core.flight.warn");
    /** A deliberate set-down: the weight returns. */
    public static final DeferredHolder<SoundEvent, SoundEvent> RELEASE = sound("core.flight.release");

    /** Client-only stand-in wearing a flying player's skin and armor in the flight poses; never spawned or saved. */
    public static final DeferredHolder<EntityType<?>, EntityType<FlightAvatarEntity>> AVATAR = ENTITIES.register("flight_avatar",
            () -> EntityType.Builder.<FlightAvatarEntity>of(FlightAvatarEntity::new, MobCategory.MISC)
                    .sized(0.6f, 1.8f).noSummon().noSave().clientTrackingRange(0)
                    .build(AxthersHeros.id("flight_avatar").toString()));

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(AxthersHeros.id(name)));
    }

    public static void init(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        SOUNDS.register(modBus);
        ENTITIES.register(modBus);
        modBus.addListener((EntityAttributeCreationEvent e) -> e.put(AVATAR.get(), Mob.createMobAttributes().build()));
    }
}
