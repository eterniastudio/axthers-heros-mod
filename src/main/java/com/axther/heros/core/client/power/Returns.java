package com.axther.heros.core.client.power;

import com.axther.heros.core.power.PowerPayloads;
import com.mojang.math.Transformation;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Rewind, seen: every block it puts back flies home. A torn-out block falls back in from where the blast threw it
 * (beyond its spot, high up, spinning, and slowing to settle exactly into place); a chunk that came down elsewhere
 * lifts off where it lay and arcs home; a burnt block re-forms out of golden embers. Each is a block display only this
 * client sees, gone the moment the server's real block lands under it.
 */
public final class Returns {
    private Returns() {}

    /** The most flying at once (the rest just appear when they land), and how far from the camera they are drawn. */
    private static final int LIMIT = 1800;
    private static final double REACH = 224;
    private static final int GOLD = 0xFFC94A;
    private static final DustParticleOptions DUST = new DustParticleOptions(new Vector3f(1f, 0.82f, 0.36f), 1.1f);
    private static final DustParticleOptions EMBER = new DustParticleOptions(new Vector3f(1f, 0.55f, 0.2f), 0.8f);
    private static int nextId = -0x700000;

    private static final class Ghost {
        final BlockDisplay display;
        final BlockPos pos;
        final BlockState state;
        final Vec3 start, end;
        final int ticks;
        final boolean landed, ember, trail;
        final Vector3f axis;
        final float spin, size0, arc;
        int age;

        Ghost(BlockDisplay display, BlockPos pos, BlockState state, Vec3 start, Vec3 end, int ticks, boolean landed, boolean ember,
              boolean trail, Vector3f axis, float spin, float size0, float arc, int age) {
            this.display = display;
            this.pos = pos;
            this.state = state;
            this.start = start;
            this.end = end;
            this.ticks = ticks;
            this.landed = landed;
            this.ember = ember;
            this.trail = trail;
            this.axis = axis;
            this.spin = spin;
            this.size0 = size0;
            this.arc = arc;
            this.age = age;
        }
    }

    private static final List<Ghost> GHOSTS = new ArrayList<>();

    /** Damage too far off for a flying block: a pinprick of gold answers where it is put back. */
    private record Prick(Vec3 at, long when) {}
    private static final List<Prick> PRICKS = new ArrayList<>();
    private static final int PRICK_LIMIT = 600;

    static boolean hasMarks() {
        return !PRICKS.isEmpty();
    }

    /** The far pinpricks: thin gold sparks standing up where Rewind's work lands out of sight of the flights. */
    static void marks(long now, float pt) {
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        for (Prick p : PRICKS) {
            float age = now - p.when() + pt;
            float k = 1 - Math.min(1, age / 30f);
            if (k <= 0) continue;
            double d = cam.distanceTo(p.at());
            float w = (float) Math.max(0.15, d * 0.004);
            WorldMarks.line(true, p.at(), p.at().add(0, 1.5 + d * 0.01, 0), w, WorldMarks.argb(0.9f * k, 0xFFE8A0), WorldMarks.argb(0, GOLD));
        }
    }
    private static ClientLevel owner;
    private static int most, landedThisTick;

    public static void onReturns(PowerPayloads.Returns msg) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        if (owner != level) clear();
        owner = level;
        Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
        RandomSource r = level.random;
        int late = (int) Math.max(0, level.getGameTime() - msg.start());
        for (int i = 0; i < msg.pos().length && GHOSTS.size() < LIMIT; i++) {
            BlockPos pos = BlockPos.of(msg.pos()[i]);
            Vec3 end = Vec3.atCenterOf(pos);
            if (end.distanceToSqr(eye) > REACH * REACH) {
                if (PRICKS.size() < PRICK_LIMIT && (i & 3) == 0) PRICKS.add(new Prick(end, level.getGameTime()));
                continue;
            }
            BlockState state = Block.stateById(msg.state()[i]);
            if (state.isAir()) continue;
            int ticks = Math.max(4, msg.ticks()[i] & 63);
            if (late >= ticks) continue;
            boolean landed = (msg.ticks()[i] & PowerPayloads.Returns.LANDED) != 0;
            long fromKey = msg.from()[i];
            boolean ember = fromKey == PowerPayloads.Returns.NOWHERE;
            Vec3 start;
            float size0, arc;
            if (landed) {
                // lifts off exactly where it lay
                start = Vec3.atCenterOf(BlockPos.of(fromKey));
                size0 = 1f;
                arc = 1.5f + (float) start.distanceTo(end) * 0.18f;
            } else if (ember) {
                // re-forms out of embers just above its spot
                start = end.add((r.nextDouble() - 0.5) * 2.2, 1.2 + r.nextDouble() * 1.6, (r.nextDouble() - 0.5) * 2.2);
                size0 = 0.08f;
                arc = 0.3f;
            } else {
                // thrown out by the blast, it falls back in from beyond its spot and above it
                Vec3 from = Vec3.atCenterOf(BlockPos.of(fromKey));
                Vec3 out = end.subtract(from).multiply(1, 0, 1);
                double h = out.length();
                out = h < 0.5 ? new Vec3(r.nextDouble() - 0.5, 0, r.nextDouble() - 0.5).normalize() : out.scale(1 / h);
                double reach = 3 + Math.min(h * 0.4, 16) + r.nextDouble() * 3;
                double rise = 4 + Math.min(h * 0.3, 12) + r.nextDouble() * 5;
                start = end.add(out.scale(reach)).add(0, rise, 0);
                size0 = 0.55f + r.nextFloat() * 0.2f;
                arc = 1.5f;
            }
            BlockDisplay display = new BlockDisplay(EntityType.BLOCK_DISPLAY, level);
            while (level.getEntity(nextId) != null) nextId--;
            display.setId(nextId--);
            display.setBlockState(state);
            display.setNoGravity(true);
            display.setPos(start);
            display.setOldPosAndRot();
            display.setTransformationInterpolationDuration(1);
            display.setTransformation(transform(size0, new Quaternionf()));
            boolean glow = GHOSTS.size() % 3 == 0;
            if (glow) {
                display.setGlowingTag(true);
                display.setGlowColorOverride(GOLD);
            }
            display.setBrightnessOverride(new Brightness(15, 15));
            level.addEntity(display);
            Vector3f axis = new Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f).normalize();
            float spin = (r.nextFloat() < 0.5f ? -1 : 1) * (2.5f + r.nextFloat() * 4f) * (landed ? 0.5f : 1f);
            GHOSTS.add(new Ghost(display, pos, state, start, end, ticks, landed, ember, i % 4 == 0, axis, spin, size0, arc, late));
        }
        most = Math.max(most, GHOSTS.size());
    }

    private static Transformation transform(float size, Quaternionf rotation) {
        Vector3f offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    static void tick(ClientLevel level) {
        if (owner != level) {
            if (!GHOSTS.isEmpty()) clear();
            return;
        }
        landedThisTick = 0;
        long now = level.getGameTime();
        PRICKS.removeIf(p -> now - p.when() > 30);
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        GHOSTS.removeIf(g -> {
            BlockDisplay d = g.display;
            g.age++;
            if (d.isRemoved()) return true;
            float t = Math.min(1f, g.age / (float) g.ticks);
            if (g.age > g.ticks) {
                // home: it waits, still, until the server's block is there under it
                boolean real = level.getBlockState(g.pos).is(g.state.getBlock());
                if (real || g.age > g.ticks + 12) {
                    d.discard();
                    return true;
                }
            }
            // fast at first, settling softly into place: a rewound fall
            float e = 1 - (1 - t) * (1 - t) * (1 - t);
            Vec3 p = g.start.lerp(g.end, e).add(0, g.arc * Mth.sin((float) Math.PI * e) * (1 - e * 0.5f), 0);
            float size = Mth.lerp(e, g.size0, 1f);
            float angle = g.spin * (1 - e) * (1 - e);
            d.setPos(p);
            d.setTransformationInterpolationDelay(0);
            d.setTransformation(transform(size, new Quaternionf().fromAxisAngleRad(g.axis.x, g.axis.y, g.axis.z, angle)));
            if (t > 0.8f && d.isCurrentlyGlowing()) d.setGlowingTag(false);
            if (t > 0.9f) d.setBrightnessOverride(null);
            if (g.age <= g.ticks) {
                if (g.ember) {
                    // embers drawn in from round the spot
                    if (g.age % 2 == 0) {
                        Vec3 q = g.end.add((level.random.nextDouble() - 0.5) * 3, (level.random.nextDouble() - 0.2) * 2.5, (level.random.nextDouble() - 0.5) * 3);
                        level.addParticle(EMBER, q.x, q.y, q.z, 0, 0, 0);
                        level.addParticle(ParticleTypes.SMALL_FLAME, q.x, q.y, q.z, (p.x - q.x) * 0.15, (p.y - q.y) * 0.15, (p.z - q.z) * 0.15);
                    }
                } else if (g.trail && g.age % 2 == 0 && t < 0.9f) {
                    level.addParticle(DUST, p.x, p.y, p.z, 0, 0, 0);
                }
                if (g.age == g.ticks) settle(level, g, camera);
            }
            return false;
        });
    }

    /** It clicks into place: a puff of gold and (for a few each tick, the nearest) the block's own placing sound. */
    private static void settle(ClientLevel level, Ghost g, Camera camera) {
        RandomSource r = level.random;
        for (int i = 0; i < 3; i++) {
            level.addParticle(DUST, g.end.x + (r.nextDouble() - 0.5) * 1.1, g.end.y + (r.nextDouble() - 0.5) * 1.1, g.end.z + (r.nextDouble() - 0.5) * 1.1, 0, 0, 0);
        }
        if (landedThisTick < 4 && g.end.distanceToSqr(camera.getPosition()) < 48 * 48) {
            landedThisTick++;
            var sound = g.state.getSoundType();
            level.playLocalSound(g.end.x, g.end.y, g.end.z, sound.getPlaceSound(), SoundSource.BLOCKS, 0.45f, 1.1f + r.nextFloat() * 0.4f, false);
        }
    }

    /** Blocks flying home now, and the most at once (for the test harness). */
    static int count() {
        return GHOSTS.size();
    }

    static int most() {
        return most;
    }

    static void clear() {
        for (Ghost g : GHOSTS) g.display.discard();
        GHOSTS.clear();
        PRICKS.clear();
        owner = null;
    }
}
