package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.client.fx.ClientFx;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;
import foundry.veil.api.client.render.VeilRenderBridge;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Flight drawn as geometry rather than particles: the air a fast flier leaves (one smoothly tapered ribbon along its
 * last second of path, alpha falling to the tail, in the source's own color; a bat's is a thin dark one; for Sorcery at
 * a surge a second, thin bright line off the leading fist), and the pressure ring Force presses into the ground or the
 * air (one band with a bright inner lip that expands and thins; the sonic burst's is torn). Ribbons are camera-facing
 * strips with soft edges (a full-alpha core between two edges that fall to nothing), a width that breathes along the
 * length, and a head that follows the drawn body between ticks. They draw on their own pipeline: alpha-blended (air, not
 * light), depth-tested but never written (so dust in front never cuts holes in them), dimmed with the world's light at
 * the flier (at night they are faint, not lamps), and faded where they pass close to the camera. A landing or a crash
 * cuts the trail: it runs out from the tail in a few ticks (a dive leaves no column standing). A flier sees its own wake
 * only from a third-person camera, starting a little behind the body.
 */
public final class FlightTrails {
    private FlightTrails() {}

    /** Points kept per trail (one a tick: a little under a second of path). */
    static final int LENGTH = 16;
    /** Drawn only within this many blocks of the camera. */
    static final double CULL = 96;
    /** One's own wake starts this far behind the body (the chase camera looks down it). */
    static final double SELF_GAP = 1.3;
    /** Points a cut trail loses from its tail every tick. */
    static final int CUT_RATE = 4;

    private static final RenderType TRAIL = RenderType.create("axthers_heros_air_shear",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 8192, false, true,
            RenderType.CompositeState.builder()
                    .setShaderState(VeilRenderBridge.shaderState(AxthersHeros.id("air_shear")))
                    .setTransparencyState(VeilRenderType.translucentTransparencyShard())
                    .setWriteMaskState(VeilRenderType.colorWriteShard())
                    .createCompositeState(false));

    private record Point(Vec3 at, int tick) {}

    private static final class Trail {
        final ArrayDeque<Point> points = new ArrayDeque<>();
        int rgb;
        float alpha, width;
        /** The world's light at the flier, 0 (dark) to 1 (daylight). */
        float light = 1f;
        /** The local player's own wake (drawn only from a third-person camera). */
        boolean self;
        /** Cut by a landing or a crash: it runs out from the tail. */
        boolean cut;
        /** Ticks of path it shows (a bat's is short), and whether it is broken by gaps (smoke from a wound). */
        int life = LENGTH;
        boolean broken;
    }

    /** {@code tear} is 0 for a clean ring, or the seed of a torn one (the sonic burst). */
    private record Ring(Vec3 at, Vec3 travel, float radius, int rgb, int life, int born, Vec3 u, Vec3 v, float light, float tear) {}

    private static final Vec3 FLAT_U = new Vec3(1, 0, 0), FLAT_V = new Vec3(0, 0, -1);
    private static final Map<Integer, Trail> BODY = new HashMap<>();
    private static final Map<Integer, Trail> FIST = new HashMap<>();
    private static final List<Ring> RINGS = new ArrayList<>();
    private record Collar(int pilot, float width, Vec3 axis, float tear, int born) {}
    private static final Map<Integer, Collar> COLLARS = new HashMap<>();
    private static int clock;

    static void condensation(int pilot, float width, Vec3 axis, float tear) {
        if (COLLARS.size() < 16 || COLLARS.containsKey(pilot))
            COLLARS.put(pilot, new Collar(pilot, width, axis, tear, clock));
    }

    /** A flat pressure ring at {@code at} (on the ground or in the air) growing to {@code radius} blocks. */
    public static void ring(Vec3 at, float radius, int rgb) {
        ring(at, radius, rgb, FLAT_U, FLAT_V);
    }

    /** A pressure ring in the plane of the unit vectors {@code u} and {@code v}. */
    public static void ring(Vec3 at, float radius, int rgb, Vec3 u, Vec3 v) {
        ring(at, radius, rgb, u, v, 0f);
    }

    /**
     * A ring in the plane of {@code u} and {@code v}, torn when {@code tear} is not 0: uneven along its length, with one
     * clean gap at the angle {@link #tearAngle} gives for that seed (where the flier broke out of it).
     */
    public static void ring(Vec3 at, float radius, int rgb, Vec3 u, Vec3 v, float tear) {
        ring(at, radius, rgb, u, v, tear, 14, 0);
    }

    static void ring(Vec3 at, float radius, int rgb, Vec3 u, Vec3 v, float tear, int life, int delay) {
        movingRing(at, Vec3.ZERO, radius, rgb, u, v, tear, life, delay);
    }

    static void movingRing(Vec3 at, Vec3 travel, float radius, int rgb, Vec3 u, Vec3 v, float tear, int life, int delay) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || RINGS.size() >= 48) return;
        RINGS.add(new Ring(at, travel, radius, rgb, life, clock + delay, u, v, lightAt(level, at), tear));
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

    /** The world's light at a point, 0 to 1 (sky light with the time of day, and block light). */
    private static float lightAt(ClientLevel level, Vec3 at) {
        return Mth.clamp(level.getMaxLocalRawBrightness(BlockPos.containing(at)) / 15f, 0f, 1f);
    }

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
            // one's own wake is laid too; it is drawn only from a third-person camera (see submit)
            boolean fast = pose.active() && pose.speed01() > 0.45f && !p.isInvisible()
                    && pose.mode() != FlightView.Mode.FALL && pose.mode() != FlightView.Mode.LANDING;
            if (pose.active() && FlightManager.data(p).airborne && !p.isInvisible()
                    && mc.player != null && mc.player.distanceToSqr(p) < 64 * 64) WaterWake.skim(level, p, clock);
            Vec3 center = p.position().add(0, p.getBbHeight() * 0.45, 0);
            float light = lightAt(level, center);
            record(BODY, p.getId(), fast, center, src, pose, false, light);
            Trail own = BODY.get(p.getId());
            if (own != null) own.self = p == mc.player;
            // Sorcery's surge: the shear line off the leading fist, ahead of the head on the line of flight
            Vec3 dir = new Vec3(p.getX() - p.xo, p.getY() - p.yo, p.getZ() - p.zo);
            boolean shear = fast && FlightService.HERO.equals(src) && dir.lengthSqr() > 0.25
                    && (pose.mode() == FlightView.Mode.SURGE || pose.mode() == FlightView.Mode.DIVE);
            record(FIST, p.getId(), shear, shear ? center.add(dir.normalize().scale(1.1)) : center, src, pose, true, light);
            Trail fist = FIST.get(p.getId());
            if (fist != null) fist.self = p == mc.player;
        }
        BODY.keySet().removeIf(id -> level.getEntity(id) == null);
        FIST.keySet().removeIf(id -> level.getEntity(id) == null);
    }

    private static void record(Map<Integer, Trail> map, int id, boolean on, Vec3 at, ResourceLocation src, FlightView.Pose pose, boolean fist,
                               float light) {
        Trail t = map.get(id);
        if (t != null && t.cut) {
            // cut by a landing or a crash: it runs out from the tail in a few ticks; a flier still fast starts a new one
            for (int i = 0; i < CUT_RATE && !t.points.isEmpty(); i++) t.points.removeLast();
            t.alpha *= 0.55f;
            if (t.points.size() < 2 || on) map.remove(id);
            if (!on) return;
            t = null;
        }
        if (on) {
            if (t == null) map.put(id, t = new Trail());
            t.points.addFirst(new Point(at, clock));
            while (t.points.size() > LENGTH) t.points.removeLast();
            t.light = light;
            float fade = Mth.clamp((pose.speed01() - 0.45f) / 0.4f, 0f, 1f);
            // widths count the soft edges: the full-alpha core is half of it
            if (fist) {
                t.rgb = 0xE6E8EE;
                t.alpha = 0.6f * fade;
                t.width = 0.16f;
            } else {
                boolean bat = FlightService.BAT.equals(src);
                t.rgb = colorOf(src);
                t.alpha = alphaOf(src) * fade;
                t.width = FlightService.LICH.equals(src) ? 0.74f : bat ? 0.36f : 0.56f;
                t.life = bat ? 5 : LENGTH;
                t.broken = bat;
            }
        } else if (t != null) {
            // the trail runs out quickly behind a flier that slowed or landed (no column left standing)
            Iterator<Point> it = t.points.descendingIterator();
            while (it.hasNext()) {
                if (clock - it.next().tick() >= LENGTH / 2) it.remove();
                else break;
            }
            t.alpha *= 0.8f;
            if (t.points.size() < 2) map.remove(id);
        }
    }

    private static int colorOf(ResourceLocation src) {
        if (FlightService.HERO.equals(src)) return 0xC8CCD4;
        if (FlightService.LICH.equals(src)) return 0x8FA890;
        if (FlightService.ASTRAL.equals(src)) return 0xB8D8E8;
        // a bat's wake is near-black smoke with a breath of blood (any red at partial alpha over a blue sky mixes to
        // mauve; the crimson is in the wisps that peel off it), never a pink contrail
        if (FlightService.BAT.equals(src)) return 0x22080C;
        return 0xDDE3EA;
    }

    private static float alphaOf(ResourceLocation src) {
        if (FlightService.HERO.equals(src)) return 0.34f;
        if (FlightService.ASTRAL.equals(src)) return 0.34f;
        if (FlightService.LICH.equals(src)) return 0.28f;
        if (FlightService.BAT.equals(src)) return 0.7f;
        return 0.24f;
    }

    /** Air takes the world's light: darker and fainter at night, never brighter than what is around it. */
    private static int lit(int rgb, float light) {
        float k = 0.3f + 0.7f * light;
        int r = Math.round(((rgb >> 16) & 255) * k), g = Math.round(((rgb >> 8) & 255) * k), b = Math.round((rgb & 255) * k);
        return (r << 16) | (g << 8) | b;
    }

    private static int argb(int rgb, float alpha) {
        return (Mth.clamp(Math.round(alpha * 255), 0, 255) << 24) | (rgb & 0xFFFFFF);
    }

    public static void submit(RenderLevelStageEvent event) {
        if (BODY.isEmpty() && FIST.isEmpty() && RINGS.isEmpty() && COLLARS.isEmpty() && !WaterWake.visible()) return;
        float density = ClientFx.particleDensity();
        if (density <= 0f) return;
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Vec3 cam = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        PoseStack pose = event.getPoseStack();
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(TRAIL);
        // one's own wake only from a third-person camera (in first person it would run under the view like a beam)
        boolean firstPerson = Minecraft.getInstance().options.getCameraType().isFirstPerson();
        for (Trail t : BODY.values()) if (!t.self || !firstPerson) ribbon(out, pose, t, cam, partial, density);
        for (Trail t : FIST.values()) if (!t.self || !firstPerson) ribbon(out, pose, t, cam, partial, density);
        for (Collar collar : COLLARS.values()) {
            var pilot = Minecraft.getInstance().level.getEntity(collar.pilot());
            if (pilot instanceof Player p && !p.isInvisible() && !(firstPerson && p == Minecraft.getInstance().player))
                collar(out, pose.last(), p, collar, cam, partial, density);
        }
        for (Ring r : RINGS) ring(out, pose, r, cam, partial, density);
        WaterWake.render(out, pose.last(), cam, clock, partial, density);
        buffers.endBatch(TRAIL);
    }

    /**
     * A strip through the trail's points (newest first) whose head follows the drawn body between ticks, its width and
     * alpha falling smoothly toward the tail (each segment carries its own width at both ends), its width breathing along
     * the length, and faded where it passes close to the camera. One's own starts {@link #SELF_GAP} behind the body.
     */
    private static void ribbon(VertexConsumer out, PoseStack pose, Trail t, Vec3 cam, float partial, float density) {
        if (t.points.size() < 2 || t.alpha <= 0.004f) return;
        List<Point> pts = new ArrayList<>(t.points);
        if (pts.get(0).at().distanceToSqr(cam) > CULL * CULL) return;
        int n = pts.size();
        Vec3[] at = new Vec3[n];
        float[] age = new float[n], wob = new float[n];
        for (int i = 0; i < n; i++) {
            at[i] = pts.get(i).at().subtract(cam);
            age[i] = clock - pts.get(i).tick() + partial;
            wob[i] = TrailShape.wobble(pts.get(i).tick());
        }
        // the head: between the last two recorded points, where the body is drawn this frame (only while the trail is
        // still being laid; a dying trail stays where it was left)
        boolean live = pts.get(0).tick() == clock && !t.cut;
        if (live) {
            at[0] = at[1].add(at[0].subtract(at[1]).scale(partial));
            age[0] = 0f;
        }
        int first = 0;
        if (t.self) {
            // one's own wake starts a little behind the body, cut exactly at that distance along the path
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
            if (first >= n - 1) return;
        }
        float base = t.alpha * Math.min(1f, density) * (0.45f + 0.55f * t.light);
        int rgb = lit(t.rgb, t.light);
        boolean soft = live || t.self;
        int start = first;
        var pp = pose.last();
        var buf = out;
        {
            for (int i = start; i < n - 1; i++) {
                float k0 = Mth.clamp(1f - age[i] / t.life, 0f, 1f), k1 = Mth.clamp(1f - age[i + 1] / t.life, 0f, 1f);
                if (k1 <= 0f && k0 <= 0f) break;
                // a soft start at the head (no hard edge), then the taper toward the tail
                float lead0 = i == start && soft ? 0.25f : 1f;
                // a broken trail leaves out whole segments (clean gaps, not pinches) and its width and alpha tear along it
                // like smoke, strongly enough to show over its five points
                int t0 = pts.get(i).tick(), t1 = pts.get(i + 1).tick();
                if (t.broken && TrailShape.gap(t0)) continue;
                float w0 = t.broken ? k0 * TrailShape.tornWidth(t0) : k0;
                float w1 = t.broken ? k1 * TrailShape.tornWidth(t1) : k1;
                float a0 = t.broken ? TrailShape.tornAlpha(t0) : 1f, a1 = t.broken ? TrailShape.tornAlpha(t1) : 1f;
                strip(buf, pp, at[i], at[i + 1], t.width * w0 * wob[i], t.width * w1 * wob[i + 1], rgb,
                        base * k0 * k0 * lead0 * near(at[i]) * a0, base * k1 * k1 * near(at[i + 1]) * a1);
            }
        }
    }

    /** Air close to the camera fades out (a wake running past or under the view is never a sheet across it). */
    static float near(Vec3 relative) {
        float x = Mth.clamp(((float) relative.length() - 1.2f) / 2.3f, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    /**
     * A camera-facing strip from {@code a} (width {@code wa}) to {@code b} (width {@code wb}), drawn from both sides:
     * a core of half the width at the given alpha, and on each side an edge falling to nothing.
     */
    private static void strip(VertexConsumer buf, PoseStack.Pose pose, Vec3 a, Vec3 b, float wa, float wb, int rgb, float aa, float ab) {
        Vec3 d = b.subtract(a);
        Vec3 side = d.cross(a.add(b).scale(0.5));
        if (side.lengthSqr() < 1e-10) side = d.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < 1e-10) side = new Vec3(1, 0, 0);
        side = side.normalize();
        Vec3 ia = side.scale(wa * 0.25), oa = side.scale(wa * 0.5), ib = side.scale(wb * 0.25), ob = side.scale(wb * 0.5);
        int ca = argb(rgb, aa), cb = argb(rgb, ab), zero = argb(rgb, 0f);
        quad(buf, pose, a.subtract(ia), a.add(ia), b.add(ib), b.subtract(ib), ca, ca, cb, cb);
        quad(buf, pose, a.add(ia), a.add(oa), b.add(ob), b.add(ib), ca, zero, zero, cb);
        quad(buf, pose, a.subtract(oa), a.subtract(ia), b.subtract(ib), b.subtract(ob), zero, ca, cb, zero);
    }

    /** A quad seen from both sides. */
    static void quad(VertexConsumer buf, PoseStack.Pose pose, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, int c0, int c1, int c2, int c3) {
        vertex(buf, pose, p0, c0);
        vertex(buf, pose, p1, c1);
        vertex(buf, pose, p2, c2);
        vertex(buf, pose, p3, c3);
        vertex(buf, pose, p3, c3);
        vertex(buf, pose, p2, c2);
        vertex(buf, pose, p1, c1);
        vertex(buf, pose, p0, c0);
    }

    private static void vertex(VertexConsumer buf, PoseStack.Pose pose, Vec3 p, int c) {
        buf.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(c);
    }

    /** The attached condensation opens toward the shockwave. */
    private static void collar(VertexConsumer out, PoseStack.Pose pose, Player pilot, Collar collar, Vec3 cam,
                               float partial, float density) {
        float t = Mth.clamp((clock - collar.born() + partial) / 15f, 0, 1);
        Vec3 center = pilot.getPosition(partial).add(0, pilot.getBbHeight() * 0.5, 0).subtract(cam);
        if (center.lengthSqr() > CULL * CULL) return;
        Vec3 dir = collar.axis();
        Vec3 u = dir.cross(Math.abs(dir.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize();
        Vec3 v = dir.cross(u);
        float bloom = (float)Math.sin(Math.PI * t);
        float width = 0.42f + collar.width() * (0.5f + 0.5f * bloom);
        float depth = width * (0.7f + t * 0.65f);
        Vec3 shoulder = center.add(dir.scale(0.42)), lip = shoulder.add(dir.scale(depth));
        Vec3 hem = lip.add(dir.scale(depth * 0.25));
        int rgb = lit(0xCFD9DF, lightAt((ClientLevel)pilot.level(), pilot.position()));
        int clear = argb(rgb, 0);
        for (int i = 0; i < 32; i++) {
            double a = Math.PI * i / 16, b = Math.PI * (i + 1) / 16;
            int ca = argb(rgb, bloom * density * 0.67f * torn(collar.tear(), a));
            int cb = argb(rgb, bloom * density * 0.67f * torn(collar.tear(), b));
            Vec3 edgeA = on(lip, u, v, a, width), edgeB = on(lip, u, v, b, width);
            quad(out, pose, on(shoulder,u,v,a,0.34), on(shoulder,u,v,b,0.34), edgeB, edgeA, clear, clear, cb, ca);
            quad(out, pose, edgeA, edgeB, on(hem,u,v,b,width*1.08), on(hem,u,v,a,width*1.08), ca, cb, clear, clear);
        }
    }

    /** A pressure ring: a soft band with a bright inner lip, expanding (ease out) and thinning as it fades. */
    private static void ring(VertexConsumer out, PoseStack pose, Ring r, Vec3 cam, float partial, float density) {
        if (clock < r.born() || r.at().distanceToSqr(cam) > CULL * CULL) return;
        float t = Mth.clamp((clock - r.born() + partial) / r.life(), 0f, 1f);
        float grow = 1f - (1f - t) * (1f - t) * (1f - t);
        float rad = r.radius() * (0.2f + 0.8f * grow);
        float left = (1f - t) * Math.min(1f, density) * (0.45f + 0.55f * r.light());
        float band = Mth.lerp(t, 0.22f, 0.08f);
        double advance = 1 - Math.pow(0.78, t * r.life());
        Vec3 c = r.at().add(r.travel().scale(advance)).subtract(cam);
        Vec3 u = r.u(), v = r.v();
        int soft = lit(r.rgb(), r.light()), lip = lit(lighten(r.rgb(), 0.4f), r.light());
        float tear = r.tear();
        var pp = pose.last();
        var buf = out;
        boolean shock = tear != 0;
        band(buf, pp, c, u, v, rad * (1f - band), rad, soft, (shock ? 0.68f : 0.34f) * left, tear);
        band(buf, pp, c, u, v, rad * (1f - band - 0.06f), rad * (1f - band), lip,
                (shock ? 1.0f : 0.8f) * left, tear);
        if (shock) {
            band(buf, pp, c, u, v, rad * (1f - band - 0.17f), rad * (1f - band - 0.105f),
                    soft, 0.26f * left, tear + 0.7f);
        }
    }

    /**
     * A flat ring band from {@code rIn} to {@code rOut} in the plane of {@code u} and {@code v}, seen from both sides; a
     * torn one ({@code tear} not 0) is uneven along its length with one clean gap.
     */
    private static void band(VertexConsumer buf, PoseStack.Pose pose, Vec3 c, Vec3 u, Vec3 v, float rIn, float rOut, int rgb,
                             float alpha, float tear) {
        if (alpha * 255 < 2) return;
        int seg = 48;
        for (int i = 0; i < seg; i++) {
            double a0 = i * Math.PI * 2 / seg, a1 = (i + 1) * Math.PI * 2 / seg;
            // Fine ripples bend the detached sheet. Leave patches open and fade the rim as it passes the camera.
            double w0 = tear == 0 ? 1 : 1 + 0.025 * Math.sin(3 * a0 + tear) + 0.012 * Math.cos(7 * a0 - tear);
            double w1 = tear == 0 ? 1 : 1 + 0.025 * Math.sin(3 * a1 + tear) + 0.012 * Math.cos(7 * a1 - tear);
            Vec3 i0 = on(c, u, v, a0, rIn * w0), o0 = on(c, u, v, a0, rOut * w0);
            Vec3 i1 = on(c, u, v, a1, rIn * w1), o1 = on(c, u, v, a1, rOut * w1);
            float a = alpha * torn(tear, a0) * (tear == 0 ? 1 : near(i0));
            float b = alpha * torn(tear, a1) * (tear == 0 ? 1 : near(i1));
            if (a + b < 0.005f) continue;
            float edge = tear == 0 ? 1f : 0.14f;
            quad(buf, pose, i0, o0, o1, i1, argb(rgb, a), argb(rgb, a * edge), argb(rgb, b * edge), argb(rgb, b));
        }
    }

    /**
     * How much of a torn ring is left at angle {@code a} (the angle {@link #on} takes): uneven, with one clean gap at
     * {@link #tearAngle}.
     */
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

    private static int lighten(int rgb, float f) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        return (Math.round(r + (255 - r) * f) << 16) | (Math.round(g + (255 - g) * f) << 8) | Math.round(b + (255 - b) * f);
    }

    public static void reset() {
        BODY.clear();
        FIST.clear();
        RINGS.clear();
        WaterWake.clear();
        COLLARS.clear();
    }
}
