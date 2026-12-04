package com.axther.heros.core.client.fx;

import foundry.veil.api.client.render.post.PostPipeline;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/**
 * The camera the world was really drawn with this frame, read from the render-stage event: the projection with view
 * bobbing, the hurt tilt and every FOV change in it, and the plain camera rotation. Veil folds the bob into its view
 * matrix instead, which puts its camera origin a few centimetres off the eye; 0.11's shaders built each view ray through
 * a point a tenth of a block in front of that origin, so every ray swung with each step and the effects bobbed. The
 * shaders' {@code axthers_heros:hero_space} rebuilds rays through the far plane with these matrices instead.
 */
public final class HeroCamera {
    private HeroCamera() {}

    private static final Matrix4f PROJ = new Matrix4f(), IPROJ = new Matrix4f(), VIEW = new Matrix4f(), IVIEW = new Matrix4f();
    private static boolean valid;

    /** Records the frame's matrices (any level render stage carries them). */
    public static void capture(RenderLevelStageEvent e) {
        PROJ.set(e.getProjectionMatrix());
        PROJ.invert(IPROJ);
        VIEW.set(e.getModelViewMatrix());
        VIEW.invert(IVIEW);
        valid = true;
    }

    public static boolean valid() {
        return valid;
    }

    /** The projection the level was drawn with, bobbing included. */
    public static Matrix4f projection() {
        return PROJ;
    }

    public static Matrix4f view() {
        return VIEW;
    }

    /** Sends the matrices to a pipeline's {@code HeroProj}, {@code HeroIProj}, {@code HeroView} and {@code HeroIView}. */
    public static void upload(PostPipeline p) {
        p.getUniformSafe("HeroProj").setMatrix(PROJ);
        p.getUniformSafe("HeroIProj").setMatrix(IPROJ);
        p.getUniformSafe("HeroView").setMatrix(VIEW);
        p.getUniformSafe("HeroIView").setMatrix(IVIEW);
    }
}
