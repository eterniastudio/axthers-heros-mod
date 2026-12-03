package com.axther.heros.core.client.particle;

import com.axther.heros.core.fx.FlightParticleOptions;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** The one particle class behind every flight particle type; behaviour comes from its {@link ParticleStyle}. */
public class FlightParticle extends SingleQuadParticle {
    private static final float HALF_PI = (float) (Math.PI / 2);

    private final SpriteSet sprites;
    private final ParticleStyle style;
    private final boolean flat;
    /** False when {@link FlightParticleOptions#NO_GLOW} asks for world lighting on a normally fullbright style. */
    private final boolean glow;
    private final float baseSize;
    private final float baseAlpha;
    private final float rollSpeed;
    private final int frameOffset;
    private final float swayPhase;
    private final int fixedFrame;

    protected FlightParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd,
                             FlightParticleOptions options, ParticleStyle style, SpriteSet sprites) {
        super(level, x, y, z, sprites.first());
        this.sprites = sprites;
        this.style = style;
        this.flat = options.has(FlightParticleOptions.FLAT);
        this.glow = style.glow() && !options.has(FlightParticleOptions.NO_GLOW);
        if (options.has(FlightParticleOptions.STILL)) {
            this.xd = this.yd = this.zd = 0;
        } else {
            this.xd = xd;
            this.yd = yd;
            this.zd = zd;
        }
        this.gravity = options.has(FlightParticleOptions.HEAVY) ? Math.max(style.gravity(), 1.0f) : style.gravity();
        this.friction = style.friction();
        this.hasPhysics = style.physics();
        this.lifetime = options.lifetime() > 0 ? options.lifetime()
                : style.minLife() + (style.maxLife() > style.minLife() ? random.nextInt(style.maxLife() - style.minLife() + 1) : 0);
        this.baseSize = style.size() * options.scale() * (0.85f + random.nextFloat() * 0.3f);
        this.quadSize = baseSize;
        int c = options.color();
        this.rCol = ARGB.red(c) / 255f;
        this.gCol = ARGB.green(c) / 255f;
        this.bCol = ARGB.blue(c) / 255f;
        this.baseAlpha = ARGB.alpha(c) / 255f;
        this.alpha = baseAlpha;
        this.rollSpeed = style.spin() == 0 ? 0 : (random.nextFloat() * 2 - 1) * style.spin();
        this.roll = this.oRoll = style.spin() == 0 && !flat ? 0 : random.nextFloat() * Mth.TWO_PI;
        this.frameOffset = random.nextInt(Math.max(1, style.frames()));
        this.fixedFrame = random.nextInt(Math.max(1, style.frames()));
        this.swayPhase = random.nextFloat() * Mth.TWO_PI;
        this.setSize(0.1f, 0.1f);
        updateSprite();
    }

    @Override
    protected Layer getLayer() {
        return style.additive() ? CoreRenderPipelines.ADDITIVE : Layer.TRANSLUCENT;
    }

    @Override
    public void tick() {
        super.tick();
        if (removed) return;
        oRoll = roll;
        roll += rollSpeed * (onGround ? 0.2f : 1f);
        if (style.sway() > 0) {
            float s = Mth.sin(age * 0.18f + swayPhase) * style.sway();
            xd += s * 0.01;
            zd += Mth.cos(age * 0.13f + swayPhase) * style.sway() * 0.01;
        }
        updateSprite();
        float t = age / (float) Math.max(1, lifetime);
        float a = 1f;
        if (t < style.fadeIn()) a = t / Math.max(1e-3f, style.fadeIn());
        else if (t > style.fadeOut()) a = 1f - (t - style.fadeOut()) / Math.max(1e-3f, 1f - style.fadeOut());
        a = a * a * (3 - 2 * a); // smoothstep
        if (style.flicker() > 0) a *= 1f - style.flicker() * random.nextFloat();
        this.alpha = Mth.clamp(baseAlpha * a, 0f, 1f);
    }

    private void updateSprite() {
        int n = Math.max(1, style.frames());
        int frame = switch (style.animation()) {
            case AGE -> Math.min(n - 1, age * n / Math.max(1, lifetime));
            case LOOP -> (frameOffset + age / ParticleStyle.LOOP_TICKS) % n;
            case RANDOM -> fixedFrame;
        };
        setSprite(sprites.get(frame, Math.max(1, n - 1)));
    }

    @Override
    public float getQuadSize(float partial) {
        float t = Mth.clamp((age + partial) / Math.max(1, lifetime), 0f, 1f);
        float k = switch (style.sizeCurve()) {
            case CONSTANT -> 1f;
            case SHRINK -> 1f - t * t;
            case GROW -> 0.6f + 0.8f * t;
            case POP -> t < 0.15f ? t / 0.15f : 1f - (t - 0.15f) * 0.5f;
            case PULSE -> 0.8f + 0.2f * Mth.sin((age + partial) * 0.4f + swayPhase);
            case EXPAND -> 0.15f + 1.0f * (1f - (1f - t) * (1f - t) * (1f - t)); // ease-out cubic
        };
        return baseSize * Math.max(0.01f, k);
    }

    @Override
    public int getLightCoords(float partial) {
        return glow ? LightCoordsUtil.FULL_BRIGHT : super.getLightCoords(partial);
    }

    @Override
    public void extract(QuadParticleRenderState state, Camera camera, float partial) {
        if (!flat) {
            super.extract(state, camera, partial);
            return;
        }
        float r = Mth.lerp(partial, oRoll, roll);
        // lie on the ground plane, visible from above and below
        extractRotatedQuad(state, camera, new Quaternionf().rotateY(r).rotateX(-HALF_PI), partial);
        extractRotatedQuad(state, camera, new Quaternionf().rotateY(r).rotateX(HALF_PI), partial);
    }

    /** Provider shared by all types: the style is fixed per type, the options per particle. */
    public record Provider(ParticleStyle style, SpriteSet sprites) implements ParticleProvider<FlightParticleOptions> {
        @Override
        public @Nullable Particle createParticle(FlightParticleOptions options, ClientLevel level, double x, double y, double z,
                                                 double xd, double yd, double zd, RandomSource random) {
            return new FlightParticle(level, x, y, z, xd, yd, zd, options, style, sprites);
        }
    }
}
