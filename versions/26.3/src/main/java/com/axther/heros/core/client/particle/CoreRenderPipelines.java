package com.axther.heros.core.client.particle;

import com.axther.heros.AxthersHeros;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/**
 * Additive ("emissive glow") particle rendering: colour is added to the scene scaled by alpha, depth is
 * tested but never written, so sparks and rings bloom over each other instead of sorting badly. Works with
 * and without order-independent transparency (the OIT set uses the vanilla additive path).
 */
public final class CoreRenderPipelines {
    public static final RenderPipeline ADDITIVE_PARTICLE = RenderPipeline.builder(RenderPipelines.PARTICLE_SNIPPET)
            .withLocation(AxthersHeros.id("pipeline/core/additive_particle"))
            .withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .build();

    public static final OitPipelineSet OIT_ADDITIVE_PARTICLE = OitPipelineSet.builder(AxthersHeros.id("core/additive_particle"),
            RenderPipeline.builder(RenderPipelines.OIT_PARTICLE_SNIPPET).withShaderDefine("OIT_ADDITIVE")).build();

    /** The particle layer every glowing flight particle renders in. */
    public static final SingleQuadParticle.Layer ADDITIVE = new SingleQuadParticle.Layer(true, TextureAtlas.LOCATION_PARTICLES,
            ADDITIVE_PARTICLE, OIT_ADDITIVE_PARTICLE);

    private CoreRenderPipelines() {}

    public static void register(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(ADDITIVE_PARTICLE);
        event.registerOitPipelineSet(OIT_ADDITIVE_PARTICLE);
    }
}
