package com.axther.heros.core.power.test;

import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.Overcharge;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerConfig;
import com.axther.heros.core.power.PowerManager;
import com.axther.heros.core.power.PowerPayloads;
import com.axther.heros.core.power.PowerTabs;
import com.axther.heros.core.power.PowerTestAccess;
import com.axther.heros.core.power.ServerSpell;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static com.axther.heros.core.power.test.PowerShapeTests.caster;
import static com.axther.heros.core.power.test.PowerShapeTests.pad;
import static com.axther.heros.core.power.test.PowerShapeTests.still;

/**
 * One characteristic case and one negative case for every power's identity, the wheel's pages, and the charge's edges
 * (tap, full, the limit, overcharging switched off, and a cancelled charge).
 */
public final class PowerIdentityTests {
    private PowerIdentityTests() {}

    static void register() {
        HeroGameTests.register("powers/wheel_pages_ids_and_fallback", 2, PowerIdentityTests::wheel);
        HeroGameTests.register("powers/ember_meets_a_wall_and_spends_in_air", 80, PowerIdentityTests::ember, "hero_powers_ember");
        HeroGameTests.register("powers/frost_takes_only_the_cone", 20, PowerIdentityTests::frost, "hero_powers_frost");
        HeroGameTests.register("powers/frost_ice_rewinds_to_water", 80, PowerIdentityTests::frostIce, "hero_powers_frost_ice");
        HeroGameTests.register("powers/black_sun_lifts_then_rings", 150, PowerIdentityTests::blackSun, "hero_powers_black_sun");
        HeroGameTests.register("powers/singularity_pulls_in_then_lets_go_locally", 120, PowerIdentityTests::singularity, "hero_powers_singularity2");
        HeroGameTests.register("powers/tempest_follows_the_aim", 90, PowerIdentityTests::tempest, "hero_powers_tempest");
        HeroGameTests.register("powers/rewind_spares_a_later_build", 60, PowerIdentityTests::rewindBuild, "hero_powers_rewind2");
        HeroGameTests.register("powers/stasis_overlap_restores_flags_once", 200, PowerIdentityTests::stasisOverlap, "hero_powers_stasis2");
        HeroGameTests.register("powers/cleave_cuts_at_chest_height_only", 40, PowerIdentityTests::cleave, "hero_powers_cleave");
        HeroGameTests.register("powers/starfall_crown_without_melt", 180, PowerIdentityTests::starfall, "hero_powers_starfall");
        HeroGameTests.register("powers/zenith_terraces_and_melts_without_cracks", 240, PowerIdentityTests::zenith, "hero_powers_zenith");
        HeroGameTests.register("powers/telekinesis_throw_meets_the_wall", 60, PowerIdentityTests::telekinesisWall, "hero_powers_tk_wall");
        HeroGameTests.register("powers/charge_tap_limit_off_and_cancel", 340, PowerIdentityTests::chargeEdges, "hero_powers_charge");
    }

    /** An ordinary pig (it has AI, so the world can move it), at {@code abs}. */
    private static net.minecraft.world.entity.animal.Pig loose(GameTestHelper h, Vec3 abs) {
        net.minecraft.world.entity.animal.Pig pig = h.spawn(EntityType.PIG, new BlockPos(1, 2, 1));
        pig.moveTo(abs.x, abs.y, abs.z, 0, 0);
        return pig;
    }

    private static void done(GameTestHelper h, String fail) {
        PowerTestAccess.destructive(null);
        PowerTestAccess.overcharge(null);
        if (fail != null) h.fail(fail);
        else h.succeed();
    }

    private static void cancelAll(Power... powers) {
        for (ServerSpell s : new ArrayList<>(PowerManager.INSTANCE.running())) {
            for (Power p : powers) if (s.power() == p) PowerTestAccess.cancel(s);
        }
    }

    // ------------------------------------------------------------------ the wheel

    private static void wheel(GameTestHelper h) {
        String fail = null;
        List<Power> powers = PowerTabs.members(PowerTabs.Tab.POWERS), ults = PowerTabs.members(PowerTabs.Tab.ULTIMATES);
        if (!powers.equals(List.of(Power.TELEKINESIS, Power.EMBER, Power.FROST))) fail = "the Powers page is " + powers;
        else if (ults.size() != 10 || ults.stream().anyMatch(p -> !p.ultimate)) fail = "the Ultimates page is " + ults;
        else if (ults.get(0) != Power.CRIMSON_RIFT || !ults.contains(Power.REWIND) || !ults.contains(Power.STASIS)) fail = "Ultimates are out of enum order";
        else if (PowerTabs.next(Power.FROST) != Power.TELEKINESIS || PowerTabs.next(Power.ZENITH) != Power.CRIMSON_RIFT) fail = "a tap left its page";
        // Ember sits clockwise of the grip (4 o'clock: right and below), Frost counterclockwise (8 o'clock)
        else if (!(Math.cos(PowerTabs.angle(PowerTabs.Tab.POWERS, 1)) > 0.5 && Math.sin(PowerTabs.angle(PowerTabs.Tab.POWERS, 1)) > 0.3)) fail = "Ember is not clockwise of the grip";
        else if (!(Math.cos(PowerTabs.angle(PowerTabs.Tab.POWERS, 2)) < -0.5)) fail = "Frost is not counterclockwise of the grip";
        if (fail == null) {
            // a shaky pointer on a boundary keeps its slot until it is well across
            double edge = PowerTabs.angle(PowerTabs.Tab.ULTIMATES, 0) + PowerTabs.half(PowerTabs.Tab.ULTIMATES);
            if (PowerTabs.slotAt(PowerTabs.Tab.ULTIMATES, edge + 0.03, 0) != 0) fail = "the hover chattered across a boundary";
            else if (PowerTabs.slotAt(PowerTabs.Tab.ULTIMATES, edge + 0.15, 0) != 1) fail = "the hover would not move on across a boundary";
            else if (PowerTabs.slotAt(PowerTabs.Tab.ULTIMATES, edge + 0.03, -1) != 1) fail = "a fresh pointer past a boundary did not pick its slot";
        }
        if (fail == null) {
            if (PowerTabs.byId("zenith") != Power.ZENITH || PowerTabs.byId("ZENITH") != Power.ZENITH || PowerTabs.byId("nope") != null) fail = "saved ids do not resolve";
            else if (PowerTabs.of(Power.ZENITH) != PowerTabs.Tab.ULTIMATES || PowerTabs.of(Power.EMBER) != PowerTabs.Tab.POWERS) fail = "pages are wrong";
            else if (PowerTabs.usable(Power.ZENITH, Power.EMBER, true, false) != Power.EMBER) fail = "with ultimates off, the saved Zenith did not fall back to the favourite power";
            else if (PowerTabs.usable(Power.ZENITH, null, true, false) != Power.TELEKINESIS) fail = "with ultimates off and no favourite, no legal power";
            else if (PowerTabs.usable(Power.ZENITH, Power.EMBER, true, true) != Power.ZENITH) fail = "the saved Zenith was not used when allowed";
            else if (PowerTabs.usable(Power.EMBER, null, false, true) != null) fail = "a power was usable with powers off";
        }
        done(h, fail);
    }

    // ------------------------------------------------------------------ Ember

    /** A bolt into a wall meets it as a wall (its face pointing back at the caster); one fired into the sky bursts in the air. */
    private static void ember(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 20, 2);
        for (int x = -3; x <= 3; x++) for (int y = 2; y <= 6; y++) h.setBlock(new BlockPos(x, y, 6), Blocks.STONE);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 0);
        PowerTestAccess.clearStrike(Power.EMBER);
        if (PowerManager.INSTANCE.start(p, Power.EMBER) == null) {
            done(h, "Ember did not start");
            return;
        }
        h.runAfterDelay(10, () -> {
            PowerPayloads.Strike s = PowerTestAccess.lastStrike(Power.EMBER);
            if (s == null || s.kind() != PowerPayloads.Strike.WALL || s.normal().dot(new Vec3(0, 0, -1)) < 0.9) {
                done(h, "Ember into a wall met " + (s == null ? "nothing" : "kind " + s.kind() + " facing " + s.normal()));
                return;
            }
            PowerTestAccess.resetCooldowns(p);
            p.setXRot(-60);
            PowerTestAccess.clearStrike(Power.EMBER);
            PowerManager.INSTANCE.start(p, Power.EMBER);
        });
        h.runAfterDelay(10 + ServerSpell.EMBER_LIFE + 6, () -> {
            PowerPayloads.Strike s = PowerTestAccess.lastStrike(Power.EMBER);
            String fail = null;
            if (s == null || s.kind() != PowerPayloads.Strike.AIR) fail = "a bolt into the sky did not burst in the air (" + (s == null ? "none" : s.kind()) + ")";
            else if (PowerTestAccess.loggedKeys(h.getLevel(), s.at(), 6).length > 0) fail = "a bolt spent in the air changed the ground";
            PowerTestAccess.restore(h.getLevel(), h.absoluteVec(new Vec3(0, 2, 3)), 24);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Frost

    private static void frost(GameTestHelper h) {
        pad(h, 24, 1);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 0);
        Husk in = still(h, h.absoluteVec(new Vec3(0.5, 2, 8.5)));
        Husk out = still(h, h.absoluteVec(new Vec3(8.5, 2, 2.5)));
        float inHealth = in.getHealth(), outHealth = out.getHealth();
        if (PowerManager.INSTANCE.start(p, Power.FROST) == null) {
            done(h, "Frost did not start");
            return;
        }
        h.runAfterDelay(4, () -> {
            String fail = null;
            if (!(in.getHealth() < inHealth) || !in.hasEffect(MobEffects.MOVEMENT_SLOWDOWN)) fail = "the husk inside the cone was not chilled";
            else if (out.getHealth() < outHealth || out.hasEffect(MobEffects.MOVEMENT_SLOWDOWN)) fail = "the husk outside the cone (as near) was chilled";
            done(h, fail);
        });
    }

    /** Still water Frost froze is water again after Rewind. */
    private static void frostIce(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 24, 2);
        for (int x = -1; x <= 1; x++) for (int z = 5; z <= 7; z++) h.setBlock(new BlockPos(x, 1, z), Blocks.WATER);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 20);
        if (PowerManager.INSTANCE.start(p, Power.FROST) == null) {
            done(h, "Frost did not start");
            return;
        }
        BlockPos w = h.absolutePos(new BlockPos(0, 1, 6));
        h.runAfterDelay(10, () -> {
            if (!h.getLevel().getBlockState(w).is(Blocks.ICE)) {
                done(h, "Frost did not freeze the water (" + h.getLevel().getBlockState(w) + ")");
                return;
            }
            // the caster's own Rewind, as a player casts it
            PowerTestAccess.resetCooldowns(p);
            if (PowerManager.INSTANCE.start(p, Power.REWIND) == null) done(h, "Rewind did not start");
        });
        h.runAfterDelay(10 + ServerSpell.REWIND_FROM + 25, () -> {
            var now = h.getLevel().getBlockState(w);
            done(h, now.is(Blocks.WATER) ? null : "after Rewind the frozen water is " + now);
        });
    }

    // ------------------------------------------------------------------ Black Sun

    /** It lifts what stands under it before it lets go; then its rim lands as a ring scar, the middle left alone, nothing molten. */
    private static void blackSun(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 44, 3);
        // inside the test's own area: entities outside it are not ticked by the test server
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 40);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.BLACK_SUN);
        if (spell == null) {
            done(h, "Black Sun did not start");
            return;
        }
        Vec3 t = PowerTestAccess.target(spell);
        // a mob with no AI is never moved at all (vanilla skips its travel), so the lifted one is an ordinary pig
        net.minecraft.world.entity.animal.Pig lifted = loose(h, t.add(2, 0, 1));
        double y0 = lifted.getY();
        h.runAfterDelay(60, () -> {
            if (!(lifted.getY() > y0 + 0.8)) done(h, "Black Sun did not lift the pig under it (rose " + (lifted.getY() - y0) + "; at " + lifted.position()
                    + ", moving " + lifted.getDeltaMovement() + ", " + String.format("%.1f", lifted.position().distanceTo(t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0)))
                    + " from the orb; spell age " + spell.age() + ", alive " + lifted.isAlive() + ")");
        });
        h.runAfterDelay(ServerSpell.SUN_RING + 8, () -> {
            ServerLevel level = h.getLevel();
            ImpactShapes.Annulus ring = PowerTestAccess.annulus(spell);
            int inRing = 0, inMiddle = 0;
            String fail = null;
            for (long key : PowerTestAccess.loggedKeys(level, t, 40)) {
                BlockPos b = BlockPos.of(key);
                if (level.getBlockState(b).is(Blocks.MAGMA_BLOCK)) fail = "Black Sun left a molten floor";
                if (b.getY() >= t.y || !level.getBlockState(b).isAir()) continue;
                double hd = Math.hypot(b.getX() + 0.5 - t.x, b.getZ() + 0.5 - t.z);
                if (ring.inside(Vec3.atCenterOf(b))) inRing++;
                else if (hd < ring.inner() * 0.6) inMiddle++;
            }
            // the pull tears a few loose surface blocks anywhere; the ring is carved through and through
            double ringArea = Math.PI * (ring.outer() * ring.outer() - ring.inner() * ring.inner());
            double middleArea = Math.PI * Math.pow(ring.inner() * 0.6, 2);
            if (fail == null && inRing < 10) fail = "the ring left no scar (" + inRing + " spots)";
            if (fail == null && inRing / ringArea < 4 * inMiddle / middleArea) fail = "the middle was carved as much as the ring (" + inMiddle + " in the middle, " + inRing + " in the ring)";
            cancelAll(Power.BLACK_SUN);
            PowerTestAccess.restore(level, t, 90);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Singularity

    /** It pulls items and arrows in; it lets go only locally: a husk thirty blocks off is neither struck nor shoved. */
    private static void singularity(GameTestHelper h) {
        pad(h, 20, 1);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 35);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.SINGULARITY);
        if (spell == null) {
            done(h, "Singularity did not start");
            return;
        }
        Vec3 t = PowerTestAccess.target(spell);
        ServerLevel level = h.getLevel();
        ItemEntity item = new ItemEntity(level, t.x + 7, t.y - 1, t.z, new ItemStack(Items.COBBLESTONE));
        level.addFreshEntity(item);
        Arrow arrow = new Arrow(EntityType.ARROW, level);
        // inside the test's own area (entities outside it are not ticked)
        arrow.setPos(t.x + 4, t.y, t.z + 4);
        arrow.setNoGravity(true);
        level.addFreshEntity(arrow);
        net.minecraft.world.entity.animal.Pig far = loose(h, t.add(30, -2, 0));
        Vec3 farAt = far.position();
        float farHealth = far.getHealth();
        double itemD = item.position().distanceTo(t), arrowD = arrow.position().distanceTo(t);
        h.runAfterDelay(60, () -> {
            if (item.isAlive() && item.position().distanceTo(t) > itemD - 1) done(h, "the item was not pulled in");
            else if (arrow.isAlive() && arrow.position().distanceTo(t) > arrowD - 1) done(h, "the arrow was not pulled in (at "
                    + arrow.position() + ", moving " + arrow.getDeltaMovement() + ", " + String.format("%.1f", arrow.position().distanceTo(t)) + " from the eye)");
        });
        h.runAfterDelay(ServerSpell.SINGULARITY_IMPLODE + 8, () -> {
            String fail = null;
            if (far.getHealth() < farHealth) fail = "the husk thirty blocks off was struck: the release was not local";
            else if (far.position().distanceTo(farAt) > 3) fail = "the pig thirty blocks off was moved " + String.format("%.1f", far.position().distanceTo(farAt)) + " blocks";
            cancelAll(Power.SINGULARITY);
            item.discard();
            arrow.discard();
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Tempest

    /** The funnel walks toward where the caster looks; a husk twenty-five blocks the other way is untouched. */
    private static void tempest(GameTestHelper h) {
        pad(h, 50, 1);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 30);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.TEMPEST);
        if (spell == null) {
            done(h, "Tempest did not start");
            return;
        }
        Vec3 start = PowerTestAccess.target(spell);
        Husk away = still(h, h.absoluteVec(new Vec3(0.5, 2, -24.5)));
        float health = away.getHealth();
        // looking off to one side now: the funnel should follow
        p.setYRot(-90);
        p.yHeadRot = -90;
        h.runAfterDelay(80, () -> {
            Vec3 b = PowerTestAccess.tempestBase(spell);
            String fail = null;
            if (b.x - start.x < 2) fail = "the funnel did not follow the aim (moved " + String.format("%.2f", b.x - start.x) + " toward it)";
            else if (away.getHealth() < health) fail = "the husk far behind was struck";
            cancelAll(Power.TEMPEST);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Rewind

    /** A spot a power broke comes back; a spot a player built over after the fight keeps the player's block. */
    private static void rewindBuild(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        ServerLevel level = h.getLevel();
        BlockPos broken = h.absolutePos(new BlockPos(1, 2, 1)), built = h.absolutePos(new BlockPos(3, 2, 1));
        level.setBlock(broken, Blocks.STONE_BRICKS.defaultBlockState(), 3);
        level.setBlock(built, Blocks.STONE_BRICKS.defaultBlockState(), 3);
        PowerTestAccess.breakLogged(level, broken);
        PowerTestAccess.breakLogged(level, built);
        level.setBlock(built, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
        PowerTestAccess.rewindJob(level, Vec3.atCenterOf(broken), 8);
        h.runAfterDelay(50, () -> {
            String fail = null;
            if (!level.getBlockState(broken).is(Blocks.STONE_BRICKS)) fail = "the broken block did not come back";
            else if (!level.getBlockState(built).is(Blocks.GOLD_BLOCK)) fail = "Rewind replaced a block a player built after the fight";
            else if (PowerTestAccess.loggedKeys(level, Vec3.atCenterOf(broken), 8).length != 0) fail = "spots stayed logged after Rewind";
            level.setBlock(broken, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(built, Blocks.AIR.defaultBlockState(), 3);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Stasis

    /** Two Stasis casts overlap on one husk: it stays held until the last lets go, then its own flags come back, exactly once. */
    private static void stasisOverlap(GameTestHelper h) {
        ServerPlayer a = caster(h, new Vec3(0.5, 2, 0.5), 0, 0), b = caster(h, new Vec3(1.5, 2, 0.5), 0, 0);
        Husk husk = still(h, h.absoluteVec(new Vec3(4.5, 2, 4.5)));
        husk.setNoAi(false);
        if (PowerManager.INSTANCE.start(a, Power.STASIS) == null) {
            done(h, "the first Stasis did not start");
            return;
        }
        h.runAfterDelay(30, () -> {
            if (!husk.isNoAi()) done(h, "the first Stasis did not take hold");
            else if (PowerManager.INSTANCE.start(b, Power.STASIS) == null) done(h, "the second Stasis did not start");
        });
        h.runAfterDelay(ServerSpell.STASIS_TO + 4, () -> {
            if (!husk.isNoAi() || !husk.isNoGravity()) done(h, "the first Stasis ending freed a husk the second still holds");
        });
        h.runAfterDelay(30 + ServerSpell.STASIS_TO + 4, () -> {
            String fail = null;
            if (husk.isNoAi() || husk.isNoGravity()) fail = "after both ended the husk was left frozen (noAi " + husk.isNoAi() + ", noGravity " + husk.isNoGravity() + ")";
            else if (husk.getPersistentData().contains("axthers_heros_stasis_no_ai")) fail = "the hold's saved flags were left on the husk";
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Horizon Cleave

    /** It strikes what spans its height; a husk standing on a pillar clear above the plane is spared. */
    private static void cleave(GameTestHelper h) {
        PowerTestAccess.destructive(false);
        pad(h, 24, 1);
        for (int y = 2; y <= 4; y++) h.setBlock(new BlockPos(-6, y, 0), Blocks.STONE);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 0);
        Husk level = still(h, h.absoluteVec(new Vec3(6.5, 2, 0.5)));
        Husk above = still(h, h.absoluteVec(new Vec3(-5.5, 5, 0.5)));
        float lh = level.getHealth(), ah = above.getHealth();
        if (PowerManager.INSTANCE.start(p, Power.HORIZON_CLEAVE) == null) {
            done(h, "Horizon Cleave did not start");
            return;
        }
        h.runAfterDelay(ServerSpell.CLEAVE_FROM + 8, () -> {
            String fail = null;
            if (!(level.getHealth() < lh || !level.isAlive())) fail = "the husk spanning the cut's height was not struck";
            else if (above.getHealth() < ah) fail = "the husk standing clear above the plane was struck";
            cancelAll(Power.HORIZON_CLEAVE);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Starfall and Zenith

    private static void starfall(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 80, 5);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 90);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.STARFALL);
        if (spell == null) {
            done(h, "Starfall did not start");
            return;
        }
        Vec3 t = PowerTestAccess.target(spell);
        h.runAfterDelay(ServerSpell.STARFALL_IMPACT + 45, () -> {
            ServerLevel level = h.getLevel();
            float crater = Blast.STARFALL.crater;
            String fail = null;
            int cracks = 0;
            for (long key : PowerTestAccess.loggedKeys(level, t, 120)) {
                BlockPos b = BlockPos.of(key);
                var s = level.getBlockState(b);
                if (s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.BASALT) || s.is(Blocks.GLASS)) {
                    fail = "Starfall left molten ground at " + b.toShortString();
                    break;
                }
                if (b.getY() < t.y && s.isAir() && Math.hypot(b.getX() + 0.5 - t.x, b.getZ() + 0.5 - t.z) > crater + 2.5) cracks++;
            }
            if (fail == null && cracks < 5) fail = "the ground did not buckle past the pit (" + cracks + " cracked spots)";
            PowerTestAccess.restore(level, t, 200);
            done(h, fail);
        });
    }

    private static void zenith(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 96, 6);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, 0.5), 0, 90);
        ServerSpell spell = PowerManager.INSTANCE.start(p, Power.ZENITH);
        if (spell == null) {
            done(h, "Zenith did not start");
            return;
        }
        Vec3 t = PowerTestAccess.target(spell);
        h.runAfterDelay(ServerSpell.ZENITH_IMPACT + 55, () -> {
            ServerLevel level = h.getLevel();
            float crater = Blast.ZENITH.crater;
            String fail = null;
            int molten = 0;
            for (long key : PowerTestAccess.loggedKeys(level, t, 200)) {
                BlockPos b = BlockPos.of(key);
                var s = level.getBlockState(b);
                if (s.is(Blocks.MAGMA_BLOCK)) molten++;
                if (b.getY() < t.y && s.isAir() && Math.hypot(b.getX() + 0.5 - t.x, b.getZ() + 0.5 - t.z) > crater + 4) {
                    fail = "ground carved " + String.format("%.1f", Math.hypot(b.getX() + 0.5 - t.x, b.getZ() + 0.5 - t.z)) + " out: a crack (Zenith has none)";
                    break;
                }
            }
            if (fail == null && molten < 5) fail = "Zenith's interior did not run molten (" + molten + ")";
            PowerTestAccess.restore(level, t, 260);
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ Telekinesis

    /** A body thrown into a wall meets it as a wall (the face pointing back), and digs no crater. */
    private static void telekinesisWall(GameTestHelper h) {
        PowerTestAccess.destructive(true);
        pad(h, 20, 1);
        // the pig and the wall inside the test's own area (entities outside it are not ticked); the caster may stand outside
        for (int x = -3; x <= 4; x++) for (int y = 2; y <= 8; y++) h.setBlock(new BlockPos(x, y, 5), Blocks.STONE);
        ServerPlayer p = caster(h, new Vec3(0.5, 2, -4.5), 0, 5);
        net.minecraft.world.entity.animal.Pig husk = loose(h, h.absoluteVec(new Vec3(0.5, 2, 0.5)));
        PowerTestAccess.clearStrike(Power.TELEKINESIS);
        PowerManager.INSTANCE.cast(p, Power.TELEKINESIS, true);
        h.runAfterDelay(8, () -> {
            if (PowerManager.INSTANCE.held(p) != husk) done(h, "the grip did not take the husk");
            else PowerManager.INSTANCE.cast(p, Power.TELEKINESIS, false);
        });
        h.runAfterDelay(40, () -> {
            PowerPayloads.Strike s = PowerTestAccess.lastStrike(Power.TELEKINESIS);
            String fail = null;
            if (s == null || s.power() != Power.TELEKINESIS || s.kind() != PowerPayloads.Strike.WALL) fail = "the throw did not meet the wall as a wall (" + (s == null ? "none" : s.kind())
                    + "; pig at " + husk.position() + " moving " + husk.getDeltaMovement() + ", held " + (PowerManager.INSTANCE.held(p) == husk) + ")";
            else if (s.normal().dot(new Vec3(0, 0, -1)) < 0.9) fail = "the wall's face points " + s.normal();
            else if (PowerTestAccess.loggedKeys(h.getLevel(), s.at(), 6).length > 0) fail = "the throw dug into the terrain";
            done(h, fail);
        });
    }

    // ------------------------------------------------------------------ the charge

    /**
     * A tap casts plain; held past the limit the charge goes off by itself at the server's full size; with overcharging
     * switched off a press casts at once; a cancelled charge casts nothing and costs cooldown.
     */
    private static void chargeEdges(GameTestHelper h) {
        PowerTestAccess.overcharge(2.5f);
        PowerTestAccess.destructive(false);
        ServerPlayer limit = caster(h, new Vec3(1.5, 3, 1.5), 0, 90), off = caster(h, new Vec3(3.5, 3, 1.5), 0, 90),
                cancel = caster(h, new Vec3(5.5, 3, 1.5), 0, 90);
        if (Overcharge.level(Overcharge.TAP) != 0f || Overcharge.level(Overcharge.FULL) != 1f) {
            done(h, "the charge curve's edges moved");
            return;
        }
        PowerTestAccess.clearStrike(Power.EMBER);
        PowerManager.INSTANCE.cast(limit, Power.EMBER, true);
        PowerManager.INSTANCE.cast(cancel, Power.DETONATION, true);
        h.runAfterDelay(40, () -> {
            PowerManager.INSTANCE.cancel(cancel);
            long now = h.getLevel().getGameTime();
            if (PowerManager.INSTANCE.charge(cancel) >= 0) done(h, "the cancelled charge kept gathering");
            else if (PowerManager.INSTANCE.readyAt(cancel, Power.DETONATION) <= now) done(h, "a cancelled charge cost no cooldown");
            else if (PowerManager.INSTANCE.running().stream().anyMatch(s -> s.power() == Power.DETONATION)) done(h, "a cancelled charge cast Detonation");
            // with overcharging off, a press is a cast
            PowerTestAccess.overcharge(1f);
            int before = PowerManager.INSTANCE.running().size();
            PowerManager.INSTANCE.cast(off, Power.DETONATION, true);
            if (PowerManager.INSTANCE.running().size() != before + 1 || PowerManager.INSTANCE.charge(off) >= 0) done(h, "with overcharging off, a press did not cast at once");
            cancelAll(Power.DETONATION);
            PowerTestAccess.overcharge(2.5f);
        });
        h.runAfterDelay(Overcharge.LIMIT + 6, () -> {
            String fail = null;
            PowerPayloads.Strike went = PowerTestAccess.lastStrike(Power.EMBER);
            if (PowerManager.INSTANCE.charge(limit) >= 0) fail = "held past the limit, the charge was still gathering";
            else if (went == null || went.power() != Power.EMBER) fail = "held past the limit, Ember never went off";
            else if (Math.abs(went.value() - PowerConfig.overcharge()) > 0.01f) fail = "past the limit it went off x" + went.value();
            cancelAll(Power.EMBER, Power.DETONATION);
            done(h, fail);
        });
    }
}
