package com.axther.heros.core.fx;

import com.axther.heros.AxthersHeros;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;


/**
 * The shared particle library. Every type takes {@link FlightParticleOptions} (tint, scale, lifetime, flags),
 * has a hand-painted animated sprite sheet and renders additive and fullbright unless noted.
 * Ids are {@code axthers_heros:<name>}; other modules can spawn them by id through the particle registry or
 * {@code /particle}.
 */
public final class CoreParticles {
    private static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, AxthersHeros.MODID);

    public static final DeferredHolder<ParticleType<?>, FlightParticleType> EARTH_DEBRIS = reg("earth_debris");
    public static final DeferredHolder<ParticleType<?>, FlightParticleType> LIGHT_MOTE = reg("light_mote");
    public static final DeferredHolder<ParticleType<?>, FlightParticleType> LIFE_LEAF = reg("life_leaf");
    /** Ground dust kicked up by a flier: a soft, noisy-edged puff (tools/art/core/flight_particles.py). */
    public static final DeferredHolder<ParticleType<?>, FlightParticleType> FLIGHT_DUST = reg("flight_dust");

    private CoreParticles() {}

    private static DeferredHolder<ParticleType<?>, FlightParticleType> reg(String name) {
        return PARTICLES.register(name, () -> new FlightParticleType(false));
    }

    public static void init(IEventBus modBus) {
        PARTICLES.register(modBus);
    }

    public static final class FlightParticleType extends ParticleType<FlightParticleOptions> {
        private final MapCodec<FlightParticleOptions> codec;
        private final StreamCodec<RegistryFriendlyByteBuf, FlightParticleOptions> streamCodec;

        FlightParticleType(boolean overrideLimiter) {
            super(overrideLimiter);
            this.codec = FlightParticleOptions.codec(this);
            this.streamCodec = FlightParticleOptions.streamCodec(this);
        }

        @Override
        public MapCodec<FlightParticleOptions> codec() {
            return codec;
        }

        @Override
        public StreamCodec<? super RegistryFriendlyByteBuf, FlightParticleOptions> streamCodec() {
            return streamCodec;
        }

        /** Untinted default options. */
        public FlightParticleOptions options() {
            return new FlightParticleOptions(this, -1, 1f, 0, 0);
        }
    }
}
