package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightGlow;
import com.axther.heros.core.client.fx.SourceLook;
import com.axther.heros.core.flight.FlightManager;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import foundry.veil.api.client.render.VeilRenderBridge;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Flight drawn as geometry: the wake ribbon a fast flier leaves, the energy core a hero's wake carries at speed (into
 * the HDR glow buffer), the shear line off a hero's leading fist, pressure rings, and the vapour collar of a sonic boom.
 * <p>
 * Every stroke is a camera-facing strip whose {@code u} is distance along it in blocks and whose {@code v} runs 0..1
 * across it; the {@code air_shear} shader turns that into soft, turbulent air and {@code air_glow} into a hot core, so
 * the CPU emits one quad per segment and never fakes soft edges with extra geometry.
 */
public final class FlightTrails {
    private FlightTrails() {}

    /** Points kept per trail (one a tick: a little under a second of path). */
    static final int LENGTH = 16;
    /** Drawn only within this many blocks of the camera. */
    static final double CULL = 112;
    /** One's own wake starts this far behind the body (the chase camera looks down it). */
    static final double SELF_GAP = 1.3;
    /** Points a cut trail loses from its tail every tick. */
    static final int CUT_RATE = 4;
    private static final int MAX_RINGS = 48;

    static final RenderType AIR = RenderType.create("axthers_heros_air_shear",
            DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 16384, false, true,
            RenderType.CompositeState.builder()
                    .setShaderState(VeilRenderBridge.shaderState(AxthersHeros.id("air_shear")))
                    .setTransparencyState(VeilRenderType.translucentTransparencyShard())
                    .setWriteMaskState(VeilRenderType.colorWriteShard())
                    .setCullState(VeilRenderType.noCullShard())
                    .createCompositeState(false));

    /** Separate sources: asking a shared source for a second type would end the first one's batch mid-draw. */
    private static final MultiBufferSource.BufferSource AIR_BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(1 << 18));
    private static final MultiBufferSource.BufferSource GLOW_BUFFERS = MultiBufferSource.immediate(new ByteBufferBuilder(1 << 17));

    private record Point(Vec3 at, int tick) {}

    private static final class Trail {
        final ArrayDeque<Point> points = new ArrayDeque<>();
        int rgb, energyRgb;
        float alpha, width, energy;
        /** The world's light at the flier, 0 (dark) to 1 (daylight). */
        float light = 1f;
        /** The local player's own wake (drawn only from a third-person camera). */
        boolean self, cut, torn;
        int life = LENGTH;
    }

    /** {@code tear} is 0 for a clean ring, or the seed of a torn one (the sonic burst). */
    private record Ring(Vec3 at, Vec3 travel, float radius, int rgb, int life, int born, Vec3 u, Vec3 v, float light,
                        float tear, float glow) {}

    private record Collar(int pilot, float width, Vec3 axis, float tear, int born) {}

    private static final Vec3 FLAT_U = new Vec3(1, 0, 0), FLAT_V = new Vec3(0, 0, -1);
    private static final Map<Integer, Trail> BODY = new HashMap<>();
    private static final Map<Integer, Trail> FIST = new HashMap<>();
    private static final List<Ring> RINGS = new ArrayList<>();
    private static final Map<Integer, Collar> COLLARS = new HashMap<>();
    private static int clock;

    // ------------------------------------------------------------------ what the effect code asks for

    static void condensation(int pilot, float width, Vec3 axis, float tear) {
        if (COLLARS.size() < 16 || COLLARS.containsKey(pilot)) COLLARS.put(pilot, new Collar(pilot, width, axis, tear, clock));
    }

    /** A flat pressure ring at {@code at} (on the ground or in the air) growing to {@code radius} blocks. */
    public static void ring(Vec3 at, float radius, int rgb) {
        ring(at, radius, rgb, FLAT_U, FLAT_V);
    }

    /** A pressure ring in the plane of the unit vectors {@code u} and {@code v}. */
    public static void ring(Vec3 at, float radius, int rgb, Vec3 u, Vec3 v) {
        ring(at, radius, rgb, u, v, 0f);
    }

    /** A ring torn when {@code tear} is not 0: uneven along its length, with one clean gap at {@link #tearAngle}. */
    public static void ring(Vec3 at, float radius, int rgb, Vec3 u, Vec3 v, float tear) {
        movingRing(at, Vec3.ZERO, radius, rgb, u, v, tear, 14, 0, 0f);
    }

    /** A ring that drifts by {@code travel} over its life; {@code glow} > 0 gives it an emissive rim. */
    static void movingRing(Vec3 at, Vec3 travel, float radius, int rgb, Vec3 u, Vec3 v, float tear, int life, int delay, float glow) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        if (RINGS.size() >= MAX_RINGS) RINGS.removeFirst();
        RINGS.add(new Ring(at, travel, radius, rgb, life, clock + delay, u, v, lightAt(level, at), tear, glow));
    }

    /** Where a torn ring's gap is, as the angle {@code g} of the point {@code u cos g + v sin g}. */
    public static double tearAngle(float tear) {
        return Math.PI / 2 - tear * 1.7;
    }

    /** A landing or a crash: the flier's trails run out from the tail now (no column of air left standing over it). */
    public static void cut(int entityId) {
        Trail b = BODY.get(entityId), f = FIST.get(entityId);
        if (b != null) b.cut = true;
        if (f != null) f.cut = true;
    }

    private static float lightAt(ClientLevel level, Vec3 at) {
        return Mth.clamp(level.getMaxLocalRawBrightness(BlockPos.containing(at)) / 15f, 0f, 1f);
    }

    // ------------------------------------------------------------------ recording

    public static void tick() {
        clock++;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused()) return;
        WaterWake.tick(level, clock);
        COLLARS.values().removeIf(c -> clock - c.born() > 15 || level.getEntity(c.pilot()) == null);
        RINGS.removeIf(r -> clock - r.born() > r.life());
        for (Player p : level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            ResourceLocation src = FlightPoses.INSTANCE.source(p.getId());
            boolean self = p == mc.player;
            boolean visible = pose.active() && !p.isInvisible();
            boolean fast = visible && pose.speed01() > 0.45f
                    && pose.mode() != FlightView.Mode.FALL && pose.mode() != FlightView.Mode.LANDING;
            if (visible && FlightManager.data(p).airborne && mc.player != null && mc.player.distanceToSqr(p) < 64 * 64)
                WaterWake.skim(level, p, clock);

            Vec3 center = p.position().add(0, p.getBbHeight() * 0.45, 0);
            float light = lightAt(level, center);
            SourceLook look = SourceLook.of(src);
            float energy = look.glows() ? Mth.clamp((pose.speed01() - 0.6f) / 0.35f, 0f, 1f) : 0f;
            if (self) energy = Math.max(energy, Aerobatics.boostIntensity());
            record(BODY, p.getId(), fast, center, pose, false, light, look, energy).ifPresent(t -> t.self = self);

            Vec3 step = new Vec3(p.getX() - p.xo, p.getY() - p.yo, p.getZ() - p.zo);
            boolean shear = fast && FlightService.HERO.equals(src) && step.lengthSqr() > 0.25
                    && (pose.mode() == FlightView.Mode.SURGE || pose.mode() == FlightView.Mode.DIVE);
            Vec3 fist = shear ? center.add(step.normalize().scale(1.1)) : center;
            record(FIST, p.getId(), shear, fist, pose, true, light, look, energy).ifPresent(t -> t.self = self);
        }
        BODY.keySet().removeIf(id -> level.getEntity(id) == null);
        FIST.keySet().removeIf(id -> level.getEntity(id) == null);
    }

    private static Optional<Trail> record(Map<Integer, Trail> map, int id, boolean on, Vec3 at, FlightView.Pose pose,
                                                    boolean fist, float light, SourceLook look, float energy) {
        Trail t = map.get(id);
        if (t != null && t.cut) {
            // a landing or crash runs the trail out from its tail; a flier still fast starts a fresh one
            for (int i = 0; i < CUT_RATE && !t.points.isEmpty(); i++) t.points.removeLast();
            t.alpha *= 0.55f;
            t.energy *= 0.4f;
            if (t.points.size() < 2 || on) map.remove(id);
            if (!on) return Optional.ofNullable(map.get(id));
            t = null;
        }
        if (on) {
            if (t == null) map.put(id, t = new Trail());
            t.points.addFirst(new Point(at, clock));
            while (t.points.size() > LENGTH) t.points.removeLast();
            t.light = light;
            float fade = Mth.clamp((pose.speed01() - 0.45f) / 0.4f, 0f, 1f);
            if (fist) {
                t.rgb = 0xE6E8EE;
                t.alpha = 0.6f * fade;
                t.width = 0.16f;
                t.energyRgb = 0xDDF2FF;
                t.energy = energy * 0.8f;
            } else {
                t.rgb = look.trail();
                t.alpha = look.trailAlpha() * fade;
                t.width = look.trailWidth();
                t.life = look.trailLife();
                t.torn = look.torn();
                t.energyRgb = look.energy();
                // the core eases in and out instead of popping with the boost
                t.energy += (energy - t.energy) * (energy > t.energy ? 0.45f : 0.15f);
            }
        } else if (t != null) {
            // the trail runs out quickly behind a flier that slowed (no column left standing)
            Iterator<Point> it = t.points.descendingIterator();
            while (it.hasNext() && clock - it.next().tick() >= LENGTH / 2) it.remove();
            t.alpha *= 0.8f;
            t.energy *= 0.6f;
            if (t.points.size() < 2) map.remove(id);
        }
        return Optional.ofNullable(map.get(id));
    }

    /** Air takes the world's light: darker and fainter at night, never brighter than what is around it. */
    private static int lit(int rgb, float light) {
        return SourceLook.scale(rgb, 0.3f + 0.7f * light);
    }

    // ------------------------------------------------------------------ drawing

    static boolean hasWork() {
        return !BODY.isEmpty() || !FIST.isEmpty() || !RINGS.isEmpty() || !COLLARS.isEmpty() || WaterWake.visible();
    }

    /** Draws everything for this frame; call from the {@code AFTER_PARTICLES} stage. */
    static void render(PoseStack pose, Vec3 cam, float partial) {
        if (!hasWork()) return;
        float density = Math.min(1f, ClientFx.particleDensity());
        if (density <= 0f) return;
        Minecraft mc = Minecraft.getInstance();
        VertexConsumer air = AIR_BUFFERS.getBuffer(AIR);
        boolean glowOn = FlightGlow.ready();
        VertexConsumer glow = glowOn ? GLOW_BUFFERS.getBuffer(FlightGlow.GLOW) : null;
        boolean glowDrawn = false;
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        PoseStack.Pose last = pose.last();

        for (Map<Integer, Trail> map : List.of(BODY, FIST)) {
            for (Trail t : map.values()) {
                if (t.self && firstPerson) continue;
                glowDrawn |= ribbon(air, glow, last, t, cam, partial, density);
            }
        }
        for (Collar collar : COLLARS.values()) {
            if (mc.level.getEntity(collar.pilot()) instanceof Player p && !p.isInvisible() && !(firstPerson && p == mc.player))
                collar(air, last, p, collar, cam, partial, density);
        }
        for (Ring r : RINGS) glowDrawn |= ring(air, glow, last, r, cam, partial, density);
        WaterWake.render(air, last, cam, clock, partial, density);

        AIR_BUFFERS.endBatch();
        if (glowOn) {
            GLOW_BUFFERS.endBatch();
            if (glowDrawn) FlightGlow.drawn();
        }
    }

    /**
     * The wake: newest point first, its head following the drawn body between ticks, width and alpha falling smoothly
     * toward the tail. Returns whether it drew glow.
     */
    private static boolean ribbon(VertexConsumer air, VertexConsumer glow, PoseStack.Pose pose, Trail t, Vec3 cam,
                                  float partial, float density) {
        if (t.points.size() < 2 || t.alpha <= 0.004f) return false;
        Point[] pts = t.points.toArray(Point[]::new);
        if (pts[0].at().distanceToSqr(cam) > CULL * CULL) return false;
        int n = pts.length;
        Vec3[] at = new Vec3[n];
        float[] age = new float[n], wob = new float[n];
        for (int i = 0; i < n; i++) {
            at[i] = pts[i].at().subtract(cam);
            age[i] = clock - pts[i].tick() + partial;
            wob[i] = TrailShape.wobble(pts[i].tick());
        }
        boolean live = pts[0].tick() == clock && !t.cut;
        if (live) {
            // the head sits where the body is drawn this frame
            at[0] = at[1].add(at[0].subtract(at[1]).scale(partial));
            age[0] = 0f;
        }
        int first = 0;
        if (t.self) {
            double left = SELF_GAP;
            while (first < n - 1) {
                double seg = at[first].distanceTo(at[first + 1]);
                if (seg > left) {
                    float f = (float) (left / seg);
                    at[first] = at[first].add(at[first + 1].subtract(at[first]).scale(f));
                    age[first] = Mth.lerp(f, age[first], age[first + 1]);
                    wob[first] = Mth.lerp(f, wob[first], wob[first + 1]);
                    break;
                }
                left -= seg;
                first++;
            }
            if (first >= n - 1) return false;
        }

        float base = t.alpha * density * (0.45f + 0.55f * t.light);
        int rgb = lit(t.rgb, t.light);
        boolean soft = live || t.self;
        boolean drawGlow = glow != null && t.energy > 0.02f && t.energyRgb != 0;
        float glowLife = t.life * 0.6f;
        float dist = 0f;
        for (int i = first; i < n - 1; i++) {
            float k0 = Mth.clamp(1f - age[i] / t.life, 0f, 1f), k1 = Mth.clamp(1f - age[i + 1] / t.life, 0f, 1f);
            if (k0 <= 0f && k1 <= 0f) break;
            float segLen = (float) at[i].distanceTo(at[i + 1]);
            int t0 = pts[i].tick(), t1 = pts[i + 1].tick();
            float lead = i == first && soft ? 0.25f : 1f;
            if (!(t.torn && TrailShape.gap(t0))) {
                float w0 = t.torn ? k0 * TrailShape.tornWidth(t0) : k0;
                float w1 = t.torn ? k1 * TrailShape.tornWidth(t1) : k1;
                float a0 = t.torn ? TrailShape.tornAlpha(t0) : 1f, a1 = t.torn ? TrailShape.tornAlpha(t1) : 1f;
                // the wake spreads as it ages: narrow behind the body, wide and faint at the tail
                float spread0 = 1f + 0.6f * (1f - k0), spread1 = 1f + 0.6f * (1f - k1);
                strip(air, pose, at[i], at[i + 1], t.width * w0 * wob[i] * spread0, t.width * w1 * wob[i + 1] * spread1,
                        dist, dist + segLen, rgb, base * k0 * k0 * lead * a0, base * k1 * k1 * a1);
            }
            if (drawGlow) {
                float g0 = Mth.clamp(1f - age[i] / glowLife, 0f, 1f), g1 = Mth.clamp(1f - age[i + 1] / glowLife, 0f, 1f);
                if (g0 > 0f || g1 > 0f) {
                    float core = t.width * 0.3f;
                    strip(glow, pose, at[i], at[i + 1], core * (0.4f + 0.6f * g0), core * (0.4f + 0.6f * g1), dist, dist + segLen,
                            t.energyRgb, t.energy * g0 * g0 * lead, t.energy * g1 * g1);
                }
            }
            dist += segLen;
        }
        return drawGlow;
    }

    /** A camera-facing strip from {@code a} (width {@code wa}) to {@code b} (width {@code wb}). */
    private static void strip(VertexConsumer buf, PoseStack.Pose pose, Vec3 a, Vec3 b, float wa, float wb,
                              float ua, float ub, int rgb, float aa, float ab) {
        if (aa <= 0.002f && ab <= 0.002f) return;
        Vec3 d = b.subtract(a);
        Vec3 side = d.cross(a.add(b).scale(0.5));
        if (side.lengthSqr() < 1e-10) side = d.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < 1e-10) side = new Vec3(1, 0, 0);
        side = side.normalize();
        Vec3 ha = side.scale(wa * 0.5), hb = side.scale(wb * 0.5);
        int ca = SourceLook.argb(rgb, aa), cb = SourceLook.argb(rgb, ab);
        vertex(buf, pose, a.subtract(ha), ua, 0, ca);
        vertex(buf, pose, a.add(ha), ua, 1, ca);
        vertex(buf, pose, b.add(hb), ub, 1, cb);
        vertex(buf, pose, b.subtract(hb), ub, 0, cb);
    }

    /** A quad with explicit stroke coordinates per corner. */
    static void quad(VertexConsumer buf, PoseStack.Pose pose, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                     float u0, float u1, float v0, float v1, int c0, int c1, int c2, int c3) {
        vertex(buf, pose, p0, u0, v0, c0);
        vertex(buf, pose, p1, u0, v1, c1);
        vertex(buf, pose, p2, u1, v1, c2);
        vertex(buf, pose, p3, u1, v0, c3);
    }

    private static void vertex(VertexConsumer buf, PoseStack.Pose pose, Vec3 p, float u, float v, int c) {
        buf.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setUv(u, v).setColor(c);
    }

    /** The vapour collar of a sonic boom: a cone of condensation opening toward the shockwave. */
    private static void collar(VertexConsumer out, PoseStack.Pose pose, Player pilot, Collar collar, Vec3 cam,
                               float partial, float density) {
        float t = Mth.clamp((clock - collar.born() + partial) / 15f, 0, 1);
        Vec3 center = pilot.getPosition(partial).add(0, pilot.getBbHeight() * 0.5, 0).subtract(cam);
        if (center.lengthSqr() > CULL * CULL) return;
        Vec3 dir = collar.axis();
        Vec3 u = dir.cross(Math.abs(dir.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        Vec3 v = dir.cross(u);
        float bloom = (float) Math.sin(Math.PI * t);
        float width = 0.42f + collar.width() * (0.5f + 0.5f * bloom);
        float depth = width * (0.7f + t * 0.65f);
        Vec3 shoulder = center.add(dir.scale(0.42)), lip = shoulder.add(dir.scale(depth));
        Vec3 hem = lip.add(dir.scale(depth * 0.25));
        int rgb = lit(0xCFD9DF, lightAt((ClientLevel) pilot.level(), pilot.position()));
        int segs = 32;
        for (int i = 0; i < segs; i++) {
            double a = Math.PI * 2 * i / segs, b = Math.PI * 2 * (i + 1) / segs;
            float ua = (float) (a * width), ub = (float) (b * width);
            int ca = SourceLook.argb(rgb, bloom * density * 0.8f * torn(collar.tear(), a));
            int cb = SourceLook.argb(rgb, bloom * density * 0.8f * torn(collar.tear(), b));
            // shoulder → lip carries the body of the cone, lip → hem frays it out
            quad(out, pose, on(shoulder, u, v, a, 0.34), on(lip, u, v, a, width), on(lip, u, v, b, width), on(shoulder, u, v, b, 0.34),
                    ua, ub, 0f, 0.5f, ca, ca, cb, cb);
            quad(out, pose, on(lip, u, v, a, width), on(hem, u, v, a, width * 1.08), on(hem, u, v, b, width * 1.08), on(lip, u, v, b, width),
                    ua, ub, 0.5f, 1f, ca, ca, cb, cb);
        }
    }

    /** A pressure ring expanding (ease out) and thinning as it fades; sonic rings also burn a rim into the glow. */
    private static boolean ring(VertexConsumer air, VertexConsumer glow, PoseStack.Pose pose, Ring r, Vec3 cam,
                                float partial, float density) {
        if (clock < r.born() || r.at().distanceToSqr(cam) > CULL * CULL) return false;
        float t = Mth.clamp((clock - r.born() + partial) / r.life(), 0f, 1f);
        float grow = 1f - (1f - t) * (1f - t) * (1f - t);
        float rad = r.radius() * (0.2f + 0.8f * grow);
        float left = (1f - t) * density * (0.45f + 0.55f * r.light());
        float band = Mth.lerp(t, 0.24f, 0.1f);
        double advance = 1 - Math.pow(0.78, t * r.life());
        Vec3 c = r.at().add(r.travel().scale(advance)).subtract(cam);
        boolean shock = r.tear() != 0;
        int soft = lit(r.rgb(), r.light());
        band(air, pose, c, r.u(), r.v(), rad * (1f - band), rad, soft, (shock ? 0.75f : 0.45f) * left, r.tear(), shock);
        if (shock) band(air, pose, c, r.u(), r.v(), rad * (1f - band - 0.17f), rad * (1f - band - 0.08f), soft, 0.3f * left, r.tear() + 0.7f, true);
        if (glow == null || r.glow() <= 0f) return false;
        float heat = r.glow() * (1f - t) * (1f - t);
        if (heat <= 0.01f) return false;
        band(glow, pose, c, r.u(), r.v(), rad * (1f - band * 0.4f), rad * (1f - band * 0.1f), 0xBFE4FF, heat * 0.6f, r.tear(), shock);
        return true;
    }

    /** A flat band from {@code rIn} to {@code rOut} in the plane of {@code u} and {@code v}. */
    private static void band(VertexConsumer buf, PoseStack.Pose pose, Vec3 c, Vec3 u, Vec3 v, float rIn, float rOut, int rgb,
                             float alpha, float tear, boolean fadeNear) {
        if (alpha * 255 < 2) return;
        int seg = 56;
        for (int i = 0; i < seg; i++) {
            double a0 = i * Math.PI * 2 / seg, a1 = (i + 1) * Math.PI * 2 / seg;
            double w0 = tear == 0 ? 1 : 1 + 0.025 * Math.sin(3 * a0 + tear) + 0.012 * Math.cos(7 * a0 - tear);
            double w1 = tear == 0 ? 1 : 1 + 0.025 * Math.sin(3 * a1 + tear) + 0.012 * Math.cos(7 * a1 - tear);
            Vec3 i0 = on(c, u, v, a0, rIn * w0), o0 = on(c, u, v, a0, rOut * w0);
            Vec3 i1 = on(c, u, v, a1, rIn * w1), o1 = on(c, u, v, a1, rOut * w1);
            float a = alpha * torn(tear, a0) * (fadeNear ? near(i0) : 1f);
            float b = alpha * torn(tear, a1) * (fadeNear ? near(i1) : 1f);
            if (a + b < 0.005f) continue;
            float ua = (float) (a0 * rOut), ub = (float) (a1 * rOut);
            quad(buf, pose, i0, o0, o1, i1, ua, ub, 0f, 1f, SourceLook.argb(rgb, a), SourceLook.argb(rgb, a), SourceLook.argb(rgb, b), SourceLook.argb(rgb, b));
        }
    }

    /** Air close to the camera fades out (a ring sweeping past is never a sheet across the view). */
    static float near(Vec3 relative) {
        float x = Mth.clamp(((float) relative.length() - 1.2f) / 2.3f, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    /** How much of a torn ring is left at angle {@code a}: uneven, with one clean gap at {@link #tearAngle}. */
    static float torn(float tear, double a) {
        if (tear == 0f) return 1f;
        double n = 0.62 + 0.26 * Math.sin(2 * a + tear) + 0.2 * Math.sin(3 * a + tear * 2.3) + 0.14 * Math.sin(5 * a + tear * 3.7);
        // on() puts angle a at u sin a + v cos a, which is u cos g + v sin g for g = pi/2 - a
        double gap = Math.cos(Math.PI / 2 - a - tearAngle(tear));
        if (gap > 0.8) n *= Math.max(0, 1 - (gap - 0.8) / 0.12);
        return (float) Mth.clamp(n, 0, 1);
    }

    private static Vec3 on(Vec3 c, Vec3 u, Vec3 v, double a, double r) {
        double x = Math.sin(a) * r, y = Math.cos(a) * r;
        return new Vec3(c.x + u.x * x + v.x * y, c.y + u.y * x + v.y * y, c.z + u.z * x + v.z * y);
    }

    public static void reset() {
        BODY.clear();
        FIST.clear();
        RINGS.clear();
        COLLARS.clear();
        WaterWake.clear();
    }
}
