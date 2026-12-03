package com.axther.heros.core.client.fx;

import com.axther.heros.AxthersHeros;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import foundry.veil.api.client.render.VeilRenderBridge;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.framebuffer.AdvancedFbo;
import foundry.veil.api.client.render.framebuffer.FramebufferAttachmentDefinition;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;

/**
 * An HDR emissive buffer that shares the main depth texture, so glowing geometry is occluded by the world exactly but
 * never darkened by it. {@code axthers_heros:flight} blurs it down and adds it back as bloom, after translucency, so a
 * glow over water stays in front of the water.
 */
public final class FlightGlow {
    public static final ResourceLocation TARGET = AxthersHeros.id("glow");

    /** Additive, camera-relative quads with {@code u} = distance along the stroke and {@code v} = 0..1 across it. */
    public static final RenderType GLOW = RenderType.create("axthers_heros_air_glow",
            DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 8192, false, false,
            RenderType.CompositeState.builder()
                    .setShaderState(VeilRenderBridge.shaderState(AxthersHeros.id("air_glow")))
                    .setTransparencyState(VeilRenderType.additiveTransparencyShard())
                    .setWriteMaskState(VeilRenderType.colorWriteShard())
                    .setCullState(VeilRenderType.noCullShard())
                    .setOutputState(VeilRenderBridge.outputState(FlightGlow::target))
                    .createCompositeState(false));

    private static AdvancedFbo fbo;
    private static int width, height, depthId;
    private static boolean broken;
    /** Cleared this frame and not yet composited: only then may glow be drawn into it. */
    private static boolean fresh;
    /** Frames since glow geometry was last submitted; the post pipeline stays alive a little past it. */
    private static int idleFrames = Integer.MAX_VALUE;

    private FlightGlow() {}

    public static boolean enabled() {
        return !broken && VisualConfig.on(VisualConfig.GLOW) && VisualConfig.on(VisualConfig.POST_EFFECTS);
    }

    /** Glow was drawn within the last few frames, so the composite must run. */
    public static boolean recent() {
        return idleFrames < 3;
    }

    private static AdvancedFbo target() {
        return fbo != null ? fbo : AdvancedFbo.getMainFramebuffer();
    }

    /** Ensures the buffer matches the main target and clears it. Call once per frame before any glow is drawn. */
    public static boolean beginFrame() {
        if (idleFrames < Integer.MAX_VALUE) idleFrames++;
        // the post pipeline samples this buffer even with glow off, so it exists whenever post effects do
        if (broken || !VisualConfig.on(VisualConfig.POST_EFFECTS)) {
            release();
            return false;
        }
        try {
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            int depth = main.getDepthTextureId();
            if (fbo == null || width != main.width || height != main.height || depthId != depth) {
                release();
                fbo = AdvancedFbo.withSize(main.width, main.height)
                        .setFormat(FramebufferAttachmentDefinition.Format.RGBA16F)
                        .setFilter(true, false)
                        .addColorTextureBuffer()
                        .setDepthTextureWrapper(depth)
                        .setDebugLabel("Super Human Era Glow")
                        .build(true);
                width = main.width;
                height = main.height;
                depthId = depth;
            }
            var manager = VeilRenderSystem.renderer().getFramebufferManager();
            if (manager.getFramebuffer(TARGET) != fbo) manager.setFramebuffer(TARGET, fbo);
            fbo.bind(false);
            fbo.clear(0f, 0f, 0f, 0f, GL11.GL_COLOR_BUFFER_BIT);
            main.bindWrite(true);
            fresh = true;
            return true;
        } catch (RuntimeException e) {
            AxthersHeros.LOGGER.error("Flight glow buffer failed; glow disabled for this session", e);
            broken = true;
            release();
            return false;
        }
    }

    /** The buffer was cleared this frame, so glow may be drawn into it. */
    public static boolean ready() {
        return fresh && fbo != null && enabled();
    }

    /** The buffer exists, so the composite can read it. */
    public static boolean exists() {
        return fbo != null;
    }

    /** No more glow this frame; the next frame must clear first. */
    public static void endFrame() {
        fresh = false;
    }

    /** Marks that glow geometry was submitted this frame. */
    public static void drawn() {
        idleFrames = 0;
    }

    public static void release() {
        if (fbo == null) return;
        try {
            var manager = VeilRenderSystem.renderer().getFramebufferManager();
            if (manager.getFramebuffer(TARGET) == fbo) manager.removeFramebuffer(TARGET);
        } catch (RuntimeException ignored) {
            // Veil is shutting down with us
        }
        fbo.free();
        fbo = null;
        fresh = false;
        idleFrames = Integer.MAX_VALUE;
    }
}
