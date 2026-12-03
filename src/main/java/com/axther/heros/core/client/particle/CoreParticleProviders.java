package com.axther.heros.core.client.particle;

import com.axther.heros.core.client.particle.ParticleStyle.Animation;
import com.axther.heros.core.client.particle.ParticleStyle.SizeCurve;
import com.axther.heros.core.fx.CoreParticles;
import com.axther.heros.core.fx.CoreParticles.FlightParticleType;
import net.minecraft.core.particles.ParticleType;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Motion and rendering of every shared particle. Frame counts match the sprite sheets painted by
 * {@code tools/art/core/particles_shared.py} (and the {@code assets/axthers_heros/particles/*.json} lists).
 */
public final class CoreParticleProviders {
    public static final Map<DeferredHolder<ParticleType<?>, FlightParticleType>, ParticleStyle> STYLES = new LinkedHashMap<>();

    static {
        STYLES.put(CoreParticles.EARTH_DEBRIS, ParticleStyle.builder(4).anim(Animation.RANDOM).life(30, 55).size(0.085f, SizeCurve.CONSTANT)
                .gravity(0.09f).friction(0.98f).physics().spin(0.4f).blended().lit().fade(0.0f, 0.8f).build());
        STYLES.put(CoreParticles.LIGHT_MOTE, ParticleStyle.builder(4).life(30, 60).size(0.06f, SizeCurve.PULSE)
                .gravity(-0.002f).friction(0.95f).fade(0.15f, 0.6f).build());
        STYLES.put(CoreParticles.LIFE_LEAF, ParticleStyle.builder(4).anim(Animation.LOOP).life(40, 75).size(0.09f, SizeCurve.CONSTANT)
                .gravity(0.012f).friction(0.94f).physics().spin(0.12f).sway(0.35f).blended().fade(0.1f, 0.75f).build());
        STYLES.put(CoreParticles.FLIGHT_DUST, ParticleStyle.builder(6).life(30, 56).size(0.34f, SizeCurve.GROW)
                .gravity(-0.002f).friction(0.9f).spin(0.02f).blended().lit().fade(0.12f, 0.35f).build());
    }

    private CoreParticleProviders() {}

    public static void register(RegisterParticleProvidersEvent event) {
        STYLES.forEach((type, style) -> event.registerSpriteSet(type.get(), sprites -> new FlightParticle.Provider(style, sprites)));
    }
}
