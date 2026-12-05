package com.axther.heros.core.power.test;

import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerManager;
import com.axther.heros.core.power.PowerTestAccess;
import com.axther.heros.core.power.ServerSpell;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Each power's footprint, checked with one positive and one negative case: what its shape reaches is struck or carved,
 * and what lies just outside it is spared. Shapes come from {@link ImpactShapes}, the same numbers the client draws.
 */
public final class PowerShapeTests {
    private PowerShapeTests() {}

    static void register() {
        HeroGameTests.register("powers/rift_cuts_one_plane", 80, PowerShapeTests::riftPlane, "hero_powers_rift");
        HeroGameTests.register("powers/rift_plane_turns_with_the_aim", 4, PowerShapeTests::riftTurns);
        HeroGameTests.register("powers/detonation_leaves_a_bowl_without_cracks", 100, PowerShapeTests::detonationBowl, "hero_powers_bowl");
    }

    static ServerPlayer caster(GameTestHelper helper, Vec3 at, float yaw, float pitch) {
        ServerLevel level = helper.getLevel();
        ServerPlayer p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "shape-caster"), ClientInformation.createDefault());
        GameType.SURVIVAL.updatePlayerAbilities(p.getAbilities());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, p, CommonListenerCookie.createInitial(p.getGameProfile(), false));
        p.setPos(helper.absoluteVec(at));
        p.setYRot(yaw);
        p.setXRot(pitch);
        p.yHeadRot = yaw;
        return p;
    }

    /** A flat stone pad {@code size} across, {@code depth} thick, with open air above (absolute, centred on the test). */
    static void pad(GameTestHelper h, int size, int depth) {
        BlockPos origin = h.absolutePos(new BlockPos(0, 0, 0));
        ServerLevel level = h.getLevel();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = -size / 2; x < size / 2; x++) {
            for (int z = -size / 2; z < size / 2; z++) {
                for (int y = 1 - depth; y <= 1; y++) level.setBlock(m.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = 2; y < 14; y++) level.setBlock(m.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z), Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    static Husk still(GameTestHelper h, Vec3 abs) {
        Husk z = h.spawn(EntityType.HUSK, new BlockPos(1, 2, 1));
        z.setNoAi(true);
        z.moveTo(abs.x, abs.y, abs.z, 0, 0);
        return z;
    }

    /**
     * Crimson Rift cuts one oblique plane: a zombie standing in the plane is struck, one standing five blocks to its side
     * (as near the mark) is not; the ground is carved along the plane and not beside it.
     */
    private static void riftPlane(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 40, 6);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, -6.5), 0, 22);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.CRIMSON_RIFT);
        if (spell == null) {
            PowerTestAccess.destructive(null);
            h.fail("Crimson Rift did not start");
            return;
        }
        ImpactShapes.Seam s = PowerTestAccess.seam(spell);
        Vec3 on = s.at(4, 0);
        Vec3 off = on.add(new Vec3(s.normal().x, 0, s.normal().z).normalize().scale(5));
        Husk hit = still(h, new Vec3(on.x, Math.floor(on.y), on.z));
        Husk spared = still(h, new Vec3(off.x, Math.floor(off.y), off.z));
        float hitHealth = hit.getHealth(), sparedHealth = spared.getHealth();
        h.runAfterDelay(ServerSpell.RIFT_SLASH + 14, () -> {
            ServerLevel level = h.getLevel();
            String fail = null;
            if (!(hit.getHealth() < hitHealth || !hit.isAlive())) fail = "the zombie in the cut's plane was not struck";
            else if (spared.getHealth() < sparedHealth) fail = "the zombie five blocks beside the plane was struck (" + sparedHealth + " -> " + spared.getHealth() + ")";
            BlockPos inCut = BlockPos.containing(s.at(-3, -1.5));
            BlockPos beside = BlockPos.containing(s.at(-3, -1.5).add(new Vec3(s.normal().x, 0, s.normal().z).normalize().scale(4)));
            if (fail == null && !level.getBlockState(inCut).isAir()) fail = "the ground in the plane was not cut at " + inCut.toShortString();
            if (fail == null && level.getBlockState(beside).isAir()) fail = "the ground four blocks beside the plane was carved at " + beside.toShortString();
            // no bowl: everything carved lies in the slab (splinters land, they do not dig)
            if (fail == null) {
                for (long key : PowerTestAccess.loggedKeys(level, s.center(), 40)) {
                    BlockPos b = BlockPos.of(key);
                    Vec3 c = Vec3.atCenterOf(b);
                    if (level.getBlockState(b).isAir() && Math.abs(s.side(c)) > s.halfThick() + 0.9 && c.y < s.center().y - 0.5) {
                        fail = "a block off the plane was carved at " + b.toShortString() + " (side " + String.format("%.2f", s.side(c)) + ")";
                        break;
                    }
                }
            }
            PowerTestAccess.restore(level, s.center(), 64);
            PowerTestAccess.destructive(null);
            if (fail != null) h.fail(fail);
            else h.succeed();
        });
    }

    /** The cut is laid along the aim: turn the aim a quarter and the plane turns with it (no fixed world axes). */
    private static void riftTurns(GameTestHelper h) {
        Vec3 t = new Vec3(0, 64, 0);
        for (int deg = 0; deg < 360; deg += 45) {
            double r = Math.toRadians(deg);
            Vec3 aim = new Vec3(-Math.sin(r), -0.3, Math.cos(r)).normalize();
            ImpactShapes.Seam s = ImpactShapes.Seam.rift(t, aim, 12345, 1f);
            Vec3 heading = new Vec3(aim.x, 0, aim.z).normalize();
            if (s.along().dot(heading) < 0.999) h.fail("at " + deg + " degrees the cut does not run along the aim");
            if (Math.abs(s.normal().dot(heading)) > 1e-6) h.fail("at " + deg + " degrees the plane is not edge-on to the aim");
            // oblique: neither vertical nor flat
            double tilt = Math.toDegrees(Math.acos(Math.abs(s.up().y)));
            if (tilt < 20 || tilt > 50) h.fail("the cut leans " + tilt + " degrees, not obliquely");
        }
        // straight down: a seeded heading, still a plane
        ImpactShapes.Seam down = ImpactShapes.Seam.rift(t, new Vec3(0, -1, 0), 777, 1f);
        if (Double.isNaN(down.normal().x) || down.normal().lengthSqr() < 0.99) h.fail("aimed straight down, the cut has no plane");
        h.succeed();
    }

    /**
     * Detonation owns height: it leaves a bowl and outward pressure, and none of the fissures the meteor makes. Every
     * spot it carves out of the ground lies within the bowl's ragged edge.
     */
    private static void detonationBowl(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 72, 4);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 90);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.DETONATION);
        if (spell == null) {
            PowerTestAccess.destructive(null);
            h.fail("Detonation did not start");
            return;
        }
        Vec3 center = PowerTestAccess.target(spell);
        Husk near = still(h, center.add(3, 0, 0));
        float health = near.getHealth();
        h.runAfterDelay(ServerSpell.DETONATE + 42, () -> {
            ServerLevel level = h.getLevel();
            float crater = Blast.DETONATION.crater;
            String fail = null;
            int carved = 0;
            for (long key : PowerTestAccess.loggedKeys(level, center, 80)) {
                BlockPos b = BlockPos.of(key);
                Vec3 c = Vec3.atCenterOf(b);
                if (c.y > center.y) continue;
                if (!level.getBlockState(b).isAir()) continue;
                carved++;
                double h2 = Math.hypot(c.x - center.x, c.z - center.z);
                if (h2 > crater + 2.5) {
                    fail = "ground carved " + String.format("%.1f", h2) + " blocks out, past the bowl (" + crater + "): a crack";
                    break;
                }
            }
            if (fail == null && carved < 20) fail = "Detonation carved no bowl (" + carved + " spots)";
            if (fail == null && !(near.getHealth() < health || !near.isAlive())) fail = "Detonation's pressure did not hurt the zombie beside it";
            PowerTestAccess.restore(level, center, 140);
            PowerTestAccess.destructive(null);
            if (fail != null) h.fail(fail);
            else h.succeed();
        });
    }
}
