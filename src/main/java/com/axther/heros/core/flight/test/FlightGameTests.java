package com.axther.heros.core.flight.test;

import com.axther.heros.api.service.FlightService;
import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.FlightAim;
import com.axther.heros.core.flight.ManualBoost;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightInput;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightHitbox;
import com.axther.heros.core.client.flight.CoachLayout;
import com.axther.heros.core.client.flight.TrailShape;
import com.axther.heros.core.flight.FlightFeel;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightProfiles;
import com.axther.heros.core.flight.FlightStyle;
import com.axther.heros.core.flight.SonicPower;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.ToIntFunction;

/**
 * GameTests for flight: the movement model (cruise, hover, surge ramp and arcs, sway, glide energy and zoom, bank,
 * takeoff, lean, knockback), the per-source data, the coach's layout, and the server's rules (grants, priority, expiry,
 * the end-of-flight fall and its warning, the movement check under lag, surge billing, the cloak's glide and fall
 * damage). The physics is pure, so most tests step it directly; the server tests drive a mock player by hand.
 */
public final class FlightGameTests {
    private FlightGameTests() {}

    private static final List<ResourceLocation> ALL = List.of(FlightService.HERO, FlightService.LEVITATION, FlightService.LICH,
            FlightService.BAT, FlightService.BIRD, FlightService.ASTRAL, FlightService.GLIDE);

    public static void register() {
        HeroGameTests.register("core/flight_steady_reaches_cruise", 20, FlightGameTests::steadyCruise);
        HeroGameTests.register("core/flight_hover_settles", 20, FlightGameTests::hoverSettles);
        HeroGameTests.register("core/flight_surge_ramps_and_caps", 20, FlightGameTests::surgeRamps);
        HeroGameTests.register("core/sonic_speed_crossings", 20, FlightGameTests::sonicCrossings);
        HeroGameTests.register("core/hero_legacy_handling", 20, FlightGameTests::legacyHandling);
        HeroGameTests.register("core/hero_one_block_hitbox", 20, FlightGameTests::compactTunnel);
        HeroGameTests.register("core/hero_reverse_aim", 20, FlightGameTests::reverseAim);
        HeroGameTests.register("core/hero_loop_poles", 20, FlightGameTests::loopPoles);
        HeroGameTests.register("core/hero_manual_boost", 20, FlightGameTests::manualBoost);
        HeroGameTests.register("core/hero_coasting_carve", 20, FlightGameTests::coastingCarve);
        HeroGameTests.register("core/hero_boost_steering", 20, FlightGameTests::boostSteering);
        HeroGameTests.register("core/sonic_lag_and_rearm", 20, FlightGameTests::sonicRearm);
        HeroGameTests.register("core/flight_surge_turns_in_arcs", 20, FlightGameTests::surgeArcs);
        HeroGameTests.register("core/flight_slow_sources_never_surge", 20, FlightGameTests::slowSources);
        HeroGameTests.register("core/flight_sway_keeps_momentum", 20, FlightGameTests::swayMomentum);
        HeroGameTests.register("core/flight_glide_never_gains_energy", 20, FlightGameTests::glideEnergy);
        HeroGameTests.register("core/flight_bank_follows_the_turn", 20, FlightGameTests::bankSigns);
        HeroGameTests.register("core/flight_takeoff_beat", 20, FlightGameTests::takeoffBeat);
        HeroGameTests.register("core/flight_lean_reads_the_motion", 20, FlightGameTests::leanReads);
        HeroGameTests.register("core/flight_check_covers_every_legal_move", 20, FlightGameTests::envelopeCovers);
        HeroGameTests.register("core/flight_grants_and_priority", 40, FlightGameTests::grantsAndPriority);
        HeroGameTests.register("core/flight_held_grant_expires", 80, FlightGameTests::heldGrantExpires);
        HeroGameTests.register("core/flight_end_in_midair_fades", 40, FlightGameTests::endFades);
        HeroGameTests.register("core/flight_check_passes_fair_moves", 60, FlightGameTests::checkPassesFair);
        HeroGameTests.register("core/flight_check_puts_back_too_fast", 60, FlightGameTests::checkPutsBack);
        HeroGameTests.register("core/flight_no_fall_damage_while_flying", 40, FlightGameTests::noFallWhileFlying);
        HeroGameTests.register("core/flight_check_trusts_only_server_teleports", 40, FlightGameTests::teleports);
        HeroGameTests.register("core/flight_check_ignores_the_flying_flag", 40, FlightGameTests::flagIgnored);
        HeroGameTests.register("core/flight_glide_cannot_hold_speed_level", 60, FlightGameTests::glideHeld);
        HeroGameTests.register("core/hero_toggle_lifts_and_sets_down", 80, FlightGameTests::heroToggle);
        HeroGameTests.register("core/flight_hunger_locks_surge", 60, FlightGameTests::hungerLocksSurge);
        HeroGameTests.register("core/flight_knockback_turns_a_flier", 20, FlightGameTests::knockback);
        HeroGameTests.register("core/flight_glide_zooms_up_from_a_dive", 20, FlightGameTests::glideZoom);
        HeroGameTests.register("core/flight_profiles_load_from_data", 20, FlightGameTests::profilesLoad);
        HeroGameTests.register("core/flight_coach_fits_a_small_screen", 20, FlightGameTests::coachFits);
        HeroGameTests.register("core/flight_check_passes_a_lagging_server", 60, FlightGameTests::lagSurge);
        HeroGameTests.register("core/flight_cloak_jump_is_not_a_glide", 40, FlightGameTests::cloakJump);
        HeroGameTests.register("core/flight_high_end_lands_safely", 60, FlightGameTests::highEndSafe);
        HeroGameTests.register("core/flight_timed_flight_warns", 40, FlightGameTests::timedWarns);
        HeroGameTests.register("core/flight_long_warning_waits_for_its_window", 40, FlightGameTests::longWarnWaits);
        HeroGameTests.register("core/flight_relog_in_midair_lands_safely", 40, FlightGameTests::relogMidair);
        HeroGameTests.register("core/flight_check_counts_powered_descent", 40, FlightGameTests::descentCounted);
        HeroGameTests.register("core/flight_correction_is_not_a_blow", 20, FlightGameTests::correctionNotBlow);
        HeroGameTests.register("core/flight_knockback_scales_with_the_blow", 20, FlightGameTests::knockScales);
        HeroGameTests.register("core/flight_surge_coasts_on_release", 20, FlightGameTests::surgeCoasts);
        HeroGameTests.register("core/flight_sway_climb_bleeds_speed", 20, FlightGameTests::swayClimbBleeds);
        HeroGameTests.register("core/flight_glide_needs_intent", 40, FlightGameTests::glideIntent);
        HeroGameTests.register("core/flight_sounds_never_stream", 20, FlightGameTests::soundsNeverStream);
        HeroGameTests.register("core/flight_brake_is_the_back_key", 40, FlightGameTests::brakeBeat);
        HeroGameTests.register("core/flight_set_down_falls_safely_in_sight", 40, FlightGameTests::setDownFalls);
        WaterSkimTests.register();
        HeroGameTests.register("core/flight_warning_holds_still", 20, FlightGameTests::warningHolds);
        HeroGameTests.register("core/flight_bat_wake_is_torn_not_a_contrail", 20, FlightGameTests::trailShape);
        HeroGameTests.register("core/flight_steady_turn_has_no_seam", 20, FlightGameTests::steadyTurnSeamless);
    }

    // ------------------------------------------------------------------ physics

    private static FlightInput in(float forward, float strafe, float vertical, boolean surge, float yaw, float pitch, FlightStyle style) {
        return new FlightInput(forward, strafe, vertical, surge, yaw, pitch, style);
    }

    private static void run(FlightProfile p, FlightBody b, FlightInput in, int ticks) {
        for (int i = 0; i < ticks; i++) FlightPhysics.step(p, b, in, 0.75);
    }

    private static void legacyHandling(GameTestHelper h) {
        var ops = JsonOps.INSTANCE;
        var old = JsonParser.parseString("{\"style\":\"sway\",\"stance\":\"arms_back\"}");
        var restored = FlightData.CODEC.parse(ops, old).getOrThrow();
        h.assertTrue(restored.style == FlightStyle.SWAY && !restored.inverted, "existing saves retain handling");
        var saved = FlightData.CODEC.encodeStart(ops, restored).getOrThrow();
        h.assertTrue(!saved.getAsJsonObject().has("stance"), "obsolete pose choices are dropped");
        var buf = Unpooled.buffer();
        try {
            restored.inverted = true;
            FlightData.STREAM_CODEC.encode(buf, restored);
            var other = FlightData.STREAM_CODEC.decode(buf);
            h.assertTrue(other.style == FlightStyle.SWAY && other.inverted, "observer sees handling and inversion");
        } finally { buf.release(); }
        h.succeed();
    }

    private static void reverseAim(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        for (FlightStyle style : FlightStyle.values()) {
            FlightBody body = new FlightBody();
            run(p, body, in(1, 0, 0, true, 0, 0, style), 70);
            run(p, body, in(-1, 0, 0, true, 0, 45, style), 45);
            h.assertTrue(body.vy > 0.1 && body.vz < -0.1 && body.surge == 0,
                    style + " brakes, then climbs backwards without sprinting: " + body.velocity());
            run(p, body, in(-1, 0, 0, false, 90, -45, style), 45);
            h.assertTrue(body.vy < -0.1 && body.vx > 0.1,
                    style + " reverses down and east when looking up and west: " + body.velocity());
        }
        h.succeed();
    }

    private static void manualBoost(GameTestHelper h) {
        FlightProfile profile = FlightProfile.of(FlightService.HERO);
        double sprint = FlightPhysics.maxSpeed(profile, true);
        double peak = ManualBoost.limit(profile);
        h.assertTrue(peak > sprint * 2, "a boost beats ordinary sprint speed");
        double previous = peak;
        for (int left = ManualBoost.BRAKE_TICKS; left >= 0; left--) {
            double next = ManualBoost.brakeSpeed(peak, sprint, left);
            h.assertTrue(next >= sprint && next <= previous, "deliberate braking tapers the boost");
            previous = next;
        }
        ServerPlayer p = player(h);
        FlightManager manager = FlightManager.INSTANCE;
        manager.toggleHero(p);
        p.setPos(p.getX(), p.getY() + 65, p.getZ());
        manager.tick(p);
        manager.command(p, new FlightPayloads.Command(AirAction.BOOM));
        for (int i = 0; i < 65; i++) {
            p.setPos(p.getX(), p.getY(), p.getZ() + peak);
            manager.tick(p);
        }
        h.assertTrue(manager.track(p).violations() == 0 && p.getAbilities().flying,
                "the server accepts maximum boost speed after the old timer expires");
        h.succeed();
    }

    private static void coastingCarve(GameTestHelper h) {
        FlightProfile profile = FlightProfile.of(FlightService.HERO);
        FlightBody body = new FlightBody();
        run(profile, body, in(1, 0, 0, false, 0, 0, FlightStyle.SWAY), 80);
        Vec3 course = body.velocity().normalize();
        run(profile, body, in(0, 0, 0, false, 117, -32, FlightStyle.SWAY), 20);
        h.assertTrue(course.dot(body.velocity().normalize()) > 0.9999, "free look holds the release heading");
        run(profile, body, in(0, 1, 0, false, 117, -32, FlightStyle.SWAY), 1);
        h.assertTrue(body.carve > 0 && body.carve < 0.3, "a first tap rolls in progressively");
        run(profile, body, in(0, 1, 0, false, 117, -32, FlightStyle.SWAY), 21);
        h.assertTrue(body.vx < -0.15 && body.bank > 10, "holding right bends the coasting path");
        run(profile, body, in(0, 0, 0, false, 117, -32, FlightStyle.SWAY), 30);
        h.assertTrue(body.carve < 0.001, "releasing rolls out onto the new heading");
        h.succeed();
    }

    private static void boostSteering(GameTestHelper h) {
        FlightProfile profile = FlightProfile.of(FlightService.HERO);
        for (FlightStyle style : FlightStyle.values()) {
            Vec3 course = new Vec3(0, -1, 0);
            var climb = in(1, 0, 0, false, 0, -90, style);
            double speed = ManualBoost.limit(profile);
            Vec3 diverted = ManualBoost.steer(profile, course, in(0, 1, 0, false, 0, 90, style), 1, speed);
            h.assertTrue(diverted.x < -0.02 && diverted.y < -0.98, "right input steers out of a vertical dive");
            for (int i = 0; i < 65; i++) {
                Vec3 next = ManualBoost.steer(profile, course, climb, 0, speed);
                h.assertTrue(Math.abs(next.length() - 1) < 1e-6 && next.dot(course) > 0.98,
                        "boost changes heading in bounded arcs at constant speed");
                course = next;
            }
            h.assertTrue(course.y > 0.99, "a vertical U-turn exits through the opposite pole in " + style);
            Vec3 coast = ManualBoost.steer(profile, course, in(0, 0, 0, false, 84, 31, style), 0, speed);
            h.assertTrue(coast.distanceToSqr(course) < 1e-12, "looking around holds boost course");
        }
        h.succeed();
    }

    private static void loopPoles(GameTestHelper h) {
        for (float step : new float[]{10, -10}) {
            FlightAim aim = new FlightAim(37, 4);
            for (int i = 0; i < 36; i++) {
                FlightAim next = aim.turn(0, step);
                FlightAim folded = FlightAim.unfold(next.vanillaYaw(), next.vanillaPitch(), next.inverted());
                FlightAim mid = aim.interpolate(folded, 0.5f);
                h.assertTrue(mid.yaw() == 37 && Math.abs(Mth.wrapDegrees(mid.pitch() - aim.pitch()) - step / 2) < 0.01,
                        "rendered pitch stays continuous through both poles and the angle wrap");
                aim = folded;
            }
            h.assertTrue(!aim.inverted() && aim.pitch() == 4, "a full loop returns to the opening orientation");
        }
        h.succeed();
    }

    private static void steadyCruise(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        // look 30 degrees down toward the west: Superman steering follows the camera in all three axes
        run(p, b, in(1, 0, 0, false, 90, 30, FlightStyle.STEADY), 60);
        double s = b.speed();
        h.assertTrue(Math.abs(s - p.cruise()) < p.cruise() * 0.03, "steady flight settles at cruise speed, got " + s);
        Vec3 dir = b.velocity().normalize();
        h.assertTrue(dir.x < -0.8 && dir.y < -0.4 && Math.abs(dir.z) < 0.05, "the path follows the look (west and down), got " + dir);
        h.succeed();
    }

    private static void hoverSettles(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        run(p, b, in(1, 0, 0, false, 0, 0, FlightStyle.STEADY), 40);
        run(p, b, FlightInput.IDLE, 40);
        h.assertTrue(b.horizontalSpeed() < 0.01, "letting go settles into a hover, still moving " + b.horizontalSpeed());
        h.assertTrue(Math.abs(b.vy) < 0.012, "a hover only breathes, vy " + b.vy);
        h.succeed();
    }

    private static void surgeRamps(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        h.assertTrue(p.canSurge(), "Sorcery flight can surge");
        FlightBody b = new FlightBody();
        run(p, b, in(1, 0, 0, false, 0, 0, FlightStyle.STEADY), 40);
        double last = b.speed();
        boolean monotonic = true;
        for (int i = 0; i < 80; i++) {
            FlightPhysics.step(p, b, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 0.75);
            if (b.speed() < last - 1e-6) monotonic = false;
            last = b.speed();
            if (b.speed() > FlightPhysics.maxSpeed(p, true) + 1e-6) h.fail("the surge passed the physical cap: " + b.speed());
        }
        h.assertTrue(monotonic, "the surge only speeds up while held");
        h.assertTrue(b.speed() > p.surge() * 0.95 && b.speed() <= FlightPhysics.maxSpeed(p, true), "the surge reaches its top speed, got " + b.speed());
        double early = b.speed();
        run(p, b, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 100);
        h.assertTrue(b.speed() > early + 0.15 && b.speed() <= FlightConfig.get(FlightConfig.SPEED_LIMIT),
                "sustained sprint builds beyond the initial burst within the server limit");
        run(p, b, FlightInput.IDLE, 22);
        h.assertTrue(b.sustained == 0, "releasing thrust sheds the sustained charge");
        // reaching it takes more than a second: weight, not a snap
        FlightBody b2 = new FlightBody();
        run(p, b2, in(1, 0, 0, false, 0, 0, FlightStyle.STEADY), 40);
        run(p, b2, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 20);
        h.assertTrue(b2.speed() < p.surge() * 0.9, "one second in, the surge is still building: " + b2.speed());
        h.succeed();
    }

    private static void sonicCrossings(GameTestHelper h) {
        var profile = FlightProfile.of(FlightService.HERO);
        var body = new FlightBody();
        var meter = new SonicPower.Meter();
        var crossed = new ArrayList<SonicPower>();
        for (int i = 0; i < 260; i++) {
            FlightPhysics.step(profile, body, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 0.75);
            var power = meter.update(body.speed(), 1, profile.surge(), true, true);
            if (power != SonicPower.CRUISE) crossed.add(power);
        }
        h.assertTrue(crossed.equals(List.of(SonicPower.FIRST, SonicPower.SECOND, SonicPower.THIRD)),
                "a normal sprint should cross each band once: " + crossed);
        h.succeed();
    }

    private static void sonicRearm(GameTestHelper h) {
        var meter = new SonicPower.Meter();
        int crossings = 0;
        for (int i = 0; i < 32; i++) {
            // Four movement packets can arrive in the same server tick.
            int moves = i % 3 + 1;
            var power = meter.update(moves, moves, 1, true, true);
            if (power != SonicPower.CRUISE) {
                crossings++;
                h.assertTrue(power == SonicPower.FIRST, "lag must not inflate the boom");
            }
        }
        h.assertTrue(crossings == 1, "sustained speed must not repeat a boom");
        for (int i = 0; i < 12; i++) meter.update(0.5, 1, 1, false, true);
        crossings = 0;
        for (int i = 0; i < 12; i++) {
            var power = meter.update(1.0, 1, 1, true, true);
            if (power == SonicPower.FIRST) crossings++;
        }
        h.assertTrue(crossings == 1, "braking rearms the first band");
        meter.reset();
        for (int i = 0; i < 12; i++) h.assertTrue(meter.update(2, 1, 1, false, true) == SonicPower.CRUISE,
                "unpowered motion cannot trigger a crossing");
        h.succeed();
    }

    private static void surgeArcs(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        run(p, b, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 100);
        float heading0 = FlightBody.headingOf(b.velocity(), 0);
        double before = b.speed();
        h.assertTrue(FlightPhysics.turnRate(p, before) < p.turn() * 0.8, "a surge turns slower than a cruise");
        // snap the look 90 degrees right: at surge speed the path may only bend at the (reduced) turn rate
        FlightPhysics.step(p, b, in(1, 0, 0, true, 90, 0, FlightStyle.STEADY), 0.75);
        float turned = Mth.wrapDegrees(FlightBody.headingOf(b.velocity(), 0) - heading0);
        double allowed = FlightPhysics.turnRate(p, Math.min(before, b.speed())) + 0.01;
        h.assertTrue(turned > 0 && turned <= allowed, "one tick bends the path " + turned + " degrees (allowed " + allowed + ")");
        int ticks = 0;
        while (Math.abs(Mth.wrapDegrees(FlightBody.headingOf(b.velocity(), 0) - 90)) > 2 && ticks < 200) {
            FlightPhysics.step(p, b, in(1, 0, 0, true, 90, 0, FlightStyle.STEADY), 0.75);
            ticks++;
        }
        h.assertTrue(ticks > 15 && ticks < 120, "a surging 90 degree turn draws an arc, not a snap: " + ticks + " ticks");
        h.succeed();
    }

    private static void slowSources(GameTestHelper h) {
        for (ResourceLocation id : List.of(FlightService.LEVITATION, FlightService.LICH)) {
            FlightProfile p = FlightProfile.of(id);
            h.assertTrue(!p.canSurge(), id + " cannot surge");
            FlightBody b = new FlightBody();
            run(p, b, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 120);
            h.assertTrue(b.speed() <= p.cruise() * 1.01, id + " stays at cruise even with sprint held: " + b.speed());
        }
        h.assertTrue(FlightProfile.of(FlightService.LICH).cruise() < FlightProfile.of(FlightService.HERO).cruise(), "the lich drifts slower than a sorcerer flies");
        h.succeed();
    }

    private static void swayMomentum(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        run(p, b, in(1, 0, 0, false, 0, 0, FlightStyle.SWAY), 60);
        double cruise = b.speed();
        run(p, b, in(0, 0, 0, false, 0, 0, FlightStyle.SWAY), 40);
        h.assertTrue(b.speed() > cruise * 0.7, "letting go in sway glides on: " + b.speed() + " of " + cruise);
        FlightBody dive = b.copy();
        run(p, dive, in(1, 0, 0, false, 0, 60, FlightStyle.SWAY), 40);
        FlightBody climb = b.copy();
        run(p, climb, in(1, 0, 0, false, 0, -60, FlightStyle.SWAY), 40);
        h.assertTrue(dive.speed() > climb.speed() + 0.1, "a dive gains speed a climb spends: dive " + dive.speed() + ", climb " + climb.speed());
        h.assertTrue(dive.speed() <= FlightPhysics.maxSpeed(p, true), "even a dive stays inside the cap");
        FlightBody brake = b.copy();
        run(p, brake, in(-1, 0, 0, false, 0, 0, FlightStyle.SWAY), 40);
        h.assertTrue(brake.vz < -0.12, "Fluent brakes into reverse once the back key is held: " + brake.vz);
        h.succeed();
    }

    private static void glideEnergy(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.GLIDE);
        Random r = new Random(7);
        FlightBody b = new FlightBody();
        b.vy = -0.3;
        double height = 0;
        double e = 0.5 * b.speed() * b.speed();
        for (int i = 0; i < 600; i++) {
            float pitch = (float) (r.nextDouble() * 130 - 60);
            FlightPhysics.step(p, b, in(0, 0, 0, false, r.nextFloat() * 360, pitch, FlightStyle.STEADY), 0.75);
            height += b.vy;
            double now = 0.5 * b.speed() * b.speed() + FlightPhysics.GRAVITY * height;
            if (now > e + 1e-6) h.fail("the glide gained energy at tick " + i + ": " + e + " -> " + now);
            e = now;
        }
        h.succeed();
    }

    private static void bankSigns(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.BAT);
        FlightBody right = new FlightBody();
        run(p, right, in(1, 0, 0, false, 0, 0, FlightStyle.STEADY), 40);
        FlightBody left = right.copy();
        for (int i = 0; i < 25; i++) {
            FlightPhysics.step(p, right, in(1, 0, 0, false, i * 6f, 0, FlightStyle.STEADY), 0.75);
            FlightPhysics.step(p, left, in(1, 0, 0, false, -i * 6f, 0, FlightStyle.STEADY), 0.75);
        }
        h.assertTrue(right.bank > 10, "turning right banks right (positive): " + right.bank);
        h.assertTrue(left.bank < -10, "turning left banks left (negative): " + left.bank);
        h.assertTrue(Math.abs(right.bank) <= p.bankMax() + 8, "the bank stays near its limit: " + right.bank);
        FlightBody level = right.copy();
        run(p, level, in(1, 0, 0, false, 144, 0, FlightStyle.STEADY), 60);
        h.assertTrue(Math.abs(level.bank) < 3, "flying straight rolls level again: " + level.bank);
        h.succeed();
    }

    private static void takeoffBeat(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody hop = new FlightBody();
        hop.takeoff = 0;
        FlightPhysics.step(p, hop, FlightInput.IDLE, 0.75);
        h.assertTrue(hop.vy < 0, "a gather started mid-hop settles back to the ground first: " + hop.vy);
        FlightBody b = new FlightBody();
        b.takeoff = 0;
        b.grounded = true;
        double rise = 0;
        for (int i = 0; i < FlightPhysics.TAKEOFF_WINDUP; i++) {
            FlightPhysics.step(p, b, FlightInput.IDLE, 0.75);
            h.assertTrue(b.vy < 0.05, "the wind-up gathers, it does not leap (tick " + i + ")");
            rise += b.vy;
        }
        FlightPhysics.step(p, b, FlightInput.IDLE, 0.75);
        h.assertTrue(Math.abs(b.vy - 0.75) < 1e-6, "the launch fires at full strength: " + b.vy);
        rise += b.vy;
        for (int i = 0; i < 40; i++) {
            FlightPhysics.step(p, b, FlightInput.IDLE, 0.75);
            rise += b.vy;
        }
        h.assertTrue(b.takeoff == -1, "the takeoff beat ends");
        h.assertTrue(rise > 2.5 && rise < 5.5, "a takeoff lifts about three to four blocks, got " + rise);
        h.succeed();
    }

    private static void leanReads(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        h.assertTrue(FlightPhysics.lean(p, 0, 0, 0) < 15, "a hover stands upright");
        h.assertTrue(FlightPhysics.lean(p, 0, p.climb(), 0) < 15, "rising on the jump key stays upright");
        float cruise = FlightPhysics.lean(p, 0, 0, p.cruise());
        h.assertTrue(cruise > 80 && cruise < 100, "level cruise lies flat: " + cruise);
        h.assertTrue(FlightPhysics.lean(p, 0, -1.2, 0.5) > 130, "a fast dive goes head first");
        h.assertTrue(FlightPhysics.lean(p, 0, 1.2, 0.2) < 30, "a surge straight up stands tall, fist first");
        h.succeed();
    }

    /** The server's per-tick allowance must cover anything the client's physics can do, or a fair flier is put back. */
    private static void envelopeCovers(GameTestHelper h) {
        Random r = new Random(11);
        for (ResourceLocation id : ALL) {
            FlightProfile p = FlightProfile.of(id);
            if (!p.powered()) continue;
            FlightBody b = new FlightBody();
            for (int i = 0; i < 1500; i++) {
                if (i % 7 == 0 && r.nextInt(30) == 0) b.takeoff = 0;
                FlightInput fi = in(r.nextInt(3) - 1, r.nextInt(3) - 1, r.nextInt(3) - 1, r.nextBoolean(), r.nextFloat() * 360,
                        r.nextFloat() * 180 - 90, r.nextBoolean() ? FlightStyle.SWAY : FlightStyle.STEADY);
                FlightPhysics.step(p, b, fi, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH));
                double allowed = b.takeoff >= 0 ? FlightPhysics.takeoffCap(p, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH))
                        : FlightPhysics.maxSpeed(p, true);
                if (b.speed() > allowed + 1e-6) h.fail(id + " moved " + b.speed() + " a tick, over its allowance " + allowed);
            }
        }
        h.succeed();
    }

    // ------------------------------------------------------------------ server rules

    private static ServerPlayer player(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer p = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "hero-flier"), ClientInformation.createDefault());
        GameType.SURVIVAL.updatePlayerAbilities(p.getAbilities());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, p, CommonListenerCookie.createInitial(p.getGameProfile(), false));
        p.setPos(helper.absoluteVec(new Vec3(0.5, 20, 0.5)));
        return p;
    }

    private static void grantsAndPriority(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightService f = FlightManager.INSTANCE;
        h.assertTrue(!p.mayFly(), "a survival player cannot fly");
        f.grant(p, FlightService.LEVITATION, 200);
        h.assertTrue(p.mayFly(), "a grant lets the player fly");
        h.assertTrue(FlightService.LEVITATION.equals(f.source(p).orElse(null)), "the levitation flies them");
        f.grant(p, FlightService.BAT, 0);
        h.assertTrue(FlightService.BAT.equals(f.source(p).orElse(null)), "Bat Form outranks a levitation");
        f.revoke(p, FlightService.BAT);
        h.assertTrue(FlightService.LEVITATION.equals(f.source(p).orElse(null)), "the levitation takes over again");
        f.grant(p, FlightService.GLIDE, 0);
        h.assertTrue(FlightService.LEVITATION.equals(f.source(p).orElse(null)), "a glide never outranks powered flight");
        f.revoke(p, FlightService.LEVITATION);
        h.assertTrue(FlightService.GLIDE.equals(f.source(p).orElse(null)), "only the glide is left");
        h.assertTrue(!p.mayFly(), "a glide alone gives no creative flight");
        f.revoke(p, FlightService.GLIDE);
        h.assertTrue(f.source(p).isEmpty() && !p.mayFly(), "no grants, no flight");
        h.succeed();
    }

    private static void heldGrantExpires(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightService f = FlightManager.INSTANCE;
        f.grant(p, FlightService.HERO, 0);
        long start = h.getLevel().getGameTime();
        h.runAfterDelay(FlightService.HELD_TICKS + 2, () -> {
            FlightManager.INSTANCE.tick(p);
            h.assertTrue(h.getLevel().getGameTime() - start > FlightService.HELD_TICKS, "time passed");
            h.assertTrue(f.source(p).isEmpty(), "a held grant nobody renews runs out");
            h.assertTrue(!p.mayFly(), "and its flight with it");
            h.succeed();
        });
    }

    private static void endFades(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightService f = FlightManager.INSTANCE;
        f.grant(p, FlightService.HERO, 200);
        f.takeOff(p);
        h.assertTrue(p.getAbilities().flying, "takeOff lifts the player into flight");
        p.setOnGround(false);
        f.revoke(p, FlightService.HERO);
        h.assertTrue(!p.getAbilities().flying, "the end of the grant ends the flight");
        h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING), "a flier whose flight ends in mid-air comes down gently");
        h.succeed();
    }

    private static void fly(ServerPlayer p, ResourceLocation src) {
        FlightManager.INSTANCE.grant(p, src, 2000);
        FlightManager.INSTANCE.takeOff(p);
        p.setOnGround(false);
        FlightManager.INSTANCE.tick(p);
    }

    private static void checkPassesFair(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.HERO);
        FlightProfile prof = FlightProfile.of(FlightService.HERO);
        Vec3 start = p.position();
        // thirty ticks of a fair cruise, in lag bursts of three moves then two silent ticks
        Vec3 pos = start;
        for (int i = 0; i < 30; i++) {
            if (i % 5 < 3) {
                pos = pos.add(prof.cruise() * (i % 5 == 0 ? 1.0 : 1.6), 0, 0);
                p.setPos(pos);
            }
            FlightManager.INSTANCE.tick(p);
            h.assertTrue(p.position().distanceTo(pos) < 1e-6, "a fair (if lag-bunched) cruise is never put back (tick " + i + ")");
        }
        FlightManager.Track t = FlightManager.INSTANCE.track(p);
        h.assertTrue(t != null && t.violations() == 0, "and counts no violation");
        h.succeed();
    }

    private static void checkPutsBack(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.LICH);
        Vec3 fair = p.position();
        FlightManager.INSTANCE.tick(p);
        Vec3 pos = fair;
        boolean putBack = false;
        for (int i = 0; i < 20 && !putBack; i++) {
            pos = pos.add(3.0, 0, 0); // six times the lich's cruise, every tick
            p.setPos(pos);
            FlightManager.INSTANCE.tick(p);
            if (p.position().x < pos.x - 1.0) putBack = true;
        }
        h.assertTrue(putBack, "a client flying far faster than its flight allows is put back");
        FlightManager.Track t = FlightManager.INSTANCE.track(p);
        h.assertTrue(t != null && t.violations() > 0, "and the server counts it");
        h.succeed();
    }

    private static void noFallWhileFlying(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.BAT);
        p.fallDistance = 30;
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(p.fallDistance == 0, "a flier builds no fall distance");
        FlightData d = FlightManager.data(p);
        h.assertTrue(d.airborne && FlightService.BAT.equals(d.source), "the synced state shows an airborne bat");
        h.succeed();
    }

    private static void teleports(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.HERO);
        FlightManager.INSTANCE.tick(p);
        Vec3 fair = p.position();
        // a client that jumps 40 blocks in one tick is not trusted for the jump's length
        p.setPos(fair.add(40, 0, 0));
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(p.position().distanceTo(fair) < 1e-6, "a long jump the server did not make is put back");
        // a teleport the server makes is its own move
        Vec3 dest = fair.add(0, 0, 40);
        p.connection.teleport(dest.x, dest.y, dest.z, p.getYRot(), p.getXRot());
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(p.position().distanceTo(dest) < 1e-6, "a server teleport is trusted");
        h.succeed();
    }

    private static void flagIgnored(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.LICH);
        // a client that says it stopped flying while it hangs in the air is still held to the flight's speed
        p.getAbilities().flying = false;
        Vec3 pos = p.position();
        boolean putBack = false;
        for (int i = 0; i < 20 && !putBack; i++) {
            pos = pos.add(3.0, 0, 0);
            p.setPos(pos);
            FlightManager.INSTANCE.tick(p);
            if (p.position().x < pos.x - 1.0) putBack = true;
        }
        h.assertTrue(putBack, "dropping the flying flag in mid-air does not switch the check off");
        h.succeed();
    }

    private static void glideHeld(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightManager.INSTANCE.grant(p, FlightService.GLIDE, 2000);
        p.setOnGround(false);
        // sneaking (so the server does not count it as a glide) while racing level at two blocks a tick, sinking a hair
        p.setShiftKeyDown(true);
        FlightManager.INSTANCE.tick(p);
        Vec3 pos = p.position();
        boolean putBack = false;
        // the energy of a 2 block a tick glide (about 25 blocks of height) is spent within a few seconds by the drag
        for (int i = 0; i < 160 && !putBack; i++) {
            pos = pos.add(2.0, -0.04, 0);
            p.setPos(pos);
            FlightManager.INSTANCE.tick(p);
            if (p.position().x < pos.x - 1.0) putBack = true;
        }
        h.assertTrue(putBack, "a glide grant cannot carry a level sprint through the air, sneaking or not");
        h.succeed();
    }

    /** Use the same server action as the H key, in survival, with no item, permission or talent. */
    private static void heroToggle(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightManager manager = FlightManager.INSTANCE;
        manager.toggleHero(p);
        h.assertTrue(p.mayFly() && p.getAbilities().flying && manager.granted(p, FlightService.HERO), "H starts hero flight");
        manager.toggleHero(p);
        h.assertTrue(manager.granted(p, FlightService.HERO), "duplicate input in the same tick is ignored");
        h.runAfterDelay(45, () -> {
            manager.tick(p);
            h.assertTrue(manager.granted(p, FlightService.HERO), "the power stays active beyond a held grant");
            manager.toggleHero(p);
            h.assertTrue(!p.mayFly() && !p.getAbilities().flying, "set-down returns survival movement");
            h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING), "set-down in the air catches the player");
            h.succeed();
        });
    }

    private static void compactTunnel(GameTestHelper h) {
        for (int x = 0; x < 6; x++) {
            h.setBlock(new BlockPos(x, 22, 1), Blocks.STONE);
            if (x < 1 || x > 4) continue;
            h.setBlock(new BlockPos(x, 23, 1), Blocks.STONE);
            h.setBlock(new BlockPos(x, 25, 1), Blocks.STONE);
            h.setBlock(new BlockPos(x, 24, 0), Blocks.STONE);
            h.setBlock(new BlockPos(x, 24, 2), Blocks.STONE);
        }
        ServerPlayer p = player(h);
        Vec3 start = h.absoluteVec(new Vec3(0.5, 24.03, 1.5));
        p.setPos(start.x, start.y, start.z);
        FlightManager manager = FlightManager.INSTANCE;
        h.assertTrue(p.getBbHeight() > 1.7f, "ordinary players have vanilla standing height");
        p.move(MoverType.SELF, new Vec3(1, 0, 0));
        h.assertTrue(p.getX() < start.x + 0.4, "standing height is blocked by the upper wall");
        p.setPos(start.x, start.y, start.z);
        manager.toggleHero(p);
        h.assertTrue(FlightHitbox.compact(p) && p.getBbHeight() <= 1 && p.getEyeHeight() < p.getBbHeight(),
                "the server applies the compact box and eye height on takeoff");
        var swept = p.getBoundingBox().expandTowards(2, 0, 0);
        var blocks = new ArrayList<>();
        for (var shape : p.level().getBlockCollisions(p, swept)) blocks.add(shape.bounds());
        h.assertTrue(blocks.isEmpty(), "compact box fits at entrance: " + blocks);
        p.move(MoverType.SELF, new Vec3(2, 0, 0));
        h.assertTrue(p.getX() > start.x + 1.99 && Math.abs(p.getY() - start.y) < 1e-6,
                "the player flies through the 1x1 gap, moved " + p.position().subtract(start) + " using " + p.getBoundingBox());
        manager.setDown(p, FlightService.HERO);
        h.assertTrue(!FlightHitbox.compact(p) && p.getPose() == Pose.SWIMMING
                        && p.level().noCollision(p, p.getBoundingBox()),
                "releasing power inside the gap safely restores vanilla crawling");
        p.move(MoverType.SELF, new Vec3(3, 0, 0));
        p.setPose(Pose.STANDING);
        h.assertTrue(p.getX() > start.x + 4.99 && p.getBbHeight() > 1.7f,
                "outside the gap the player can stand again");
        h.succeed();
    }

    private static void hungerLocksSurge(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.HERO);
        p.getFoodData().setFoodLevel(6);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(FlightManager.data(p).surgeLocked && p.getAbilities().flying, "low food locks surge and preserves flight");
        p.getFoodData().setFoodLevel(7);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(!FlightManager.data(p).surgeLocked, "eating restores surge");
        h.succeed();
    }

    private static void knockback(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        FlightInput north = in(1, 0, 0, false, 0, 0, FlightStyle.STEADY);
        run(p, b, north, 60);
        float bank0 = b.bank;
        // flying south (+z) at yaw 0; a push toward +x is a push to the flier's left
        FlightPhysics.knock(b, new Vec3(0.8, 0.2, 0));
        h.assertTrue(b.stagger > 0, "a blow staggers the flier");
        double x = 0;
        float minBank = 0;
        for (int i = 0; i < 10; i++) {
            FlightPhysics.step(p, b, north, 0.75);
            x += b.vx;
            minBank = Math.min(minBank, b.bank);
        }
        h.assertTrue(x > 2.0, "the blow carries the flier off its line, not a nudge: " + x + " blocks sideways");
        h.assertTrue(minBank < bank0 - 5, "the body rolls with the push: " + minBank);
        run(p, b, north, 60);
        h.assertTrue(Math.abs(b.vx) < 0.02 && b.stagger == 0, "and the flier recovers its course: vx " + b.vx);
        h.succeed();
    }

    /** A long glide dive traded into a pull-up climbs well above where a level glide would sink to (elytra feel). */
    private static void glideZoom(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.GLIDE);
        FlightBody b = new FlightBody();
        b.vy = -0.3;
        run(p, b, in(0, 0, 0, false, 0, 50, FlightStyle.STEADY), 60);
        double speed = b.speed();
        h.assertTrue(speed > 1.0, "a 50 degree dive builds speed: " + speed);
        // the pull-up first rounds out the dive, then climbs: measure the zoom from the bottom of the curve
        double height = 0, trough = 0, zoom = 0;
        for (int i = 0; i < 80; i++) {
            FlightPhysics.step(p, b, in(0, 0, 0, false, 0, -35, FlightStyle.STEADY), 0.75);
            height += b.vy;
            trough = Math.min(trough, height);
            zoom = Math.max(zoom, height - trough);
        }
        h.assertTrue(zoom > 9, "pulling up from the dive zooms the glider up " + zoom + " blocks");
        h.assertTrue(b.speed() < speed * 0.6, "and the climb bleeds the speed it bought: " + b.speed());
        // a level look settles into a gentle descent near 8 to 1, and a dive tops out
        FlightBody level = new FlightBody();
        level.vz = 0.8;
        double drop = 0, run = 0;
        for (int i = 0; i < 200; i++) {
            FlightPhysics.step(p, level, in(0, 0, 0, false, 0, 0, FlightStyle.STEADY), 0.75);
            drop -= level.vy;
            run += level.horizontalSpeed();
        }
        h.assertTrue(run / drop > 6 && run / drop < 12, "a level glide sinks gently: " + run / drop + " to 1");
        FlightBody fall = new FlightBody();
        run(p, fall, in(0, 0, 0, false, 0, 70, FlightStyle.STEADY), 200);
        h.assertTrue(fall.speed() < 2.4, "even a steep dive tops out: " + fall.speed());
        h.succeed();
    }

    /** Each source's handling comes from data, and reaches the physics. */
    private static void profilesLoad(GameTestHelper h) {
        h.assertTrue(FlightProfiles.feel(FlightService.BAT) != FlightFeel.DEFAULT, "Bat Form has its own flight profile");
        h.assertTrue(FlightProfiles.feel(FlightService.BAT).flaps(), "and it flaps");
        h.assertTrue(!FlightProfiles.feel(FlightService.GLIDE).powered(), "the cloak's glide is unpowered");
        FlightProfile lev = FlightProfile.of(FlightService.LEVITATION);
        h.assertTrue(lev.leanMax() <= 25f, "a levitation stays near upright: lean_max " + lev.leanMax());
        h.assertTrue(FlightPhysics.lean(lev, 0, 0, lev.cruise()) <= lev.leanMax() + 1e-3, "and the lean obeys it");
        h.assertTrue(FlightProfile.of(FlightService.BAT).turn() > FlightProfile.of(FlightService.LICH).turn(), "a bat turns tighter than the lich");
        h.succeed();
    }

    /** The coach fits a 320 by 240 GUI with the longest real key names, wrapped, and clear of the action bar. */
    private static void coachFits(GameTestHelper h) {
        // the vanilla font is about 6 pixels a character for these words; measure a little wide to be safe
        ToIntFunction<String> width = str -> str.length() * 6 + 1;
        CoachLayout.Wrapper wrap = (text, max) -> CoachLayout.greedy(text, max, width);
        List<String[]> lessons = List.of(
                new String[]{"Mouse", "Look to steer"}, new String[]{"W", "Fly where you look"},
                new String[]{"Space / Left Shift", "Rise and sink"}, new String[]{"Left Control", "Surge"}, new String[]{"G", "Sway"});
        for (int w : new int[]{320, 427, 480}) {
            int hgt = w * 3 / 4;
            List<String[]> all = new ArrayList<>(lessons);
            List<CoachLayout.Placed> placed = CoachLayout.layout(all, w, hgt, width, wrap);
            for (CoachLayout.Placed c : placed) {
                h.assertTrue(c.x() >= CoachLayout.MARGIN && c.x() + c.width() <= w - CoachLayout.MARGIN, "chip " + c.key() + " fits " + w + " wide");
                for (String l : c.lines()) {
                    h.assertTrue(CoachLayout.PAD + width.applyAsInt(c.key()) + CoachLayout.KEY_GAP + width.applyAsInt(l) <= c.width(), "its words fit inside it");
                }
            }
            CoachLayout.Placed last = placed.get(placed.size() - 1);
            h.assertTrue(last.y() + last.height() <= hgt - CoachLayout.ACTION_BAR, "even all five chips stay clear of the action bar at " + w);
        }
        h.succeed();
    }

    /**
     * A server running at 10 ticks a second still lets an honest surge through: the client flies twice as far per
     * server tick, and the allowance follows real time. At full speed the same moves would be put back.
     */
    private static void lagSurge(GameTestHelper h) {
        LongSupplier real = FlightManager.clock;
        long[] now = {1_000_000_000L};
        try {
            FlightManager.clock = () -> now[0];
            ServerPlayer p = player(h);
            fly(p, FlightService.ASTRAL);
            FlightProfile prof = FlightProfile.of(FlightService.ASTRAL);
            double perClientTick = Math.min(prof.surge(), FlightConfig.get(FlightConfig.SPEED_LIMIT)) * 0.97;
            Vec3 pos = p.position();
            for (int i = 0; i < 60; i++) {
                now[0] += 100_000_000L; // 100 ms a server tick
                pos = pos.add(perClientTick * 2, 0, 0);
                p.setPos(pos);
                FlightManager.INSTANCE.tick(p);
                h.assertTrue(p.position().distanceTo(pos) < 1e-6, "an honest surge on a 10 TPS server is never put back (tick " + i + ")");
            }
            // the same moves on a server keeping time would be twice the flight's speed: put back
            ServerPlayer q = player(h);
            fly(q, FlightService.ASTRAL);
            Vec3 qpos = q.position();
            boolean putBack = false;
            for (int i = 0; i < 40 && !putBack; i++) {
                now[0] += 50_000_000L;
                qpos = qpos.add(perClientTick * 2, 0, 0);
                q.setPos(qpos);
                FlightManager.INSTANCE.tick(q);
                if (q.position().x < qpos.x - 1.0) putBack = true;
            }
            h.assertTrue(putBack, "but twice the speed on a server keeping time is put back");
        } finally {
            FlightManager.clock = real;
        }
        h.succeed();
    }

    /** A strip of stone under the test, and a mock player standing on it. */
    private static ServerPlayer onGround(GameTestHelper h) {
        for (int x = -1; x <= 12; x++) h.setBlock(new BlockPos(x, 1, 0), Blocks.STONE);
        ServerPlayer p = player(h);
        p.setPos(h.absoluteVec(new Vec3(0.5, 2, 0.5)));
        p.setOnGround(true);
        return p;
    }

    /** Wearing the bat-wing cloak, an ordinary jump never turns into a glide (no glide physics, no landing beat). */
    private static void cloakJump(GameTestHelper h) {
        ServerPlayer p = onGround(h);
        FlightManager.INSTANCE.grant(p, FlightService.GLIDE, 2000);
        FlightManager.INSTANCE.tick(p);
        Vec3 base = p.position();
        // a vanilla jump: 0.42 up, then gravity and drag, about 12 ticks in the air
        double vy = 0.42, y = 0;
        for (int i = 0; i < 14; i++) {
            y = Math.max(0, y + vy);
            vy = (vy - 0.08) * 0.98;
            p.setPos(base.add(0.2 * i, y, 0));
            p.setOnGround(y <= 0 && i > 0);
            FlightManager.INSTANCE.tick(p);
            h.assertTrue(!FlightManager.data(p).airborne, "a jump in the cloak is not a glide (tick " + i + ")");
        }
        h.succeed();
    }

    /** A levitation that ends 40 blocks up keeps the caster falling slowly all the way down, not for a moment. */
    private static void highEndSafe(GameTestHelper h) {
        ServerPlayer p = player(h);
        p.setPos(h.absoluteVec(new Vec3(0.5, 40, 0.5)));
        FlightManager.INSTANCE.grant(p, FlightService.LEVITATION, 200);
        FlightManager.INSTANCE.takeOff(p);
        p.setOnGround(false);
        FlightManager.INSTANCE.tick(p);
        FlightManager.INSTANCE.revoke(p, FlightService.LEVITATION);
        h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING), "the end of the levitation catches the caster");
        // long after a short Slow Falling would have worn off, still in the air: it is renewed
        p.removeEffect(MobEffects.SLOW_FALLING);
        p.fallDistance = 25;
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING) && p.fallDistance == 0, "and keeps catching them until they land");
        p.setOnGround(true);
        FlightManager.INSTANCE.tick(p);
        FlightManager.Track t = FlightManager.INSTANCE.track(p);
        h.assertTrue(t == null || !t.fading(), "touching down ends the slow fall's watch");
        h.succeed();
    }

    /** A timed flight and a draining upkeep tell the flier, a few seconds out, when they end. */
    private static void timedWarns(GameTestHelper h) {
        ServerPlayer p = player(h);
        FlightManager.INSTANCE.grant(p, FlightService.LEVITATION, 400);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(FlightManager.data(p).endsAt == 0, "no warning while the flight has long to run");
        FlightManager.INSTANCE.revoke(p, FlightService.LEVITATION);
        FlightManager.INSTANCE.grant(p, FlightService.LEVITATION, 30);
        FlightManager.INSTANCE.tick(p);
        long end = FlightManager.data(p).endsAt;
        h.assertTrue(end > h.getLevel().getGameTime(), "a timed flight in its last seconds warns: ends at " + end);
        ServerPlayer q = player(h);
        FlightManager.INSTANCE.grant(q, FlightService.BAT, 0);
        FlightManager.INSTANCE.warn(q, 40);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt > 0, "an upkeep about to run dry warns through the same channel");
        FlightManager.INSTANCE.warn(q, 0);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt == 0, "and a cleared warning goes away");
        h.succeed();
    }

    // ------------------------------------------------------------------ round three

    /** A source may pass its whole remaining time every tick: the warning waits until that falls inside the window. */
    private static void longWarnWaits(GameTestHelper h) {
        ServerPlayer q = player(h);
        FlightManager.INSTANCE.grant(q, FlightService.LICH, 0);
        FlightManager.INSTANCE.warn(q, 400);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt == 0, "twenty seconds out is not a warning yet");
        FlightManager.INSTANCE.warn(q, FlightConfig.get(FlightConfig.WARN_TICKS) - 5);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt > 0, "inside the window it warns");
        h.succeed();
    }

    /**
     * Grants are not saved: a flier who logs back in mid-air falls slowly until they land. A player who was only
     * falling when they logged out gets nothing (a relog is not a way out of fall damage).
     */
    private static void relogMidair(GameTestHelper h) {
        ServerPlayer faller = player(h);
        faller.setPos(h.absoluteVec(new Vec3(0.5, 30, 0.5)));
        faller.setOnGround(false);
        faller.fallDistance = 20;
        FlightManager.INSTANCE.onLogout(faller);
        FlightManager.INSTANCE.onLogin(faller);
        h.assertTrue(!faller.hasEffect(MobEffects.SLOW_FALLING) && faller.fallDistance == 20, "an ordinary fall is not caught by a relog");
        ServerPlayer p = player(h);
        p.setPos(h.absoluteVec(new Vec3(0.5, 30, 0.5)));
        fly(p, FlightService.HERO);
        FlightManager.INSTANCE.onLogout(p);
        FlightManager.INSTANCE.revoke(p, FlightService.HERO);
        p.removeEffect(MobEffects.SLOW_FALLING);
        p.getAbilities().flying = false;
        FlightManager.INSTANCE.onLogin(p);
        h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING), "a flier logging back in over a drop starts a slow fall");
        p.removeEffect(MobEffects.SLOW_FALLING);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(p.hasEffect(MobEffects.SLOW_FALLING), "and keeps it up while in the air");
        ServerPlayer g = onGround(h);
        g.getPersistentData().putBoolean("axthers_heros_flight_owed_safe_fall", true);
        FlightManager.INSTANCE.onLogin(g);
        h.assertTrue(!g.hasEffect(MobEffects.SLOW_FALLING), "a flier who logs in on the ground is left alone");
        h.assertTrue(!g.getPersistentData().contains("axthers_heros_flight_owed_safe_fall"), "and the mark is spent");
        h.succeed();
    }

    /** A flier under a powered grant cannot add a free 3 blocks a tick of descent on top of its full allowance. */
    private static void descentCounted(GameTestHelper h) {
        ServerPlayer p = player(h);
        p.setPos(h.absoluteVec(new Vec3(0.5, 120, 0.5)));
        fly(p, FlightService.HERO);
        FlightProfile prof = FlightProfile.of(FlightService.HERO);
        Vec3 pos = p.position();
        boolean putBack = false;
        for (int i = 0; i < 30 && !putBack; i++) {
            pos = pos.add(prof.cruise(), -3.0, 0);
            p.setPos(pos);
            FlightManager.INSTANCE.tick(p);
            if (p.position().y > pos.y + 1.0) putBack = true;
        }
        h.assertTrue(putBack, "a powered flier diving at 3 blocks a tick on top of cruise is put back");
        h.succeed();
    }

    /** The client folds blows into the flight, but a server correction (the position moved too) is not a blow. */
    private static void correctionNotBlow(GameTestHelper h) {
        Vec3 flying = new Vec3(0, 0, 1.2);
        h.assertTrue(FlightPhysics.pushFrom(flying, Vec3.ZERO, true).lengthSqr() == 0, "a put-back that zeroes the velocity is no knock");
        Vec3 knocked = FlightPhysics.pushFrom(flying, new Vec3(0.4, 0.4, 0), false);
        h.assertTrue(knocked.x > 0.39 && knocked.y > 0.39, "a knockback's sideways and upward push is kept: " + knocked);
        h.assertTrue(knocked.z >= -(1.2 * 0.35 + 0.1) - 1e-6, "but the part that would stop the flier dead is held back: " + knocked.z);
        h.assertTrue(FlightPhysics.pushFrom(flying, flying.add(0.01, 0, 0), false).lengthSqr() == 0, "and a whisper is ignored");
        h.succeed();
    }

    private static double sideways(double push) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        FlightInput south = in(1, 0, 0, false, 0, 0, FlightStyle.STEADY);
        run(p, b, south, 60);
        FlightPhysics.knock(b, new Vec3(push, 0, 0));
        double x = 0;
        for (int i = 0; i < 80; i++) {
            FlightPhysics.step(p, b, south, 0.75);
            x += b.vx;
        }
        return x;
    }

    /** A sword's knockback nudges a flier a block or two off its line; a wind charge throws it much further. */
    private static void knockScales(GameTestHelper h) {
        double sword = sideways(0.4), wind = sideways(1.2);
        h.assertTrue(sword > 1.0 && sword < 3.0, "a sword hit moves a cruising flier 1 to 3 blocks: " + sword);
        h.assertTrue(wind > sword * 2.5, "a wind charge moves it much further: " + wind);
        h.succeed();
    }

    /** Letting go of forward at surge speed carries the flier on for a dozen blocks; the back key stops it short. */
    private static void surgeCoasts(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody coast = new FlightBody();
        run(p, coast, in(1, 0, 0, true, 0, 0, FlightStyle.STEADY), 100);
        FlightBody brake = coast.copy();
        double carried = 0, stopped = 0;
        for (int i = 0; i < 60; i++) {
            FlightPhysics.step(p, coast, FlightInput.IDLE, 0.75);
            carried += coast.speed();
            FlightPhysics.step(p, brake, in(-1, 0, 0, false, 0, 0, FlightStyle.STEADY), 0.75);
            stopped += Math.max(0, brake.vz);
        }
        h.assertTrue(carried > 10 && carried < 30, "letting go at surge coasts on for about a dozen blocks: " + carried);
        h.assertTrue(stopped < carried * 0.5, "the back key is the hard stop: " + stopped);
        h.succeed();
    }

    /** In sway, climbing with no thrust bleeds speed into a hover instead of climbing forever. */
    private static void swayClimbBleeds(GameTestHelper h) {
        FlightProfile p = FlightProfile.of(FlightService.HERO);
        FlightBody b = new FlightBody();
        run(p, b, in(1, 0, 0, false, 0, -45, FlightStyle.SWAY), 60);
        h.assertTrue(b.vy > 0.1, "enter the coast on a climbing trajectory");
        double climb = 0;
        for (int i = 0; i < 200; i++) {
            FlightPhysics.step(p, b, in(0, 0, 0, false, 0, -45, FlightStyle.SWAY), 0.75);
            climb += b.vy;
        }
        h.assertTrue(climb < 8, "a coasting climb pays for its height and stops: " + climb + " blocks");
        h.assertTrue(b.speed() < p.cruise() * 0.4, "and ends near a hover: " + b.speed());
        h.succeed();
    }

    /** The cloak's glide opens on intent (jump held) or a real fall, never on a step off a small ledge. */
    private static void glideIntent(GameTestHelper h) {
        ServerPlayer p = onGround(h);
        FlightManager.INSTANCE.grant(p, FlightService.GLIDE, 2000);
        FlightManager.INSTANCE.tick(p);
        // walk off the strip's end and drop 3 blocks to the ground below
        for (int x = 0; x <= 6; x++) h.setBlock(new BlockPos(14 + x, -2, 0), Blocks.STONE);
        Vec3 edge = h.absoluteVec(new Vec3(14.5, 2, 0.5));
        double vy = 0, y = 0;
        for (int i = 0; i < 12; i++) {
            vy = (vy - 0.08) * 0.98;
            y = Math.max(-3, y + vy);
            p.setPos(edge.add(0.2 * i, y, 0));
            p.setOnGround(y <= -3);
            FlightManager.INSTANCE.tick(p);
            h.assertTrue(!FlightManager.data(p).airborne, "a step off a 3 block ledge is a fall, not a glide (tick " + i + ")");
        }
        // over a real drop with jump held, it opens
        ServerPlayer q = player(h);
        q.setPos(h.absoluteVec(new Vec3(0.5, 40, 0.5)));
        FlightManager.INSTANCE.grant(q, FlightService.GLIDE, 2000);
        q.setOnGround(false);
        FlightManager.INSTANCE.keys(q, (byte)4);
        FlightManager.INSTANCE.tick(q);
        Vec3 at = q.position();
        boolean opened = false;
        for (int i = 0; i < 8 && !opened; i++) {
            at = at.add(0.3, -0.2, 0);
            q.setPos(at);
            FlightManager.INSTANCE.tick(q);
            opened = FlightManager.data(q).airborne;
        }
        h.assertTrue(opened, "holding jump over a drop opens the glide");
        h.succeed();
    }

    /** Flight loops play as static sounds: the streaming pool (8 channels in all) stays free for music. */
    private static void soundsNeverStream(GameTestHelper h) {
        try (InputStream in = FlightGameTests.class.getClassLoader().getResourceAsStream("assets/axthers_heros/sounds.json")) {
            h.assertTrue(in != null, "the sounds index is on the classpath");
            var root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            int checked = 0;
            for (var e : root.entrySet()) {
                if (!e.getKey().startsWith("core.flight.")) continue;
                for (var s : e.getValue().getAsJsonObject().getAsJsonArray("sounds")) {
                    checked++;
                    boolean stream = s.isJsonObject() && s.getAsJsonObject().has("stream") && s.getAsJsonObject().get("stream").getAsBoolean();
                    h.assertTrue(!stream, e.getKey() + " streams");
                }
            }
            h.assertTrue(checked > 20, "the flight sounds were found: " + checked);
        } catch (IOException ex) {
            h.fail("could not read the sounds index: " + ex);
        }
        h.succeed();
    }

    // ------------------------------------------------------------------ round four

    /**
     * The brake flare others see comes from the server's beat: the back key going down at speed, once per press, and
     * never from a slowdown alone (a network hitch or a wall).
     */
    private static void brakeBeat(GameTestHelper h) {
        ServerPlayer p = player(h);
        fly(p, FlightService.HERO);
        FlightProfile prof = FlightProfile.of(FlightService.HERO);
        Vec3 pos = p.position();
        for (int i = 0; i < 3; i++) {
            pos = pos.add(prof.cruise(), 0, 0);
            p.setPos(pos);
            FlightManager.INSTANCE.tick(p);
        }
        FlightManager.Track t = FlightManager.INSTANCE.track(p);
        h.assertTrue(t != null && t.brakeBeats() == 0, "cruising sends no brake");
        // a hitch: the position stalls for a tick (the speed falls to nothing): still no brake
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(t.brakeBeats() == 0, "a stalled tick is not a brake");
        FlightManager.INSTANCE.keys(p, (byte)2);
        pos = pos.add(prof.cruise(), 0, 0);
        p.setPos(pos);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(t.brakeBeats() == 1, "the back key going down at speed sends one brake: " + t.brakeBeats());
        pos = pos.add(prof.cruise() * 0.8, 0, 0);
        p.setPos(pos);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(t.brakeBeats() == 1, "holding it sends no more");
        h.succeed();
    }

    /** Setting down in mid-air: the synced state says the player is in the safe fall until touchdown (no pop). */
    private static void setDownFalls(GameTestHelper h) {
        ServerPlayer p = player(h);
        p.setPos(h.absoluteVec(new Vec3(0.5, 30, 0.5)));
        fly(p, FlightService.HERO);
        FlightManager.INSTANCE.setDown(p, FlightService.HERO);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(FlightManager.data(p).fading, "after a set-down in the air the player is seen falling safely");
        h.assertTrue(!FlightManager.data(p).active(), "with no flight source left");
        p.setOnGround(true);
        FlightManager.INSTANCE.tick(p);
        h.assertTrue(!FlightManager.data(p).fading, "and touching down ends it");
        h.succeed();
    }

    /** A warning moved a little later (a trickle of Aether) holds still, so the falter does not replay. */
    private static void warningHolds(GameTestHelper h) {
        ServerPlayer q = player(h);
        FlightManager.INSTANCE.grant(q, FlightService.BAT, 0);
        FlightManager.INSTANCE.warn(q, 40);
        FlightManager.INSTANCE.tick(q);
        long first = FlightManager.data(q).endsAt;
        FlightManager.INSTANCE.warn(q, 50);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt == first, "half a second later is the same warning");
        FlightManager.INSTANCE.warn(q, 20);
        FlightManager.INSTANCE.tick(q);
        h.assertTrue(FlightManager.data(q).endsAt < first, "an earlier end always moves it");
        h.succeed();
    }

    private static void trailShape(GameTestHelper h) {
        int gaps = 0, run = 0, longest = 0;
        for (int tick = 0; tick < 2000; tick++) {
            boolean gap = TrailShape.gap(tick);
            gaps += gap ? 1 : 0;
            run = gap ? run + 1 : 0;
            longest = Math.max(longest, run);
            float w = TrailShape.wobble(tick), torn = TrailShape.tornWidth(tick), alpha = TrailShape.tornAlpha(tick);
            h.assertTrue(w >= 0.8f && w <= 1.2f, "air breathes within a fifth: " + w);
            h.assertTrue(torn >= 0.35f && torn <= 1.65f, "smoke tears its width: " + torn);
            h.assertTrue(alpha >= 0.35f && alpha <= 1f, "and its alpha: " + alpha);
        }
        float share = gaps / 2000f;
        h.assertTrue(share > 0.18f && share < 0.32f, "about one segment in four is a gap: " + share);
        h.assertTrue(longest <= 4, "a gap is never a long hole: " + longest);
        h.assertTrue(TrailShape.gap(1234) == TrailShape.gap(1234), "a gap travels with its point (deterministic)");
        h.succeed();
    }

    /**
     * Speeding up through a turn hands steering from free movement to momentum without a seam. The turn rate eases off
     * as the path lines up with the look; it must never kick back up mid-turn (the old hard switch at 0.7x cruise
     * whipped the path by 4 to 5 degrees a tick extra).
     */
    private static void steadyTurnSeamless(GameTestHelper h) {
        for (ResourceLocation id : List.of(FlightService.HERO, FlightService.BAT, FlightService.LICH)) {
            FlightProfile p = FlightProfile.of(id);
            FlightBody b = new FlightBody();
            b.vz = p.cruise() * 0.4;
            FlightInput east = in(1, 0, 0, false, -90, 0, FlightStyle.STEADY);
            float heading = FlightBody.headingOf(b.velocity(), 0), lastTurn = Float.NaN, worstKick = 0;
            int ticks = 0;
            while (Math.abs(Mth.wrapDegrees(heading + 90)) > 2 && ticks < 120) {
                FlightPhysics.step(p, b, east, 0.75);
                float next = FlightBody.headingOf(b.velocity(), heading);
                float turn = Math.abs(Mth.wrapDegrees(next - heading));
                if (!Float.isNaN(lastTurn)) worstKick = Math.max(worstKick, turn - lastTurn);
                lastTurn = turn;
                heading = next;
                ticks++;
            }
            h.assertTrue(ticks < 120, id + " comes round onto the look: " + ticks + " ticks");
            h.assertTrue(worstKick < 1.5f, id + " turn rate kicks up mid-turn by " + worstKick + " degrees a tick");
        }
        h.succeed();
    }
}
