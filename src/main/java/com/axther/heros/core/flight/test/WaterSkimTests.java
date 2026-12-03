package com.axther.heros.core.flight.test;

import com.axther.heros.api.service.FlightService;
import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.WaterSkim;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * The water rule: powered fliers skim exposed water at every speed and approach angle short of a deliberate dive, the
 * skim never costs speed or bounces, never pulls or lifts a flier that is clear of it, and the dive gate opens only on a
 * held, near-vertical look that is not a reverse or a trick. The server refuses a move into the water without the gate.
 */
public final class WaterSkimTests {
    private WaterSkimTests() {}

    /** The compact flight hitbox (see PlayerFlightHitboxMixin). */
    private static final double WIDTH = 0.6, HEIGHT = 15.0 / 16;
    private static final int POOL_Y = 10, POOL = 14;
    private static final double CLEARANCE = 0.15;

    public static void register() {
        HeroGameTests.register("core/water_skim_holds_every_approach", 20, WaterSkimTests::holdsEveryApproach);
        HeroGameTests.register("core/water_skim_never_pulls_or_lifts", 20, WaterSkimTests::neverPullsOrLifts);
        HeroGameTests.register("core/water_skim_reads_real_surfaces", 20, WaterSkimTests::realSurfaces);
        HeroGameTests.register("core/water_dive_gate", 20, WaterSkimTests::diveGate);
        HeroGameTests.register("core/water_dive_enters_cleanly", 20, WaterSkimTests::diveEnters);
        HeroGameTests.register("core/water_server_refuses_accidental_entry", 60, WaterSkimTests::serverRefuses);
        HeroGameTests.register("core/water_breach_waits_for_the_client", 40, WaterSkimTests::breachWaits);
        HeroGameTests.register("core/landing_impact_follows_the_ground_hit", 20, WaterSkimTests::landingImpact);
    }

    /** A pool of still water with a floor under it; returns its surface (a source's top sits 8/9 up its block). */
    private static double pool(GameTestHelper h) {
        for (int x = 0; x < POOL; x++) {
            for (int z = 0; z < POOL; z++) {
                h.setBlock(new BlockPos(x, POOL_Y - 2, z), Blocks.STONE);
                h.setBlock(new BlockPos(x, POOL_Y - 1, z), Blocks.WATER);
                h.setBlock(new BlockPos(x, POOL_Y, z), Blocks.WATER);
            }
        }
        return h.absoluteVec(new Vec3(0, POOL_Y + 8.0 / 9.0, 0)).y;
    }

    private static AABB box(GameTestHelper h, double x, double bottom, double z) {
        Vec3 c = h.absoluteVec(new Vec3(x, 0, z));
        return new AABB(c.x - WIDTH / 2, bottom, c.z - WIDTH / 2, c.x + WIDTH / 2, bottom + HEIGHT, c.z + WIDTH / 2);
    }

    private static Vec3 heading(double speed, double degreesDown) {
        double a = Math.toRadians(degreesDown);
        return new Vec3(Math.cos(a) * speed, -Math.sin(a) * speed, 0);
    }

    /** Hover, cruise, sprint and boost speeds at shallow, steep and near-threshold angles all stay on the surface. */
    private static void holdsEveryApproach(GameTestHelper h) {
        double surface = pool(h);
        ServerLevel level = h.getLevel();
        double[] speeds = {0.3, 0.55, 2.0, 4.8};
        double[] angles = {5, 30, 60, 80, 84.5};
        for (double speed : speeds) {
            for (double angle : angles) {
                Vec3 want = heading(speed, angle);
                AABB b = box(h, 1.5, surface + 4, 7);
                int flips = 0;
                double lastVy = -1;
                for (int tick = 0; tick < 60; tick++) {
                    WaterSkim.Result r = WaterSkim.constrain(level, b, want, false, CLEARANCE);
                    Vec3 v = r.velocity();
                    h.assertTrue(Math.abs(v.length() - want.length()) < 1e-6 || v.horizontalDistance() < 0.06,
                            "the skim keeps the speed: " + speed + " at " + angle + " deg became " + v.length());
                    h.assertTrue(v.y <= 0.121, "the skim never launches a flier, got vy " + v.y);
                    if (Math.signum(v.y) != Math.signum(lastVy) && Math.abs(v.y) > 1e-3) flips++;
                    lastVy = v.y;
                    b = b.move(v);
                    // keep the flier over the pool: it is uniform, so wrapping costs nothing
                    double rel = b.minX - h.absoluteVec(Vec3.ZERO).x;
                    if (rel > POOL - 3) b = b.move(-(POOL - 6), 0, 0);
                    h.assertTrue(b.minY >= surface + CLEARANCE - 0.03,
                            "a " + speed + " b/t pass at " + angle + " deg stays out of the water (gap " + (b.minY - surface) + ")");
                }
                h.assertTrue(flips <= 1, "no bouncing along the surface: " + flips + " direction changes at " + speed + "/" + angle);
                boolean reaches = -want.y * 40 > 5;
                h.assertTrue(!reaches || Math.abs(b.minY - (surface + CLEARANCE)) < 0.05,
                        "it settles at the skim height, gap " + (b.minY - surface) + " at " + speed + "/" + angle);
            }
        }
        h.succeed();
    }

    /** Clear of the water the skim does nothing: no attraction from above, no lift on a climb, no snap while level. */
    private static void neverPullsOrLifts(GameTestHelper h) {
        double surface = pool(h);
        ServerLevel level = h.getLevel();
        Vec3[] moves = {new Vec3(1.2, 0, 0), new Vec3(0.5, 0.4, 0), new Vec3(0.2, -0.3, 0)};
        for (Vec3 v : moves) {
            AABB high = box(h, 3.5, surface + 6, 7);
            WaterSkim.Result r = WaterSkim.constrain(level, high, v, false, CLEARANCE);
            h.assertTrue(r.velocity().equals(v), "six blocks up, " + v + " is left alone, got " + r.velocity());
        }
        AABB level0 = box(h, 3.5, surface + 0.8, 7);
        Vec3 flat = new Vec3(2, 0, 0);
        h.assertTrue(WaterSkim.constrain(level, level0, flat, false, CLEARANCE).velocity().equals(flat),
                "level flight just above the water is not pulled down or pushed up");
        Vec3 climb = new Vec3(1, 0.6, 0);
        AABB low = box(h, 3.5, surface + CLEARANCE, 7);
        h.assertTrue(WaterSkim.constrain(level, low, climb, false, CLEARANCE).velocity().equals(climb),
                "climbing off the surface is never held down");
        h.succeed();
    }

    /** Flowing water is a surface at its own height, a waterfall is not, and water under a solid block is collision's. */
    private static void realSurfaces(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        for (int x = 0; x < 6; x++) h.setBlock(new BlockPos(x, POOL_Y - 1, 0), Blocks.STONE);
        // flowing water one level down from a source: lower than a full block
        h.setBlock(new BlockPos(1, POOL_Y, 0), Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 3));
        double flowing = WaterSkim.surfaceAlong(level, box(h, 1.5, h.absoluteVec(new Vec3(0, POOL_Y + 1.5, 0)).y, 0.5), Vec3.ZERO);
        double top = h.absoluteVec(new Vec3(0, POOL_Y + 1, 0)).y;
        h.assertTrue(!Double.isNaN(flowing) && flowing < top - 0.05 && flowing > top - 1,
                "flowing water reads at its own lower height, got " + (flowing - top));
        // a waterfall: falling water is never a floor
        h.setBlock(new BlockPos(3, POOL_Y, 0), Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 8));
        double fall = WaterSkim.surfaceAlong(level, box(h, 3.5, top + 0.5, 0.5), Vec3.ZERO);
        h.assertTrue(Double.isNaN(fall), "a waterfall is not a surface, got " + fall);
        // lava is not water
        h.setBlock(new BlockPos(5, POOL_Y, 0), Blocks.LAVA);
        double lava = WaterSkim.surfaceAlong(level, box(h, 5.5, top + 0.5, 0.5), Vec3.ZERO);
        h.assertTrue(Double.isNaN(lava), "lava is not skimmed, got " + lava);
        h.succeed();
    }

    /** The gate opens on a held near-vertical look and nothing else; it closes with hysteresis. */
    private static void diveGate(GameTestHelper h) {
        WaterSkim.Gate gate = new WaterSkim.Gate();
        h.assertTrue(!gate.update(0, 89, false, false), "one tick of looking down is a flick, not a dive");
        h.assertTrue(gate.update(0, 89, false, false), "held, it opens");
        h.assertTrue(gate.update(0, 82, false, false), "easing off a little keeps it open (exit at 80)");
        h.assertTrue(!gate.update(0, 75, false, false), "looking up past the exit angle closes it");
        gate.reset();
        for (int i = 0; i < 5; i++) h.assertTrue(!gate.update(0, 84, false, false), "84 degrees is short of the 85 gate");
        for (int i = 0; i < 5; i++) h.assertTrue(!gate.update(0, 90, true, false), "reversing (S) while looking down never dives");
        for (int i = 0; i < 5; i++) h.assertTrue(!gate.update(0, 90, false, true), "a flip passing through straight down never dives");
        // the same world look written past the pole (a loop) counts the same
        gate.reset();
        gate.update(180, 92, false, false);
        h.assertTrue(gate.update(180, 92, false, false), "an unfolded look past the pole is still measured from world down");
        gate.reset();
        gate.update(0, -89, false, false);
        h.assertTrue(!gate.update(0, -89, false, false), "looking straight up never opens it");
        h.succeed();
    }

    /** With the gate open the water lets the flier in, and once under the skim lets go for good. */
    private static void diveEnters(GameTestHelper h) {
        double surface = pool(h);
        ServerLevel level = h.getLevel();
        Vec3 down = new Vec3(0, -1.5, 0);
        AABB b = box(h, 7, surface + 1, 7);
        WaterSkim.Result open = WaterSkim.constrain(level, b, down, true, CLEARANCE);
        h.assertTrue(open.velocity().equals(down), "an open dive goes straight in");
        AABB under = box(h, 7, surface - 0.9, 7);
        WaterSkim.Result submerged = WaterSkim.constrain(level, under, new Vec3(1, -0.2, 0), false, CLEARANCE);
        h.assertTrue(submerged.velocity().equals(new Vec3(1, -0.2, 0)), "a submerged flier is never snapped back up");
        h.succeed();
    }

    /** A move from dry air into the water without the gate is put back; the same move through an open gate is not. */
    private static void serverRefuses(GameTestHelper h) {
        double surface = pool(h);
        FlightManager m = FlightManager.INSTANCE;

        ServerPlayer diver = airborneHero(h, new Vec3(4, POOL_Y + 2, 4), 89);
        Vec3 from = diver.position();
        diver.setPos(from.x, surface - 0.7, from.z);
        m.tick(diver);
        FlightManager.Track dt = m.track(diver);
        h.assertTrue(dt != null && dt.waterPutBacks() == 0 && diver.getY() < surface, "a held dive look lets the flier in");

        ServerPlayer skimmer = airborneHero(h, new Vec3(10, POOL_Y + 2, 10), 10);
        Vec3 dry = skimmer.position();
        skimmer.setPos(dry.x, surface - 0.7, dry.z);
        m.tick(skimmer);
        FlightManager.Track st = m.track(skimmer);
        h.assertTrue(st != null && st.waterPutBacks() == 1 && skimmer.getY() > surface,
                "sinking into the water while looking ahead is put back to dry air, y=" + (skimmer.getY() - surface));
        h.succeed();
    }

    /**
     * A breach: flight switched on by the server while the hero is still in the water. Until the switch can have reached
     * the client and come back, the client is still swimming and may bob under the surface; that is not refused. Once
     * the grace has run, sinking back in without a dive is put back as usual.
     */
    private static void breachWaits(GameTestHelper h) {
        double surface = pool(h);
        FlightManager m = FlightManager.INSTANCE;
        ServerPlayer p = player(h, new Vec3(6, POOL_Y, 6));
        Vec3 at = p.position();
        p.setPos(at.x, surface - 0.5, at.z);
        p.setXRot(-70);
        m.grant(p, FlightService.HERO, 2000);
        m.takeOff(p);
        int grace = FlightManager.breachGrace(p);
        // the still-swimming client bobs: out, back under, out again, all inside the grace
        for (int i = 0; i < grace - 1; i++) {
            p.setPos(at.x, i % 2 == 0 ? surface + 0.2 : surface - 0.5, at.z);
            p.setOnGround(false);
            m.tick(p);
        }
        FlightManager.Track t = m.track(p);
        h.assertTrue(t != null && t.waterPutBacks() == 0, "bobbing at the surface while the breach reaches the client is not put back (grace " + grace
                + ", put-backs " + (t == null ? -1 : t.waterPutBacks()) + ", flying " + p.getAbilities().flying + ")");
        // the grace is over and the hero is flying: dry air, then down into the water looking up, is refused
        for (int i = 0; i < 3; i++) {
            p.setPos(at.x, surface + 0.3, at.z);
            m.tick(p);
        }
        p.setPos(at.x, surface - 0.6, at.z);
        m.tick(p);
        h.assertTrue(t.waterPutBacks() == 1 && p.getY() > surface, "after the grace, sinking back in without a dive is put back, y="
                + (p.getY() - surface));
        h.succeed();
    }

    /** A hero in the air over the pool, its look held at {@code pitch} for a few server ticks. */
    private static ServerPlayer airborneHero(GameTestHelper h, Vec3 at, float pitch) {
        ServerPlayer p = player(h, at);
        FlightManager m = FlightManager.INSTANCE;
        m.grant(p, FlightService.HERO, 2000);
        m.takeOff(p);
        p.setOnGround(false);
        p.setXRot(pitch);
        for (int i = 0; i < 4; i++) m.tick(p);
        return p;
    }

    /** A landing's strength is the hit into the ground: a fast skid onto a beach is soft, a dive is hard. */
    private static void landingImpact(GameTestHelper h) {
        double hardAt = FlightConfig.get(FlightConfig.HARD_LANDING_SPEED);
        double skid = FlightPhysics.landingImpact(new Vec3(1.8, -0.1, 0));
        double dive = FlightPhysics.landingImpact(new Vec3(0.2, -1.6, 0));
        h.assertTrue(skid < hardAt, "a fast, shallow touchdown at sprint speed is not a hard landing: " + skid);
        h.assertTrue(dive > hardAt, "a dive into the ground is: " + dive);
        h.succeed();
    }

    private static ServerPlayer player(GameTestHelper helper, Vec3 at) {
        ServerLevel level = helper.getLevel();
        ServerPlayer p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "water-flier"), ClientInformation.createDefault());
        GameType.SURVIVAL.updatePlayerAbilities(p.getAbilities());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, p, CommonListenerCookie.createInitial(p.getGameProfile(), false));
        p.setPos(helper.absoluteVec(at));
        return p;
    }
}
