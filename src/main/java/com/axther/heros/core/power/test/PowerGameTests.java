package com.axther.heros.core.power.test;

import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.Overcharge;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerConfig;
import com.axther.heros.core.power.PowerManager;
import com.axther.heros.core.power.PowerTerrain;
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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * GameTests for powers: the default leaves terrain alone, the caster is never hit by their own spell, cooldowns hold,
 * Stasis freezes and releases, Singularity pulls, telekinesis grips and throws, and with destruction switched on Rewind
 * puts every broken block back.
 */
public final class PowerGameTests {
    private PowerGameTests() {}

    public static void register() {
        HeroGameTests.register("powers/detonation_spares_terrain_when_off_and_caster", 80, PowerGameTests::detonationSparesTerrain,
                "hero_powers_gentle");
        HeroGameTests.register("powers/cooldown_blocks_recast", 20, PowerGameTests::cooldown);
        HeroGameTests.register("powers/stasis_freezes_then_releases", 200, PowerGameTests::stasis, "hero_powers_stasis");
        HeroGameTests.register("powers/singularity_pulls_loose_items", 80, PowerGameTests::singularity, "hero_powers_singularity");
        HeroGameTests.register("powers/telekinesis_grips_and_throws", 60, PowerGameTests::telekinesis);
        HeroGameTests.register("powers/rewind_restores_destruction", 220, PowerGameTests::rewind, "hero_powers_destructive");
        HeroGameTests.register("powers/rewind_never_duplicates_a_landed_block", 20, PowerGameTests::noDupe, "hero_powers_destructive");
        HeroGameTests.register("powers/overcharge_grows_the_blast", 120, PowerGameTests::overcharge, "hero_powers_overcharge");
        HeroGameTests.register("powers/rewind_reaches_far_and_flies_blocks_home", 180, PowerGameTests::farRewind, "hero_powers_far");
        HeroGameTests.register("powers/rewind_restores_what_power_fire_burnt", 20, PowerGameTests::fireDamage, "hero_powers_fire");
        PowerShapeTests.register();
        PowerIdentityTests.register();
    }

    private static ServerPlayer caster(GameTestHelper helper, Vec3 at, float yaw, float pitch) {
        ServerLevel level = helper.getLevel();
        ServerPlayer p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "power-caster"), ClientInformation.createDefault());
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

    private static void floor(GameTestHelper h, int y, int size) {
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                h.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                // open sky above the floor, whatever the shared test structure holds there
                for (int up = y + 1; up < y + 10; up++) h.setBlock(new BlockPos(x, up, z), Blocks.AIR);
            }
        }
    }

    private static void detonationSparesTerrain(GameTestHelper h) {
        // destruction is on by default: this checks the server switch that turns it off
        PowerTestAccess.destructive(false);
        floor(h, 1, 5);
        ServerPlayer p = caster(h, new Vec3(2.5, 2, 2.5), 0, 90);
        Zombie zombie = h.spawn(EntityType.ZOMBIE, new BlockPos(3, 2, 2));
        float health = p.getHealth(), zombieHealth = zombie.getHealth();
        int loggedBefore = PowerTerrain.logged(h.getLevel(), h.absoluteVec(new Vec3(2.5, 2, 2.5)), 20);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.DETONATION);
        if (spell == null) h.fail("Detonation did not start");
        h.runAfterDelay(ServerSpell.DETONATE + 4, () -> {
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) h.assertBlockPresent(Blocks.STONE, new BlockPos(x, 1, z));
            if (PowerTerrain.logged(h.getLevel(), h.absoluteVec(new Vec3(2.5, 2, 2.5)), 20) > loggedBefore) {
                PowerTestAccess.destructive(null);
                h.fail("Detonation logged terrain changes with destruction off");
            }
            if (!(zombie.getHealth() < zombieHealth || !zombie.isAlive())) h.fail("Detonation did not hurt the zombie beside it");
            PowerTestAccess.destructive(null);
            if (p.getHealth() < health) h.fail("Detonation hurt its own caster");
            h.succeed();
        });
    }

    /**
     * Limit break: a tap on a blast power casts it plain; holding the key gathers it (the server times the hold), and let
     * go at full charge it goes off as big as the server allows. Every overcharged size stays under its cap.
     */
    private static void overcharge(GameTestHelper h) {
        PowerTestAccess.destructive(false);
        ServerPlayer tapper = caster(h, new Vec3(1.5, 3, 1.5), 0, 90);
        ServerPlayer holder = caster(h, new Vec3(3.5, 3, 3.5), 0, 90);
        PowerManager.INSTANCE.cast(tapper, Power.EMBER, true);
        PowerManager.INSTANCE.cast(tapper, Power.EMBER, false);
        var running = PowerManager.INSTANCE.running();
        if (running.isEmpty() || running.getLast().power() != Power.EMBER || running.getLast().scale() != 1f) {
            PowerTestAccess.destructive(null);
            h.fail("a tap on Ember did not cast a plain Ember");
        }
        PowerManager.INSTANCE.cast(holder, Power.DETONATION, true);
        if (PowerManager.INSTANCE.charge(holder) < 0) {
            PowerTestAccess.destructive(null);
            h.fail("holding the cast key on Detonation did not start gathering it");
        }
        h.runAfterDelay(Overcharge.FULL + 2, () -> {
            float level = PowerManager.INSTANCE.charge(holder);
            PowerManager.INSTANCE.cast(holder, Power.DETONATION, false);
            var list = PowerManager.INSTANCE.running();
            ServerSpell big = list.isEmpty() ? null : list.getLast();
            float most = PowerConfig.overcharge();
            // neither blast may go off on the tests after this one
            for (ServerSpell spell : new java.util.ArrayList<>(list)) {
                if (spell.power() == Power.DETONATION || spell.power() == Power.EMBER) PowerTestAccess.cancel(spell);
            }
            PowerTestAccess.destructive(null);
            if (level < 0.999f) h.fail("after " + (Overcharge.FULL + 2) + " ticks held the charge was only " + level);
            if (big == null || big.power() != Power.DETONATION) h.fail("letting go did not cast Detonation");
            if (Math.abs(big.scale() - most) > 0.01f) h.fail("a full charge cast Detonation x" + big.scale() + ", not x" + most);
            if (PowerManager.INSTANCE.charge(holder) >= 0) h.fail("still gathering after letting go");
            Blast huge = Blast.ZENITH.scaled(4f);
            if (huge.crater > Blast.MAX_CRATER + 1e-3f || huge.wave > Blast.MAX_WAVE + 1e-3f || huge.flatten > Blast.MAX_FLATTEN + 1e-3f
                    || huge.scorch > Blast.MAX_SCORCH + 1e-3f) h.fail("an overcharged Zenith broke its caps");
            if (Blast.MAX_FLATTEN > ServerSpell.REWIND_RADIUS) h.fail("Rewind cannot reach the edge of the biggest flattened ring");
            Blast bigger = Blast.DETONATION.scaled(most);
            if (!(bigger.wave > Blast.DETONATION.wave && bigger.scale > Blast.DETONATION.scale && bigger.damage > Blast.DETONATION.damage)) {
                h.fail("an overcharged Detonation is no bigger");
            }
            // an overcharge makes a blast bigger, never another kind: only Detonation raises a mushroom, and only the
            // powers authored to melt the ground melt it (0.13 turned every big fireball into a mushroom)
            for (Blast b : new Blast[]{Blast.EMBER, Blast.BLACK_SUN, Blast.DETONATION, Blast.SINGULARITY, Blast.STARFALL, Blast.ZENITH}) {
                Blast at4 = b.scaled(4f);
                if (at4.style != b.style || at4.molten != b.molten) h.fail("an overcharged " + b.name + " changed kind: " + at4.style + ", molten " + at4.molten);
            }
            if (Blast.DETONATION.style != Blast.Style.MUSHROOM) h.fail("Detonation lost its mushroom");
            h.succeed();
        });
    }

    private static void cooldown(GameTestHelper h) {
        ServerPlayer p = caster(h, new Vec3(2.5, 3, 2.5), 0, 0);
        if (PowerManager.INSTANCE.start(p, Power.FROST) == null) h.fail("Frost did not start");
        h.runAfterDelay(3, () -> {
            if (PowerManager.INSTANCE.start(p, Power.FROST) != null) h.fail("Frost started again inside its cooldown");
            if (PowerManager.INSTANCE.readyAt(p, Power.FROST) <= h.getLevel().getGameTime()) h.fail("Frost's cooldown is not running");
        });
        h.runAfterDelay(6, () -> {
            if (PowerManager.INSTANCE.start(p, Power.EMBER) == null) h.fail("one power's cooldown blocked another");
            h.succeed();
        });
    }

    private static void stasis(GameTestHelper h) {
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 0);
        Zombie zombie = h.spawn(EntityType.ZOMBIE, new BlockPos(3, 16, 3));
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.STASIS);
        if (spell == null) h.fail("Stasis did not start");
        double[] heldAt = new double[1];
        h.runAfterDelay(ServerSpell.STASIS_FROM + 3, () -> heldAt[0] = zombie.getY());
        h.runAfterDelay(ServerSpell.STASIS_FROM + 30, () -> {
            if (spell.frozenCount() < 1) h.fail("Stasis holds nothing");
            if (Math.abs(zombie.getY() - heldAt[0]) > 0.05) h.fail("a frozen zombie fell " + (heldAt[0] - zombie.getY()) + " blocks");
        });
        h.runAfterDelay(ServerSpell.STASIS_TO + 20, () -> {
            if (zombie.isNoGravity() || zombie.isNoAi()) h.fail("the zombie was not released");
            if (zombie.getY() >= heldAt[0] - 0.5) h.fail("the released zombie did not fall");
            h.succeed();
        });
    }

    private static void singularity(GameTestHelper h) {
        floor(h, 1, 9);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), -45, 30);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.SINGULARITY);
        if (spell == null) h.fail("Singularity did not start");
        Vec3 center = h.absoluteVec(new Vec3(0.5, 2, 0.5));
        ItemEntity item = new ItemEntity(h.getLevel(), center.x + 4.2, center.y + 0.2, center.z + 4.2, new ItemStack(Items.COBBLESTONE));
        h.getLevel().addFreshEntity(item);
        double[] before = new double[1];
        h.runAfterDelay(14, () -> before[0] = item.position().distanceTo(spellCenter(spell, p)));
        h.runAfterDelay(45, () -> {
            double now = item.isAlive() ? item.position().distanceTo(spellCenter(spell, p)) : 0;
            // its implosion would land after this test, on whichever test runs next
            PowerTestAccess.cancel(spell);
            if (now > before[0] - 1.5) h.fail("the singularity pulled a loose item only " + (before[0] - now) + " blocks closer");
            h.succeed();
        });
    }

    private static Vec3 spellCenter(ServerSpell spell, ServerPlayer p) {
        return PowerTestAccess.target(spell);
    }

    private static void telekinesis(GameTestHelper h) {
        floor(h, 1, 5);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 2.5), -90, 10);
        Zombie zombie = h.spawn(EntityType.ZOMBIE, new BlockPos(4, 2, 2));
        PowerManager.INSTANCE.cast(p, Power.TELEKINESIS, true);
        if (PowerManager.INSTANCE.held(p) != zombie) h.fail("telekinesis did not grip the zombie in front of the caster");
        // the caster looks up while holding it: it rises to where they look
        h.runAfterDelay(2, () -> p.setXRot(-25));
        h.runAfterDelay(20, () -> {
            if (zombie.getY() < h.absoluteVec(new Vec3(0, 3.2, 0)).y) h.fail("the gripped zombie was not lifted: y " + (zombie.getY() - h.absoluteVec(Vec3.ZERO).y));
            PowerManager.INSTANCE.cast(p, Power.TELEKINESIS, false);
            if (PowerManager.INSTANCE.held(p) != null) h.fail("releasing the key did not let go");
            if (zombie.getDeltaMovement().length() < 2.0) h.fail("the release did not throw: " + zombie.getDeltaMovement().length());
            h.succeed();
        });
    }

    /**
     * A chunk torn from A landed at B. Left alone, Rewind takes B back and restores A. Mined first (B gone), Rewind must
     * leave A empty: otherwise mining landed chunks and rewinding would make blocks from nothing.
     */
    private static void noDupe(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos a1 = h.absolutePos(new BlockPos(1, 2, 1)), b1 = h.absolutePos(new BlockPos(3, 2, 1));
        BlockPos a2 = h.absolutePos(new BlockPos(1, 2, 3)), b2 = h.absolutePos(new BlockPos(3, 2, 3));
        for (BlockPos p : new BlockPos[]{a1, b1, a2, b2}) level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(a1, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
        level.setBlock(a2, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
        PowerTestAccess.tearAndLand(level, a1, b1);
        PowerTestAccess.tearAndLand(level, a2, b2);
        // the second landed chunk is mined before the rewind
        level.setBlock(b2, Blocks.AIR.defaultBlockState(), 3);
        PowerTestAccess.restore(level, h.absoluteVec(new Vec3(2, 2, 2)), 8);
        if (!level.getBlockState(a1).is(Blocks.DIAMOND_BLOCK)) h.fail("an untouched landed chunk was not put back where it came from");
        if (!level.getBlockState(b1).isAir()) h.fail("the landed chunk was left where it fell after being put back");
        if (!level.getBlockState(a2).isAir()) h.fail("Rewind restored a block whose landed chunk had been mined: a duplicate");
        if (!level.getBlockState(b2).isAir()) h.fail("the mined chunk's spot changed");
        h.succeed();
    }

    private static void rewind(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        floor(h, 1, 5);
        ServerPlayer p = caster(h, new Vec3(2.5, 2, 2.5), 0, 90);
        if (PowerManager.INSTANCE.start(p, Power.DETONATION) == null) {
            PowerTestAccess.destructive(null);
            h.fail("Detonation did not start");
        }
        Vec3 center = h.absoluteVec(new Vec3(2.5, 2, 2.5));
        int[] broken = new int[1];
        h.runAfterDelay(ServerSpell.DETONATE + 2, () -> {
            broken[0] = PowerTerrain.logged(h.getLevel(), center, 20);
            PowerTestAccess.destructive(null);
            if (broken[0] == 0) h.fail("destructive Detonation broke nothing");
            if (PowerManager.INSTANCE.start(p, Power.REWIND) == null) h.fail("Rewind did not start");
        });
        // the blocks fly home for a second or two after Rewind's spell ends
        h.runAfterDelay(ServerSpell.DETONATE + 2 + ServerSpell.REWIND_TO + 60, () -> {
            for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) h.assertBlockPresent(Blocks.STONE, new BlockPos(x, 1, z));
            int left = PowerTerrain.logged(h.getLevel(), center, 20);
            if (left != 0) h.fail("Rewind left " + left + " of " + broken[0] + " changes unrestored");
            h.succeed();
        });
    }

    /**
     * Fire a power lit inside a wooden box burns some of it and spreads; everything it burnt and every fire it spread
     * to is logged, so Rewind puts the whole box back and leaves no fire.
     */
    private static void fireDamage(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        floor(h, 1, 5);
        for (int x = 1; x <= 3; x++) for (int y = 2; y <= 4; y++) for (int z = 1; z <= 3; z++) {
            h.setBlock(new BlockPos(x, y, z), Blocks.OAK_PLANKS);
        }
        BlockPos fire = h.absolutePos(new BlockPos(2, 2, 2));
        level.setBlock(fire, Blocks.AIR.defaultBlockState(), 3);
        PowerTestAccess.fire(level, fire);
        GameRules.BooleanValue rule = level.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean was = rule.get();
        rule.set(true, level.getServer());
        int burnt = 0;
        try {
            // fire ticks by hand until it has eaten into the box
            for (int round = 0; round < 600 && burnt < 6; round++) {
                for (BlockPos p : BlockPos.betweenClosed(h.absolutePos(new BlockPos(0, 2, 0)), h.absolutePos(new BlockPos(4, 6, 4)))) {
                    var state = level.getBlockState(p);
                    if (state.is(Blocks.FIRE)) state.tick(level, p.immutable(), level.random);
                }
                burnt = 0;
                for (int x = 1; x <= 3; x++) for (int y = 2; y <= 4; y++) for (int z = 1; z <= 3; z++) {
                    if ((x != 2 || y != 2 || z != 2) && !level.getBlockState(h.absolutePos(new BlockPos(x, y, z))).is(Blocks.OAK_PLANKS)) burnt++;
                }
            }
        } finally {
            rule.set(was, level.getServer());
        }
        if (burnt == 0) h.fail("the fire burnt nothing in 600 ticks");
        Vec3 center = h.absoluteVec(new Vec3(2.5, 3, 2.5));
        int logged = PowerTerrain.logged(level, center, 10);
        if (logged < burnt + 1) h.fail("fire burnt " + burnt + " planks but only " + logged + " changes were logged");
        PowerTestAccess.restore(level, center, 10);
        for (int x = 1; x <= 3; x++) for (int y = 2; y <= 4; y++) for (int z = 1; z <= 3; z++) {
            if (x == 2 && y == 2 && z == 2) continue;
            h.assertBlockPresent(Blocks.OAK_PLANKS, new BlockPos(x, y, z));
        }
        for (BlockPos p : BlockPos.betweenClosed(h.absolutePos(new BlockPos(0, 2, 0)), h.absolutePos(new BlockPos(4, 6, 4)))) {
            if (level.getBlockState(p).is(Blocks.FIRE)) h.fail("fire left burning at " + p);
        }
        int left = PowerTerrain.logged(level, center, 10);
        if (left != 0) h.fail("Rewind left " + left + " fire changes unrestored");
        h.succeed();
    }

    /**
     * Rewind's reach: a block broken 700 blocks away (far past the old 224, its chunk perhaps unloaded by the time
     * Rewind runs) comes back, and a block broken beside the caster flies home before it is set.
     */
    private static void farRewind(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        floor(h, 1, 5);
        BlockPos near = h.absolutePos(new BlockPos(3, 1, 3));
        BlockPos far = near.offset(700, 0, 0);
        // one block in each of 60 chunks out there: more than one Rewind loads at once, so they take turns
        BlockPos[] spread = new BlockPos[60];
        for (int i = 0; i < spread.length; i++) {
            spread[i] = far.offset(16 * (i % 10), 0, 16 * (1 + i / 10));
            level.setBlock(spread[i], Blocks.GOLD_BLOCK.defaultBlockState(), 3);
            PowerTestAccess.breakBlock(level, spread[i], Vec3.atCenterOf(spread[i]));
        }
        level.setBlock(far, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
        PowerTestAccess.breakBlock(level, near, h.absoluteVec(new Vec3(0.5, 2, 0.5)));
        PowerTestAccess.breakBlock(level, far, Vec3.atCenterOf(far).add(-6, 0, 0));
        if (!level.getBlockState(near).isAir() || !level.getBlockState(far).isAir()) h.fail("the blocks were not broken");
        ServerPlayer p = caster(h, new Vec3(1.5, 2, 1.5), 0, 90);
        PowerTestAccess.resetCooldowns(p);
        if (PowerManager.INSTANCE.start(p, Power.REWIND) == null) h.fail("Rewind did not start");
        boolean[] flew = new boolean[1];
        h.runAfterDelay(ServerSpell.REWIND_FROM + 3, () -> {
            flew[0] = PowerTerrain.flying() > 0;
            if (!flew[0]) h.fail("no block was flying home three ticks into Rewind");
            if (!level.getBlockState(near).isAir()) h.fail("the block beside the caster was set before its flight landed");
        });
        h.runAfterDelay(ServerSpell.REWIND_FROM + 130, () -> {
            h.assertBlockPresent(Blocks.STONE, new BlockPos(3, 1, 3));
            int missing = 0;
            for (BlockPos b : spread) {
                if (!level.getBlockState(b).is(Blocks.GOLD_BLOCK)) missing++;
                level.setBlock(b, Blocks.AIR.defaultBlockState(), 3);
            }
            if (missing > 0) h.fail(missing + " of " + spread.length + " blocks spread over 60 far chunks were not put back");
            if (!level.getBlockState(far).is(Blocks.GOLD_BLOCK)) h.fail("Rewind did not reach the block 700 blocks away: " + level.getBlockState(far));
            if (PowerTerrain.logged(level, Vec3.atCenterOf(far), 4) != 0) h.fail("the far block is still logged");
            if (PowerTerrain.flying() != 0) h.fail(PowerTerrain.flying() + " blocks still flying after Rewind ended");
            level.setBlock(far, Blocks.AIR.defaultBlockState(), 3);
            h.succeed();
        });
    }
}
