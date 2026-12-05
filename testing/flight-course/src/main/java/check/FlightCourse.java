package check;

import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightClient;
import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.flight.FlightPayloads;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Flies a scripted course in a disposable superflat world: an ocean with a beach and a low bridge, a 1x1 tunnel and
 * landing pads of five materials. Each leg asserts what the player must see (skim, dive, breach, momentum, cleanup),
 * screenshots go to {@code screenshots/}, and frame times per leg go to {@code course-report.txt}.
 */
@Mod(value = "flight_check", dist = Dist.CLIENT)
public final class FlightCourse {
    // Superflat: bedrock -64, dirt -63 -62, grass -61; the ground's top is -60.
    private static final int GROUND = -60;
    /** The ocean: water from -63 to -61, so its surface is -61 + 8/9. */
    private static final double SEA = -61 + 8.0 / 9.0;
    private static final int OCEAN_X0 = 0, OCEAN_X1 = 48, OCEAN_Z0 = -260, OCEAN_Z1 = 220;
    private static final int BRIDGE_Z = 120;
    private static final int TUNNEL_X = -30, TUNNEL_Z0 = -10, TUNNEL_Z1 = 6;
    /** The tunnel's 1x1 bore floats three blocks up, so the approach is flown, not walked. */
    private static final int TUNNEL_Y = GROUND + 3;
    private static final int PAD_X = -60;
    private static final Block[] PADS = {Blocks.STONE, Blocks.SAND, Blocks.DIRT, Blocks.OAK_PLANKS, Blocks.SNOW_BLOCK};

    private record Leg(String name, int ticks, Consumer<Integer> step) {}

    private final List<Leg> legs = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private final Map<String, List<Long>> frames = new LinkedHashMap<>();
    private int leg = -1, age, ticks, wait;
    private boolean worldMade, built;
    private long lastFrame;
    private double minGap, maxSpeed, minSpeed;
    private boolean everWet, flag, boostCaught;
    private int landedAt = -1;
    private int cameraFrames;
    private float lastYaw, lastPitch;
    private double maxCameraStep;
    private static int manualBooms;
    /** Every clip the avatar's controllers were playing on a drawn frame (sustained, beats and gestures). */
    public static final java.util.Set<String> CLIPS = new java.util.LinkedHashSet<>();
    /** Every beat the avatar asked for, whether or not it then played. */
    public static final java.util.Set<String> REQUESTED = new java.util.LinkedHashSet<>();
    /** Each sound the game asked to play: leg, tick, id, volume, pitch. */
    private static final List<String> SOUNDS = new ArrayList<>();
    private static final Map<String, java.util.Set<String>> SOUNDS_BY_LEG = new LinkedHashMap<>();
    private static String currentLeg = "setup";
    /** The trailing palm's height over the water on each tick the hand-reach IK was solving. */
    private final List<Double> reach = new ArrayList<>();
    private static int currentAge;
    /** Clips first seen in each leg, for the report. */
    private static final Map<String, List<String>> CLIPS_BY_LEG = new LinkedHashMap<>();
    /** The frame after a screenshot carries its cost; it is left out of the frame times. */
    private boolean skipFrame;
    /** A frame sequence being captured: its name, first tick, last tick and spacing in ticks. */
    private String sequence;
    private int seqFrom, seqTo, seqEvery, entryAt = -1;
    /** Sustained and beat clips every run must see played. */
    private static final List<String> REQUIRED = List.of(
            "afterimage_skim_entry", "afterimage_skim", "afterimage_skim_fast", "afterimage_skim_carve_right", "afterimage_skim_pullup",
            "water_dive", "water_breach",
            "afterimage_hover_rise", "afterimage_hover_sink", "afterimage_strafe_left", "afterimage_strafe_right",
            "afterimage_boost", "afterimage_boost_mirror", "afterimage_backflight_climb", "afterimage_backflight_sink",
            "afterimage_squeeze", "afterimage_low_pass", "afterimage_low_pass_mirror", "afterimage_dive_steep", "afterimage_climb_steep",
            "afterimage_carve_hard_left", "afterimage_carve_hard_right", "afterimage_dive_mirror", "afterimage_climb_mirror",
            "afterimage_skim_mirror", "afterimage_skim_fast_mirror",
            "reverse_turn", "touchdown_run", "takeoff_vertical", "touchdown_step", "launch_stride");

    /** Set while the flight rig draws a player (by an observer), so held-item draws can be told from the HUD's. */
    public static boolean inRig;
    /** Fly as a slim-armed player with a cape (an observer swaps the skin in). */
    public static boolean slimCaped;
    /** What the rig drew in each outfit phase: armor pieces by slot, held items by hand, elytra, cape, arm width. */
    private static final Map<String, java.util.Set<String>> DRAWN = new LinkedHashMap<>();
    private static String outfit = "none";

    public static void drew(String what) {
        DRAWN.computeIfAbsent(outfit, k -> new java.util.TreeSet<>()).add(what);
    }

    private static boolean drawn(String phase, String what) {
        return DRAWN.getOrDefault(phase, java.util.Set.of()).contains(what);
    }

    /** Every chat line shown to the player. */
    public static final List<String> CHAT = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void played(String clip) {
        if (CLIPS.add(clip)) CLIPS_BY_LEG.computeIfAbsent(currentLeg, k -> new ArrayList<>()).add(clip);
    }

    public static void sound(net.minecraft.client.resources.sounds.SoundInstance sound) {
        String id = sound.getLocation().toString();
        String levels = sound instanceof check.mixin.SoundLevels l ? String.format("%.2f %.2f", l.course$volume(), l.course$pitch()) : "? ?";
        SOUNDS.add(currentLeg + " " + currentAge + " " + id + " " + levels);
        SOUNDS_BY_LEG.computeIfAbsent(currentLeg, k -> new java.util.TreeSet<>()).add(id);
    }

    private static boolean heard(String leg, String id) {
        return SOUNDS_BY_LEG.getOrDefault(leg, java.util.Set.of()).contains(id);
    }

    public FlightCourse() {
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::frame);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::camera);
        buildLegs();
        String only = System.getProperty("course.only");
        if (only != null && !only.isBlank()) {
            var keep = java.util.Set.of(only.split(","));
            legs.removeIf(l -> !l.name().equals("takeoff") && !keep.contains(l.name()));
        }
    }

    public static void observe(FlightPayloads.SonicBoom boom) {
        if (boom.manual()) manualBooms++;
    }

    // ------------------------------------------------------------------ the course

    private void buildLegs() {
        legs.add(new Leg("takeoff", 60, t -> {
            // jump already held as H goes down: the straight-up launch
            if (t == 0) { mc().options.keyJump.setDown(true); click(FlightClient.TOGGLE); }
            if (t >= 4 && t < 28) mc().options.keyJump.setDown(true);
            if (t == 28) mc().options.keyJump.setDown(false);
            if (t == 40) shot("01-takeoff");
            if (t == 59) {
                expect(FlightController.powered(), "H takes off into hero flight");
                expect(heard("takeoff", "minecraft:item.elytra.flying"), "the flight wind (the elytra loop) starts with the takeoff");
                // Iris binds "Reload Shaders" to R, the boost's key: the player is told once, nothing is rebound
                boolean iris = net.neoforged.fml.ModList.get().isLoaded("iris");
                boolean warned = CHAT.stream().anyMatch(l -> l.contains("Sonic boost") && l.contains("Reload Shaders"));
                expect(warned == iris, iris ? "the boost key shares R with Iris's shader reload, and the player is told once"
                        : "no key conflict is reported without Iris");
            }
        }));
        // freestyle: flown the way a player flies, mouse turning every frame, while every tick's pose choice and every
        // frame's body attitude are traced (freestyle-trace.tsv, freestyle-frames.tsv)
        legs.add(new Leg("freestyle-water", 160, t -> {
            if (t == 0) { release(); teleport(24, SEA + 1.6, -230, 0, 8); third(); }
            if (t == 6) hold(true, false);
            mouse(t >= 10 ? 110f * Mth.sin(t * Mth.TWO_PI / 36f) : 0f, t >= 10 ? 14f * Mth.sin(t * Mth.TWO_PI / 23f) : 0f);
            if (t == 20) sequence("freestyle-water", 20, 80, 2);
            if (t == 159) { mouse(0, 0); freestyleChecks(3); }
        }));
        legs.add(new Leg("freestyle-hover", 100, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 6, -150, 0, 0); third(); }
            if (t == 99) freestyleChecks(3);
            if (t >= 20) mouse(70f * Mth.sin(t * Mth.TWO_PI / 30f), 25f * Mth.sin(t * Mth.TWO_PI / 19f));
        }));
        legs.add(new Leg("freestyle-climb", 110, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 6, -150, 0, -55); third(); }
            if (t == 6) hold(true, false);
            if (t >= 20) mouse(50f * Mth.sin(t * Mth.TWO_PI / 27f), 40f * Mth.sin(t * Mth.TWO_PI / 17f));
            if (t == 109) { release(); mouse(0, 0); freestyleChecks(-1); }
        }));
        // looking up past the vertical with the mouse, hovering and then climbing: the view must not flip over
        legs.add(new Leg("freestyle-pole-hover", 110, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 6, -150, 0, -20); third(); }
            if (t >= 10 && t < 40) mouse(0, -90f);
            if (t >= 40) mouse(40f * Mth.sin(t * Mth.TWO_PI / 21f), 70f * Mth.sin(t * Mth.TWO_PI / 15f));
            if (t == 30) sequence("freestyle-pole-hover", 30, 70, 2);
            if (t == 109) {
                mouse(0, 0);
                freestyleChecks(-1);
                expect(legInverted == 0, "hovering and looking up past the vertical stops there; upside down for " + legInverted + " ticks");
            }
        }));
        legs.add(new Leg("freestyle-pole-climb", 110, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 20, -150, 0, -20); third(); }
            if (t == 6) hold(true, false);
            if (t >= 10 && t < 40) mouse(0, -90f);
            if (t >= 40) mouse(40f * Mth.sin(t * Mth.TWO_PI / 21f), 70f * Mth.sin(t * Mth.TWO_PI / 15f));
            if (t == 109) {
                release();
                mouse(0, 0);
                freestyleChecks(-1);
                expect(legLoopChanges <= 4, "a mouse wiggled near the vertical never flickers the loop poses: " + legLoopChanges + " changes");
            }
        }));
        // a real loop (W held at speed, pulling up) still goes over the top; letting go of W upside down rolls upright
        legs.add(new Leg("freestyle-loop", 120, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 30, -200, 0, 0); third(); }
            if (t == 6) hold(true, false);
            if (t >= 20 && t < 38) mouse(0, -200f);
            if (t == 38) { mouse(0, 0); flag = com.axther.heros.core.client.flight.Aerobatics.inverted(player()); }
            if (t == 30) sequence("freestyle-loop", 30, 60, 2);
            if (t == 40) { mc().options.keyUp.setDown(false); landedAt = -1; }
            if (t > 40 && landedAt < 0 && !com.axther.heros.core.client.flight.Aerobatics.inverted(player())) landedAt = t;
            if (t == 119) {
                release();
                freestyleChecks(-1);
                expect(flag, "pulling up with W held at speed carries the loop over the top");
                expect(landedAt > 0 && landedAt - 40 <= 8, "upside down with W let go, the pilot rolls upright within "
                        + (landedAt < 0 ? "never" : String.valueOf(landedAt - 40)) + " ticks");
            }
        }));
        legs.add(new Leg("freestyle-strafe", 100, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 6, -150, 0, 5); third(); }
            if (t == 98) freestyleChecks(-1);
            if (t == 6) mc().options.keyLeft.setDown(true);
            if (t == 40) { mc().options.keyLeft.setDown(false); mc().options.keyRight.setDown(true); }
            if (t == 70) { mc().options.keyRight.setDown(false); hold(true, false); }
            if (t >= 10) mouse(60f * Mth.sin(t * Mth.TWO_PI / 25f), 0f);
            if (t == 99) { release(); mouse(0, 0); }
        }));
        legs.add(new Leg("freestyle-boost", 100, t -> {
            if (t == 0) { release(); mouse(0, 0); teleport(24, SEA + 40, -230, 0, 0); third(); }
            if (t == 98) freestyleChecks(-1);
            if (t == 6) hold(true, true);
            if (t == 20) click(FlightClient.BOOM);
            if (t >= 24 && t < 60) mouse(90f * Mth.sin(t * Mth.TWO_PI / 40f), 20f * Mth.sin(t * Mth.TWO_PI / 29f));
            if (t == 60) { mouse(0, 0); hold(false, false); mc().options.keyDown.setDown(true); }
            if (t == 75) release();
            if (t == 99) { release(); mouse(0, 0); }
        }));
        legs.add(skimLeg("skim-cruise", false, 30f, 90, "02-skim-cruise"));
        legs.add(skimLeg("skim-surge", true, 20f, 110, "03-skim-surge"));
        legs.add(new Leg("skim-boost", 100, t -> {
            if (t == 0) { teleport(24, SEA + 5, -240, 0, 15); third(); resetSkim(); }
            if (t == 6) { hold(true, true); }
            if (t == 24) sequence("skim-boost", 26, 86, 2);
            if (t == 30) click(FlightClient.BOOM);
            if (t > 30) sampleSkim();
            if (t == 44) shot("04-skim-boost");
            if (t == 56) mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (t == 58) shot("05a-skim-boost-front");
            if (t == 60) third();
            if (t == 70) shot("05-skim-boost-wake");
            if (t == 99) {
                expect(manualBooms >= 1 && maxSpeed > 4.5, "boost over water reaches " + fmt(maxSpeed) + " b/t");
                expect(!everWet && minGap > 0.08, "boosted skim stays above the water, lowest gap " + fmt(minGap));
                expect(minSpeed > 4.5, "the skim never costs the boost: slowest " + fmt(minSpeed) + " b/t after it caught");
                expect(heard("skim-boost", "minecraft:entity.warden.sonic_boom"), "the boost fires the Warden's sonic boom");
            }
        }));
        legs.add(new Leg("brake-to-reverse", 70, t -> {
            if (t == 0) { release(); mc().options.keyDown.setDown(true); setLook(0, 0); }
            if (t == 50) {
                Vec3 v = FlightController.BODY.velocity();
                expect(v.z < -0.1, "holding S brakes through zero into backward flight, vz=" + fmt(v.z));
            }
            if (t == 52) setLook(0, 89);
            if (t == 69) {
                expect(!player().isInWater(), "looking down while flying backward (S) never dives");
                mc().options.keyDown.setDown(false);
            }
        }));
        legs.add(new Leg("near-threshold", 70, t -> {
            if (t == 0) { release(); teleport(24, SEA + 4, 40, 0, 84); resetSkim(); }
            if (t == 6) hold(true, false);
            if (t > 6) sampleSkim();
            if (t == 69) {
                release();
                expect(!everWet, "an 84-degree approach (1 short of the dive gate) stays on the surface, gap " + fmt(minGap));
            }
        }));
        legs.add(new Leg("dive", 80, t -> {
            if (t == 0) { teleport(24, SEA + 6, 60, 0, 89); flag = false; entryAt = -1; sequence("dive", 4, 50, 2); }
            if (t == 6) hold(true, false);
            if (!flag && player().isInWater()) { flag = true; entryAt = t; shot("06-dive-entry"); }
            // the splash rises a few ticks after the body breaks the surface
            if (entryAt >= 0 && t == entryAt + 3) shot("06b-dive-splash");
            if (entryAt >= 0 && t == entryAt + 7) shot("06c-dive-spray");
            if (t == 79) {
                release();
                expect(flag, "a held near-vertical look and forward flight go into the water");
                expect(!player().getAbilities().flying, "under water, flight hands over to swimming");
                expect(heard("dive", "minecraft:entity.player.splash.high_speed"), "a dive splashes on entry");
            }
        }));
        legs.add(new Leg("breach", 100, t -> {
            if (t % 10 == 0) {
                var p = player();
                System.out.println("COURSE_DEBUG breach t=" + t + " flying=" + p.getAbilities().flying + " mayfly=" + p.getAbilities().mayfly
                        + " inWater=" + p.isInWater() + " under=" + p.isUnderWater() + " y=" + fmt(p.getY() - SEA) + " engaged=" + FlightController.engaged()
                        + " jump=" + mc().options.keyJump.isDown());
            }
            if (t == 0) { setLook(0, -70); mc().options.keyJump.setDown(true); flag = false; }
            if (!flag && player().getAbilities().flying && t > 2) { flag = true; }
            if (t == 30 && flag) shot("07-breach");
            if (t == 60) mc().options.keyJump.setDown(false);
            if (t == 99) expect(flag && FlightController.powered() && player().getY() > SEA,
                    "surfacing with jump held after a dive takes off again");
        }));
        legs.add(new Leg("bridge", 90, t -> {
            if (t == 0) { teleport(24, SEA + 3, BRIDGE_Z - 70, 0, 12); third(); resetSkim(); }
            if (t == 6) hold(true, true);
            if (t > 6) sampleSkim();
            if (t == 60) shot("08-bridge-skim");
            if (t == 76) setLook(0, -45);
            if (t == 84) shot("08b-skim-pullup");
            if (t == 89) {
                release();
                expect(player().getZ() > BRIDGE_Z + 5, "the skim carries under a low bridge, z=" + fmt(player().getZ() - BRIDGE_Z));
                expect(!everWet, "and never drops into the water doing it");
            }
        }));
        legs.add(new Leg("loop-and-tricks", 300, t -> {
            if (t == 0) { teleport(24, -10, -100, 0, 0); third(); cameraFrames = 0; maxCameraStep = 0; }
            if (t == 6) mc().options.keyUp.setDown(true);
            if (t == 18) sequence("loop-and-tricks", 20, 230, 3);
            if (t >= 20 && t < 92) {
                player().turn(0, 5 / 0.15);
                String clip = Aerobatics.loopClip(player());
                if (clip != null && t % 12 == 0) shot("09-" + clip);
            }
            // tricks: hold the trick modifier (Alt) and tap a direction
            if (t == 110) trick(mc().options.keyUp);
            if (t == 130) shot("10-front-flip");
            if (t == 160) trick(mc().options.keyLeft);
            if (t == 178) shot("11-barrel-roll");
            if (t == 205) trick(mc().options.keyDown);
            if (t == 220) shot("12-backflip");
            // the server allows one trick per 38 ticks
            if (t == 250) trick(mc().options.keyRight);
            if (t == 266) shot("12a-barrel-roll-right");
            if (t == 113 || t == 163 || t == 208 || t == 253) FlightClient.TRICK.setDown(false);
            if (t == 298) {
                for (String clip : List.of("front_tuck", "roll_left", "back_layout", "roll_right")) {
                    expect(CLIPS.contains(clip), "the trick modifier with a direction tap plays " + clip);
                }
            }
            if (t == 299) {
                release();
                expect(cameraFrames > 100 && maxCameraStep < 18, "chase camera never jumps through loops and tricks, biggest step "
                        + fmt(maxCameraStep) + " deg over " + cameraFrames + " frames");
            }
        }));
        legs.add(new Leg("vertical-boom", 60, t -> {
            if (t == 0) { release(); teleport(24, -20, 0, 0, 89.5f); third(); }
            if (t == 10) click(FlightClient.BOOM);
            if (t == 13) shot("12b-vertical-boom");
            if (t == 20) shot("12c-vertical-boom-shell");
            if (t == 12) mc().options.keyDown.setDown(true);
            if (t == 59) release();
        }));
        legs.add(new Leg("tunnel", 70, t -> {
            if (t == 0) { teleport(TUNNEL_X + 0.5, TUNNEL_Y + 0.03, TUNNEL_Z0 - 6.5, 0, 0); third(); }
            // the previous leg's motion carries one tick past the teleport: line up again once it has settled
            if (t == 6) teleport(TUNNEL_X + 0.5, TUNNEL_Y + 0.03, TUNNEL_Z0 - 6.5, 0, 0);
            if (t == 12) hold(true, false);
            if (t == 30) shot("13-tunnel");
            if (t == 69) {
                release();
                expect(player().getZ() > TUNNEL_Z1 + 1, "the compact box flies through the 1x1 tunnel, z=" + fmt(player().getZ()));
                expect(CLIPS.contains("afterimage_squeeze"), "the bore plays the squeeze silhouette");
            }
        }));
        addVarietyLegs();
        addOutfitLegs();
        for (int i = 0; i < PADS.length; i++) legs.add(landingLeg(i));
        legs.add(new Leg("cleanup", 60, t -> {
            if (t == 58) {
                System.out.println("COURSE_CLIPS " + CLIPS);
                double[] abs = reach.stream().mapToDouble(Math::abs).sorted().toArray();
                double median = abs.length == 0 ? Double.NaN : abs[abs.length / 2];
                double p90 = abs.length == 0 ? Double.NaN : abs[(int) (abs.length * 0.9)];
                expect(abs.length >= 10 && median < 0.12, "the trailing hand's IK keeps the palm at the water: median |height| "
                        + fmt(median) + ", p90 " + fmt(p90) + " blocks over " + abs.length + " ticks");
                for (String clip : REQUIRED) {
                    expect(CLIPS.contains(clip), clip + " plays in real flight" + (REQUESTED.contains(clip) ? "" : " (never requested)"));
                }
            }
            if (t == 59) {
                long shards = mc().level.getEntitiesOfClass(Display.BlockDisplay.class, player().getBoundingBox().inflate(128)).size();
                expect(shards == 0, "every landing fragment is gone, " + shards + " left");
            }
        }));
    }

    /** Open grassland well away from the ocean, the tunnel and the pads. */
    private static final int FIELD_X = -140;

    /** Legs for the silhouettes that answer how and where the hero moves, each checked as it plays. */
    private void addVarietyLegs() {
        legs.add(new Leg("hover-moves", 150, t -> {
            if (t == 0) { release(); teleport(FIELD_X, GROUND + 14, -120, 0, 0); third(); }
            if (t == 6) teleport(FIELD_X, GROUND + 14, -120, 0, 0);
            if (t >= 12 && t < 40) mc().options.keyJump.setDown(true);
            if (t == 30) shot("15-hover-rise");
            if (t == 40) mc().options.keyJump.setDown(false);
            if (t >= 48 && t < 76) mc().options.keyShift.setDown(true);
            if (t == 66) shot("16-hover-sink");
            if (t == 76) mc().options.keyShift.setDown(false);
            if (t >= 84 && t < 108) mc().options.keyLeft.setDown(true);
            if (t == 100) shot("17-strafe-left");
            if (t == 108) mc().options.keyLeft.setDown(false);
            if (t >= 116 && t < 140) mc().options.keyRight.setDown(true);
            if (t == 140) mc().options.keyRight.setDown(false);
            if (t == 149) {
                for (String clip : List.of("afterimage_hover_rise", "afterimage_hover_sink", "afterimage_strafe_left", "afterimage_strafe_right")) {
                    expect(CLIPS.contains(clip), "rising, sinking and sliding on the spot play " + clip);
                }
            }
        }));
        legs.add(new Leg("backward-moves", 110, t -> {
            if (t == 0) { release(); teleport(FIELD_X, GROUND + 20, -60, 0, 0); third(); }
            if (t == 6) teleport(FIELD_X, GROUND + 20, -60, 0, 0);
            if (t == 10) mc().options.keyDown.setDown(true);
            if (t == 40) setLook(0, 80);
            if (t == 60) shot("18-backflight-climb");
            if (t == 72) { setLook(0, 0); mc().options.keyShift.setDown(true); }
            if (t == 95) shot("19-backflight-sink");
            if (t == 109) {
                release();
                expect(CLIPS.contains("afterimage_backflight_climb"), "looking down in backward flight climbs backward in its own pose");
                expect(CLIPS.contains("afterimage_backflight_sink"), "sinking in backward flight has its own pose");
            }
        }));
        legs.add(new Leg("land-moves", 175, t -> {
            if (t == 0) { release(); teleport(FIELD_X - 40, GROUND + 1.1, -260, 0, 0); third(); }
            if (t == 6) teleport(FIELD_X - 40, GROUND + 1.1, -260, 0, 0);
            if (t == 10) hold(true, true);
            if (t == 34) shot("20-low-pass");
            if (t == 44) setLook(0, -80);
            if (t == 62) shot("21-climb-steep");
            if (t == 72) setLook(0, 80);
            if (t == 80) shot("22-dive-steep");
            if (t == 84) setLook(0, 0);
            if (t >= 96 && t < 128) turn(9, 0);
            if (t == 112) shot("23-carve-hard-right");
            if (t >= 134 && t < 166) turn(-9, 0);
            if (t == 174) {
                release();
                for (String clip : List.of("afterimage_low_pass", "afterimage_climb_steep", "afterimage_dive_steep",
                        "afterimage_carve_hard_right", "afterimage_carve_hard_left")) {
                    expect(CLIPS.contains(clip), "low passes, vertical climbs and dives and hard carves play " + clip);
                }
            }
        }));
        legs.add(new Leg("air-boost", 110, t -> {
            if (t == 0) { release(); teleport(FIELD_X - 80, GROUND + 50, -260, 0, 0); third(); }
            if (t == 6) teleport(FIELD_X - 80, GROUND + 50, -260, 0, 0);
            if (t == 10) hold(true, false);
            if (t == 20) click(FlightClient.BOOM);
            if (t == 34) shot("24-air-boost");
            // a left-handed player leads with the other side: the same boost, mirrored
            if (t == 50) leftHanded(true);
            if (t == 80) shot("25-air-boost-left-handed");
            if (t == 92) mc().options.keyDown.setDown(true);
            if (t == 96) mc().options.keyDown.setDown(false);
            if (t == 109) {
                release();
                expect(CLIPS.contains("afterimage_boost"), "a held boost plays its own silhouette");
                expect(CLIPS.contains("afterimage_boost_mirror"), "a left-handed hero boosts in the mirrored silhouette");
            }
        }));
        legs.add(new Leg("left-handed", 200, t -> {
            if (t == 0) { release(); leftHanded(true); teleport(24, SEA + 3, -240, 0, 15); third(); resetSkim(); }
            if (t == 6) { teleport(24, SEA + 3, -240, 0, 15); hold(true, false); }
            if (t > 6 && t < 88) sampleSkim();
            if (t == 40) shot("26-skim-left-handed");
            if (t == 52) click(FlightClient.BOOM);
            if (t == 84) { mc().options.keyDown.setDown(true); }
            if (t == 87) { mc().options.keyDown.setDown(false); }
            if (t == 90) teleport(FIELD_X - 40, GROUND + 1.1, -260, 0, 0);
            if (t == 96) { teleport(FIELD_X - 40, GROUND + 1.1, -260, 0, 0); hold(true, true); }
            if (t == 120) setLook(0, -50);
            if (t == 150) setLook(0, 40);
            if (t == 178) setLook(0, 0);
            if (t == 190) release();
            if (t == 199) {
                leftHanded(false);
                expect(!everWet, "the left-handed skim stays on the water, lowest gap " + fmt(minGap));
                for (String clip : List.of("afterimage_skim_mirror", "afterimage_skim_fast_mirror", "afterimage_low_pass_mirror",
                        "afterimage_climb_mirror", "afterimage_dive_mirror")) {
                    expect(CLIPS.contains(clip), "a left-handed hero flies the mirrored " + clip);
                }
            }
        }));
        legs.add(new Leg("run-out", 120, t -> {
            if (t == 0) { release(); teleport(FIELD_X, GROUND + 2.5, 40, 0, 10); third(); flag = false; landedAt = -1; }
            if (t == 6) { teleport(FIELD_X, GROUND + 2.5, 40, 0, 10); hold(true, false); }
            if (!flag && t > 8 && player().onGround()) { flag = true; landedAt = t; release(); }
            if (flag && t == landedAt + 4) shot("27-touchdown-run");
            // and straight back up with forward held: the power is still on, so a double jump lifts off (H would switch it off)
            if (flag && t == landedAt + 30) mc().options.keyUp.setDown(true);
            if (flag && t == landedAt + 31) mc().options.keyJump.setDown(true);
            if (flag && t == landedAt + 32) mc().options.keyJump.setDown(false);
            if (flag && t == landedAt + 34) mc().options.keyJump.setDown(true);
            if (flag && t == landedAt + 36) shot("28-launch-stride");
            if (flag && t == landedAt + 50) release();
            if (t == 119) {
                expect(flag, "a shallow approach at cruise touches down");
                expect(CLIPS.contains("touchdown_run"), "a fast, soft touchdown runs itself out");
                expect(CLIPS.contains("launch_stride"), "taking off with forward held strides into the launch");
            }
        }));
        legs.add(new Leg("soft-landing", 90, t -> {
            if (t == 0) { release(); teleport(FIELD_X, GROUND + 3, 80, 0, 0); third(); flag = false; }
            if (t == 6) teleport(FIELD_X, GROUND + 3, 80, 0, 0);
            if (t == 10) mc().options.keyShift.setDown(true);
            if (!flag && t > 10 && player().onGround()) { flag = true; release(); }
            if (t == 89) {
                release();
                expect(flag, "sinking straight down sets the hero on the ground");
                expect(CLIPS.contains("touchdown_step"), "a slow touchdown steps down");
            }
        }));
    }

    /** Open ground for the outfit legs. */
    private static final int WARDROBE_X = -190;

    /**
     * What the player wears and holds stays on the rig in flight: armor in every slot (dyed leather too), a sword and a
     * shield, the slim arms and a cape on a slim skin, and an elytra on the back. Each phase records what the rig drew.
     */
    private void addOutfitLegs() {
        legs.add(new Leg("outfit-armor", 110, t -> {
            if (t == 0) {
                release(); teleport(WARDROBE_X, GROUND + 8, -200, 0, 0); third();
                ItemStack legs = new ItemStack(Items.LEATHER_LEGGINGS);
                legs.set(net.minecraft.core.component.DataComponents.DYED_COLOR, new net.minecraft.world.item.component.DyedItemColor(0xB02E26, true));
                dress(new ItemStack(Items.DIAMOND_HELMET), new ItemStack(Items.IRON_CHESTPLATE), legs, new ItemStack(Items.GOLDEN_BOOTS),
                        new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHIELD));
            }
            // after a landing the power is still on but not flying, and the course's own H tap switched it off: back up
            if (t == 8 && !FlightController.powered()) click(FlightClient.TOGGLE);
            // what the rig draws is counted once the server has swapped the outfit
            if (t == 10) outfit = "armor";
            if (t == 6) teleport(WARDROBE_X, GROUND + 8, -200, 0, 0);
            if (t == 16) mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (t == 30) shot("29-outfit-hover-front");
            if (t == 34) third();
            if (t == 40) hold(true, false);
            if (t >= 66 && t < 84) turn(5, 0);
            if (t == 74) shot("30-outfit-cruise-carve");
            if (t == 109) {
                release();
                for (String slot : List.of("head", "chest", "legs", "feet")) {
                    expect(drawn("armor", "armor:" + slot), "the rig draws the worn " + slot + " armor in flight");
                }
                expect(drawn("armor", "held:thirdperson_righthand:diamond_sword"), "the rig draws the sword in the main hand");
                expect(drawn("armor", "held:thirdperson_lefthand:shield"), "the rig draws the shield in the off hand");
                expect(drawn("armor", "arms:wide") && !drawn("armor", "arms:slim"), "a wide skin flies with wide arms");
                expect(FlightController.powered(), "the outfit legs fly in hero flight");
            }
        }));
        legs.add(new Leg("outfit-slim", 110, t -> {
            if (t == 0) {
                release(); teleport(WARDROBE_X, GROUND + 8, -160, 0, 0); third(); slimCaped = true;
                dress(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, new ItemStack(Items.BOW), new ItemStack(Items.TORCH));
            }
            // what the rig draws is counted once the server has swapped the outfit
            if (t == 10) outfit = "slim";
            if (t == 6) teleport(WARDROBE_X, GROUND + 8, -160, 0, 0);
            if (t == 16) mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (t == 30) shot("31-slim-hover-front");
            if (t == 34) third();
            if (t == 40) hold(true, true);
            if (t == 74) shot("32-slim-cape-cruise");
            if (t == 109) {
                release();
                expect(drawn("slim", "arms:slim") && !drawn("slim", "arms:wide"), "a slim skin flies with slim arms (3 pixels wide)");
                expect(drawn("slim", "cape"), "the player's cape drapes from the rig");
                expect(drawn("slim", "held:thirdperson_righthand:bow") && drawn("slim", "held:thirdperson_lefthand:torch"),
                        "the rig draws the bow and the torch in their hands");
                expect(DRAWN.getOrDefault("slim", java.util.Set.of()).stream().noneMatch(d -> d.startsWith("armor:")),
                        "no armor is drawn once it is taken off");
            }
        }));
        legs.add(new Leg("outfit-elytra", 90, t -> {
            if (t == 0) {
                release(); teleport(WARDROBE_X, GROUND + 8, -120, 0, 0); third();
                dress(ItemStack.EMPTY, new ItemStack(Items.ELYTRA), ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
            }
            // what the rig draws is counted once the server has swapped the outfit
            if (t == 10) outfit = "elytra";
            if (t == 6) teleport(WARDROBE_X, GROUND + 8, -120, 0, 0);
            if (t == 24) shot("33-elytra-hover-back");
            if (t == 30) hold(true, false);
            if (t == 60) shot("34-elytra-cruise");
            if (t == 89) {
                release();
                expect(drawn("elytra", "elytra"), "a worn elytra is drawn folded on the rig's back");
                expect(!drawn("elytra", "cape"), "the cape gives way to the elytra, as on the regular model");
                slimCaped = false;
                outfit = "none";
                dress(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
            }
        }));
        powerLegs();
        wheelLegs();
        focusLeg();
        chargeLegs();
        lowFxLegs();
        witnessLegs();
        perfLegs();
    }

    // ------------------------------------------------------------------ the wheel, in use

    private int wheelSlot, pauseTicks;
    private boolean closePause;
    private com.axther.heros.core.power.Power wheelBefore;

    private static com.axther.heros.core.power.Power sel() {
        return com.axther.heros.core.client.power.PowerClient.selected();
    }

    private static void key(KeyMapping k) {
        KeyMapping.click(k.getKey());
    }

    /**
     * The two pages, the page key, keyboard stepping, Escape, the dead zone, a long hold, held cast then wheel, the
     * hotbar left alone by scrolling, the compact wheel, a big GUI scale, ultimates switched off, and night.
     */
    private void wheelLegs() {
        legs.add(new Leg("wheel-pages", 190, t -> {
            var W = com.axther.heros.core.client.power.PowerClient.WHEEL;
            if (t == 0) {
                release(); teleport(POWER_X, GROUND + 6, 30, 0, 10); third();
                com.axther.heros.core.power.PowerTestAccess.destructive(false);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.EMBER);
            }
            if (t == 5) W.setDown(true);
            if (t == 12) {
                shot("p00-wheel-powers");
                expect(com.axther.heros.core.client.power.PowerWheel.isOpen() && com.axther.heros.core.client.power.PowerWheel.page() == com.axther.heros.core.power.PowerTabs.Tab.POWERS,
                        "the wheel opens on the equipped power's page (Powers)");
                expect(com.axther.heros.core.client.power.PowerWheel.hovered() == com.axther.heros.core.power.PowerTabs.slot(com.axther.heros.core.power.Power.EMBER),
                        "and points at the equipped power");
            }
            if (t == 13) key(com.axther.heros.core.client.power.PowerClient.WHEEL_TAB);
            if (t == 17) {
                shot("p00-wheel-ultimates");
                expect(com.axther.heros.core.client.power.PowerWheel.page() == com.axther.heros.core.power.PowerTabs.Tab.ULTIMATES, "the page key shows the Ultimates page");
                expect(sel() == com.axther.heros.core.power.Power.EMBER, "switching page equips nothing");
                wheelSlot = com.axther.heros.core.client.power.PowerWheel.hovered();
            }
            if (t == 18 || t == 19) key(com.axther.heros.core.client.power.PowerClient.WHEEL_RIGHT);
            if (t == 23) W.setDown(false);
            if (t == 26) {
                var want = com.axther.heros.core.power.PowerTabs.members(com.axther.heros.core.power.PowerTabs.Tab.ULTIMATES)
                        .get(com.axther.heros.core.power.PowerTabs.step(com.axther.heros.core.power.PowerTabs.Tab.ULTIMATES, wheelSlot, 2));
                expect(sel() == want, "two steps with the keyboard and a release equip " + want + " (got " + sel() + ")");
                wheelBefore = sel();
            }
            // Escape while browsing: nothing changes
            if (t == 30) W.setDown(true);
            if (t == 33) key(com.axther.heros.core.client.power.PowerClient.WHEEL_TAB);
            if (t == 35) {
                closePause = true;
                pauseTicks = 0;
                mc().setScreen(new net.minecraft.client.gui.screens.PauseScreen(true));
            }
            if (t == 38) W.setDown(false);
            if (t == 41) expect(sel() == wheelBefore && !com.axther.heros.core.client.power.PowerWheel.isOpen(), "Escape while browsing keeps the equipped power");
            // the dead zone: out and back to the middle keeps it
            if (t == 45) { wheelBefore = sel(); W.setDown(true); }
            // out to the rim and straight back to the middle (each stroke is half the wheel's radius)
            if (t >= 48 && t < 50) com.axther.heros.core.client.power.PowerWheel.mouse(70, 0);
            if (t >= 52 && t < 54) com.axther.heros.core.client.power.PowerWheel.mouse(-70, 0);
            if (t == 57) W.setDown(false);
            if (t == 60) expect(sel() == wheelBefore, "pointing back into the middle keeps the equipped power");
            // a long hold without moving keeps it
            if (t == 62) { wheelBefore = sel(); W.setDown(true); }
            if (t == 78) W.setDown(false);
            if (t == 81) expect(sel() == wheelBefore, "a long hold without moving keeps the equipped power");
            // held cast, then the wheel key: the wheel stays shut and the charge goes on
            if (t == 84) {
                // a charge aimed at the open sky (Ember's bolt spends itself in the air), so later shots stay clean
                setLook(0, -60);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.EMBER);
                var srv = mc().getSingleplayerServer();
                var uid = player().getUUID();
                srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
            }
            if (t == 86) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 92) W.setDown(true);
            if (t == 98) {
                expect(!com.axther.heros.core.client.power.PowerWheel.isOpen(), "the wheel key does not open the wheel over a held cast");
                expect(com.axther.heros.core.client.power.PowerClient.casting() && com.axther.heros.core.client.power.PowerPostAccess.gathering() > 0,
                        "and the held charge goes on gathering (no release)");
            }
            if (t == 100) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 104) expect(!com.axther.heros.core.client.power.PowerWheel.isOpen(), "the wheel key still held after the cast is let go does not open it");
            if (t == 106) W.setDown(false);
            if (t == 108) W.setDown(true);
            if (t == 111) expect(com.axther.heros.core.client.power.PowerWheel.isOpen(), "a fresh press opens it");
            if (t == 112) W.setDown(false);
            if (t == 115) {
                expect(sel() == com.axther.heros.core.power.PowerTabs.next(com.axther.heros.core.power.Power.EMBER), "a tap steps to the next power on the page (" + sel() + ")");
                setLook(0, 10);
            }
            // scrolling the wheel never moves the hotbar
            if (t == 118) { wheelSlot = player().getInventory().selected; W.setDown(true); }
            if (t == 121 || t == 122) scroll(-1);
            if (t == 124) {
                expect(player().getInventory().selected == wheelSlot, "scrolling on the wheel leaves the hotbar slot alone");
                W.setDown(false);
            }
            // the compact wheel, and a big GUI scale
            if (t == 128) { com.axther.heros.core.client.power.PowerClientConfig.COMPACT_WHEEL.set(true); W.setDown(true); }
            if (t == 132) shot("p00-wheel-compact");
            if (t == 133) { W.setDown(false); com.axther.heros.core.client.power.PowerClientConfig.COMPACT_WHEEL.set(false); }
            if (t == 136) { mc().options.guiScale().set(2); mc().resizeDisplay(); W.setDown(true); }
            if (t == 140) shot("p00-wheel-guiscale2");
            if (t == 141) { W.setDown(false); mc().options.guiScale().set(0); mc().resizeDisplay(); }
            // the server switches ultimates off: the page is locked and choosing from it is refused
            if (t == 145) {
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.EMBER);
                com.axther.heros.core.client.power.PowerClient.onRules(new com.axther.heros.core.power.PowerPayloads.Rules(true, false, false, 2.5f));
                W.setDown(true);
            }
            if (t == 147) key(com.axther.heros.core.client.power.PowerClient.WHEEL_TAB);
            if (t == 150) shot("p00-wheel-ultimates-off");
            if (t == 151) key(com.axther.heros.core.client.power.PowerClient.WHEEL_RIGHT);
            if (t == 153) W.setDown(false);
            if (t == 156) {
                expect(sel() == com.axther.heros.core.power.Power.EMBER, "with ultimates off, choosing from the locked page is refused");
                com.axther.heros.core.client.power.PowerClient.onRules(new com.axther.heros.core.power.PowerPayloads.Rules(true, true, true, 2.5f));
            }
            // at night, against the dark
            if (t == 160) {
                var srv = mc().getSingleplayerServer();
                srv.execute(() -> srv.overworld().setDayTime(18000));
            }
            if (t == 170) W.setDown(true);
            if (t == 176) shot("p00-wheel-night");
            if (t == 177) W.setDown(false);
            if (t == 180) {
                var srv = mc().getSingleplayerServer();
                srv.execute(() -> srv.overworld().setDayTime(6000));
                com.axther.heros.core.power.PowerTestAccess.destructive(null);
            }
        }));
    }

    /** Focus lost mid-charge: the charge is dropped, nothing goes off, and the camera does not jump. */
    private void focusLeg() {
        legs.add(new Leg("focus-cancel", 60, t -> {
            if (t == 0) {
                release(); teleport(POWER_X, GROUND + 6, 60, 0, 10); third();
                com.axther.heros.core.power.PowerTestAccess.destructive(false);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.STARFALL);
                var srv = mc().getSingleplayerServer();
                var uid = player().getUUID();
                srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
            }
            if (t == 6) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 20) mc().setWindowActive(false);
            if (t == 22) mc().setWindowActive(true);
            if (t == 26) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 40) {
                expect(!com.axther.heros.core.client.power.PowerClient.casting() && com.axther.heros.core.client.power.PowerPostAccess.gathering() == 0,
                        "losing focus mid-charge drops the charge");
                expect(com.axther.heros.core.client.power.SpellFx.running(com.axther.heros.core.power.Power.STARFALL) == 0, "and nothing is cast: no release on a cancel");
            }
            if (t == 59) com.axther.heros.core.power.PowerTestAccess.destructive(null);
        }));
    }

    private void scroll(double amount) {
        try {
            var m = net.minecraft.client.MouseHandler.class.getDeclaredMethod("onScroll", long.class, double.class, double.class);
            m.setAccessible(true);
            m.invoke(mc().mouseHandler, mc().getWindow().getWindow(), 0.0, amount);
        } catch (ReflectiveOperationException e) {
            expect(false, "could not scroll the mouse: " + e);
        }
    }

    // ------------------------------------------------------------------ tap against full, every chargeable

    /**
     * Each power that charges, cast with a tap and then at full charge from the same spot, photographed at the same
     * moments after letting go. Destruction is off here, so this is also how they look on a protected server.
     */
    private void chargeLegs() {
        Object[][] list = {
                {com.axther.heros.core.power.Power.EMBER, new int[]{4, 9, 16}, 30, 14f, 2f},
                {com.axther.heros.core.power.Power.CRIMSON_RIFT, new int[]{36, 41, 50}, 70, 14f, 6f},
                {com.axther.heros.core.power.Power.BLACK_SUN, new int[]{90, 112, 122}, 150, 6f, -10f},
                {com.axther.heros.core.power.Power.DETONATION, new int[]{30, 37, 90}, 130, 10f, -10f},
                {com.axther.heros.core.power.Power.SINGULARITY, new int[]{80, 99, 106}, 125, 10f, 2f},
                {com.axther.heros.core.power.Power.STARFALL, new int[]{115, 128, 150}, 180, 4f, -14f},
                {com.axther.heros.core.power.Power.ZENITH, new int[]{150, 176, 210}, 240, 2f, -20f},
        };
        for (Object[] row : list) {
            var power = (com.axther.heros.core.power.Power) row[0];
            int[] ages = (int[]) row[1];
            int life = (int) row[2];
            float pitch = (float) row[3], look = (float) row[4];
            for (boolean full : new boolean[]{false, true}) {
                int hold = full ? com.axther.heros.core.power.Overcharge.FULL + 8 : 1;
                int out = 10 + hold;
                String name = (full ? "full-" : "tap-") + power.id;
                legs.add(new Leg(name, out + life, t -> {
                    if (t == 0) {
                        release(); teleport(POWER_X - 400, GROUND + 6, 0, 0, pitch); third();
                        com.axther.heros.core.power.PowerTestAccess.destructive(false);
                        com.axther.heros.core.client.power.PowerClient.choose(power);
                        var srv = mc().getSingleplayerServer();
                        var uid = player().getUUID();
                        srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
                    }
                    if (t == 10) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
                    if (t == 10 + hold) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
                    if (t == out + 2) setLook(22, look);
                    for (int a : ages) if (t == out + a) shot(String.format("c-%s-%s-%03d", power.id, full ? "full" : "tap", a));
                    if (t == out + 4) {
                        float sc = com.axther.heros.core.client.power.PowerPostAccess.lastScale();
                        expect(full ? sc > 2.2f : sc < 1.01f, name + " went off x" + fmt(sc));
                    }
                    if (t == out + life - 1) com.axther.heros.core.power.PowerTestAccess.destructive(null);
                }));
            }
        }
    }

    // ------------------------------------------------------------------ reduced effects, no post pipeline

    /** Reduced effects on and the post pipeline off: every shape must still be there, drawn as plain world geometry. */
    private void lowFxLegs() {
        com.axther.heros.core.power.Power[] four = {com.axther.heros.core.power.Power.CRIMSON_RIFT, com.axther.heros.core.power.Power.HORIZON_CLEAVE,
                com.axther.heros.core.power.Power.BLACK_SUN, com.axther.heros.core.power.Power.SINGULARITY};
        int[][] ages = {{38, 42, 50}, {18, 24, 34}, {80, 112, 125}, {80, 99, 104}};
        for (int i = 0; i < four.length; i++) {
            var power = four[i];
            int[] at = ages[i];
            legs.add(new Leg("lowfx-" + power.id, at[2] + 20, t -> {
                if (t == 0) {
                    release(); teleport(POWER_X - 400, GROUND + 6, 60, 0, power == com.axther.heros.core.power.Power.HORIZON_CLEAVE ? 0 : 12); third();
                    com.axther.heros.core.client.power.PowerClientConfig.REDUCED_EFFECTS.set(true);
                    com.axther.heros.core.client.fx.VisualConfig.POST_EFFECTS.set(false);
                    com.axther.heros.core.power.PowerTestAccess.destructive(false);
                    com.axther.heros.core.client.power.PowerClient.choose(power);
                    var srv = mc().getSingleplayerServer();
                    var uid = player().getUUID();
                    srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
                    mostMarks = 0;
                }
                if (t == 8) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
                if (t == 9) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
                if (t == 11) setLook(24, power == com.axther.heros.core.power.Power.HORIZON_CLEAVE ? 30 : -6);
                for (int a : at) if (t == 9 + a) shot(String.format("l-%s-%03d", power.id, a));
                if (t == at[2] + 19) {
                    expect(!com.axther.heros.core.client.power.PowerPost.attached(), power.id + " with post effects off attaches no post pipeline");
                    expect(mostMarks > 0, power.id + " still draws its shape as world geometry with post effects off (" + mostMarks + ")");
                    com.axther.heros.core.client.power.PowerClientConfig.REDUCED_EFFECTS.set(false);
                    com.axther.heros.core.client.fx.VisualConfig.POST_EFFECTS.set(true);
                    com.axther.heros.core.power.PowerTestAccess.destructive(null);
                }
            }));
        }
    }

    // ------------------------------------------------------------------ the witness wall

    /**
     * Identical pale walls, posts and a water trough, one station per power, far enough apart that no blast reaches the
     * next. Each power is fired at its own copy from the same spot, and photographed from the same stationary camera with
     * the HUD hidden: the damage should name the power. Then a block is placed in the ruins as a player would, Rewind is
     * cast, and every block of the station must be back except that one, which stays.
     */
    private static final int WITNESS_X0 = 600, WITNESS_Z = 400, WITNESS_STEP = 240;
    private final java.util.Map<BlockPos, BlockState> witnessBefore = new java.util.HashMap<>();
    private BlockPos witnessMark;
    private int witnessMismatch = -1;
    private boolean witnessMarkKept;

    private void witnessLegs() {
        com.axther.heros.core.power.Power[] powers = {com.axther.heros.core.power.Power.CRIMSON_RIFT, com.axther.heros.core.power.Power.HORIZON_CLEAVE,
                com.axther.heros.core.power.Power.FROST, com.axther.heros.core.power.Power.BLACK_SUN, com.axther.heros.core.power.Power.STARFALL,
                com.axther.heros.core.power.Power.DETONATION, com.axther.heros.core.power.Power.SINGULARITY, com.axther.heros.core.power.Power.ZENITH,
                com.axther.heros.core.power.Power.EMBER};
        int[] settle = {80, 60, 40, 150, 200, 120, 130, 260, 40};
        int[][] mids = {{36, 41, 48}, {18, 24, 34}, {2, 6, 14}, {60, 108, 114}, {100, 126, 140}, {30, 36, 60}, {80, 101, 110}, {150, 172, 200}, {6, 9, 14}};
        for (int i = 0; i < powers.length; i++) witnessLeg(powers[i], WITNESS_X0 + i * WITNESS_STEP, settle[i], mids[i]);
    }

    private static float yawTo(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    private static float pitchTo(double dx, double dy, double dz) {
        return (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
    }

    private void witnessCamera(int sx) {
        double cx = sx + 0.5 - 17, cy = GROUND + 9, cz = WITNESS_Z + 0.5 - 3;
        double tx = sx + 0.5, ty = GROUND + 3, tz = WITNESS_Z + 14;
        teleport(cx, cy, cz, yawTo(tx - cx, tz - cz), pitchTo(tx - cx, ty - cy, tz - cz));
    }

    private void witnessLeg(com.axther.heros.core.power.Power power, int sx, int settle, int[] mids) {
        int cast = 46, rewindAt = cast + settle + 6, length = rewindAt + 150;
        String id = power.id;
        legs.add(new Leg("witness-" + id, length, t -> {
            var srv = mc().getSingleplayerServer();
            if (t == 0) {
                release();
                buildWitness(sx);
                witnessMismatch = -1;
                witnessMark = null;
                com.axther.heros.core.power.PowerTestAccess.destructive(true);
                com.axther.heros.core.client.power.PowerClient.choose(power);
                var uid = player().getUUID();
                srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
                mc().options.setCameraType(CameraType.FIRST_PERSON);
                witnessCamera(sx);
            }
            if (t == 2) mc().options.hideGui = true;
            // the far chunks load first
            if (t == 36) shot("w-" + id + "-0-before");
            // the caster on the ground before the wall, aiming at its foot
            if (t == 38) teleport(sx + 0.5, GROUND, WITNESS_Z + 0.5, 0, 6);
            if (t == cast) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == cast + 1) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == cast + 2) witnessCamera(sx);
            for (int m : mids) if (t == cast + 1 + m) shot(String.format("w-%s-1-%03d", id, m));
            if (t == cast + settle) shot("w-" + id + "-2-after");
            if (t == cast + settle + 2) {
                // a player builds in the ruins after the fight: one block where the wall stood, now gone (or before it)
                srv.execute(() -> {
                    var level = srv.overworld();
                    BlockPos mark = null;
                    for (int y = 1; y < 6 && mark == null; y++) for (int x = -5; x <= 5 && mark == null; x++) {
                        BlockPos p = new BlockPos(sx + x, GROUND + y, WITNESS_Z + 14);
                        if (level.getBlockState(p).isAir()) mark = p;
                    }
                    if (mark == null) mark = new BlockPos(sx + 7, GROUND, WITNESS_Z + 13);
                    level.setBlock(mark, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
                    witnessMark = mark;
                });
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.REWIND);
            }
            if (t == rewindAt) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == rewindAt + 1) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == rewindAt + 4) expect(com.axther.heros.core.client.power.SpellFx.running() > 0 && com.axther.heros.core.client.power.PowerClient.selected() == com.axther.heros.core.power.Power.REWIND,
                    "Rewind is cast at the " + id + " station");
            if (t == rewindAt + 26) shot("w-" + id + "-3-rewinding");
            if (t == rewindAt + 40) shot("w-" + id + "-3-rewinding-b");
            if (t == rewindAt + 140) {
                shot("w-" + id + "-4-rewound");
                srv.execute(() -> {
                    var level = srv.overworld();
                    int bad = 0;
                    for (var e : witnessBefore.entrySet()) {
                        if (e.getKey().equals(witnessMark)) continue;
                        if (!level.getBlockState(e.getKey()).is(e.getValue().getBlock())) {
                            if (bad < 6) System.out.println("COURSE_NOTE witness " + id + " block at " + e.getKey().toShortString() + " is "
                                    + level.getBlockState(e.getKey()) + ", was " + e.getValue());
                            bad++;
                        }
                    }
                    witnessMarkKept = witnessMark != null && level.getBlockState(witnessMark).is(Blocks.GOLD_BLOCK);
                    witnessMismatch = bad;
                });
            }
            if (t == length - 1) {
                mc().options.hideGui = false;
                com.axther.heros.core.power.PowerTestAccess.destructive(null);
                expect(witnessMismatch == 0, "after Rewind every block of the " + id + " witness station is back (" + witnessMismatch + " differ)");
                expect(witnessMarkKept, "the block a player placed after the " + id + " fight stays through Rewind");
                srv.execute(() -> { if (witnessMark != null) srv.overworld().setBlock(witnessMark, Blocks.AIR.defaultBlockState(), 3); });
            }
        }));
    }

    /** The station: a pale wall across the aim, posts behind it and a water trough before it; its blocks recorded. */
    private void buildWitness(int sx) {
        var srv = mc().getSingleplayerServer();
        srv.execute(() -> {
            var level = srv.overworld();
            int z0 = WITNESS_Z;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            // a stone footing under the wall and the posts: grass under a built wall dies on its own, whatever powers do
            for (int x = -7; x <= 7; x++) for (int z = 13; z <= 21; z++) level.setBlock(m.set(sx + x, GROUND - 1, z0 + z), Blocks.SMOOTH_STONE.defaultBlockState(), 3);
            for (int x = -6; x <= 6; x++) for (int y = 0; y <= 6; y++) level.setBlock(m.set(sx + x, GROUND + y, z0 + 14), Blocks.WHITE_CONCRETE.defaultBlockState(), 3);
            for (int x = -6; x <= 6; x += 3) for (int y = 0; y <= 7; y++) level.setBlock(m.set(sx + x, GROUND + y, z0 + 20), Blocks.QUARTZ_PILLAR.defaultBlockState(), 3);
            for (int x = -3; x <= 3; x++) for (int z = 9; z <= 11; z++) level.setBlock(m.set(sx + x, GROUND - 1, z0 + z), Blocks.WATER.defaultBlockState(), 3);
            witnessBefore.clear();
            for (int x = -12; x <= 12; x++) for (int y = -3; y <= 12; y++) for (int z = -2; z <= 26; z++) {
                BlockPos p = new BlockPos(sx + x, GROUND + y, z0 + z);
                witnessBefore.put(p, level.getBlockState(p));
            }
        });
    }

    // ------------------------------------------------------------------ performance scenes

    /**
     * The same three scenes on every build, at the same camera: an ordinary fight, one fully charged Zenith, and five
     * ultimates at once followed by Rewind. Frame times come from the per-leg table; server tick times and peak terrain
     * work are sampled here.
     */
    private static final int PERF_X = 3000, PERF_Z = 400;
    private final Map<String, List<Long>> serverTicks = new LinkedHashMap<>();
    private final Map<String, int[]> peaks = new LinkedHashMap<>();
    private int lastServerTick = -1;

    private void sampleServer() {
        var srv = mc().getSingleplayerServer();
        if (srv == null) return;
        String name = legName();
        if (!name.startsWith("perf") && !name.startsWith("witness")) {
            lastServerTick = srv.getTickCount();
            return;
        }
        int now = srv.getTickCount();
        long[] times = srv.getTickTimesNanos();
        if (lastServerTick >= 0) {
            for (int t = Math.max(lastServerTick + 1, now - 99); t <= now; t++) serverTicks.computeIfAbsent(name, k -> new ArrayList<>()).add(times[t % times.length]);
        }
        lastServerTick = now;
        int displays = 0;
        for (var e : mc().level.entitiesForRendering()) if (e instanceof net.minecraft.world.entity.Display.BlockDisplay) displays++;
        int[] p = peaks.computeIfAbsent(name, k -> new int[3]);
        p[0] = Math.max(p[0], com.axther.heros.core.power.PowerTerrain.jobs());
        p[1] = Math.max(p[1], displays);
        p[2] = Math.max(p[2], com.axther.heros.core.power.PowerTerrain.flying());
    }

    private void perfCast(com.axther.heros.core.power.Power power, int t, int at) {
        if (t == at) {
            com.axther.heros.core.client.power.PowerClient.choose(power);
            com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
        }
        if (t == at + 1) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
    }

    private void perfStart() {
        release();
        var srv = mc().getSingleplayerServer();
        var uid = player().getUUID();
        srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(uid)));
        teleport(PERF_X + 0.5, GROUND + 6, PERF_Z + 0.5, 0, 10);
        third();
    }

    private void perfLegs() {
        legs.add(new Leg("perf-fight", 200, t -> {
            if (t == 0) { perfStart(); com.axther.heros.core.power.PowerTestAccess.destructive(true); spawnPigsAt(PERF_X, PERF_Z, 14, 6); }
            perfCast(com.axther.heros.core.power.Power.EMBER, t, 10);
            perfCast(com.axther.heros.core.power.Power.FROST, t, 30);
            perfCast(com.axther.heros.core.power.Power.EMBER, t, 50);
            perfCast(com.axther.heros.core.power.Power.EMBER, t, 75);
            if (t == 100) { com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.TELEKINESIS); com.axther.heros.core.client.power.PowerClient.CAST.setDown(true); }
            if (t == 140) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            perfCast(com.axther.heros.core.power.Power.FROST, t, 160);
            if (t == 120) shot("perf-fight");
        }));
        legs.add(new Leg("perf-zenith", 400, t -> {
            int hold = com.axther.heros.core.power.Overcharge.FULL + 8;
            if (t == 0) { perfStart(); setLook(0, 30); }
            if (t == 6) { com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.ZENITH); com.axther.heros.core.client.power.PowerClient.CAST.setDown(true); }
            if (t == 6 + hold) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 6 + hold + 4) setLook(20, -6);
            if (t == 6 + hold + 175) shot("perf-zenith");
        }));
        legs.add(new Leg("perf-storm", 420, t -> {
            if (t == 0) { perfStart(); setLook(0, 22); }
            com.axther.heros.core.power.Power[] five = {com.axther.heros.core.power.Power.BLACK_SUN, com.axther.heros.core.power.Power.DETONATION,
                    com.axther.heros.core.power.Power.SINGULARITY, com.axther.heros.core.power.Power.TEMPEST, com.axther.heros.core.power.Power.STARFALL};
            for (int i = 0; i < five.length; i++) perfCast(five[i], t, 6 + i * 4);
            if (t == 30) setLook(20, -4);
            if (t == 130) shot("perf-storm");
            perfCast(com.axther.heros.core.power.Power.REWIND, t, 240);
            if (t == 419) com.axther.heros.core.power.PowerTestAccess.destructive(null);
        }));
    }

    private void spawnPigsAt(double x, double z, double ahead, int n) {
        var srv = mc().getSingleplayerServer();
        srv.execute(() -> {
            var level = srv.overworld();
            for (int i = 0; i < n; i++) {
                var pig = net.minecraft.world.entity.EntityType.PIG.create(level);
                if (pig == null) continue;
                pig.moveTo(x + (i - (n - 1) / 2.0) * 2.5, GROUND, z + ahead + (i % 2) * 2, 0, 0);
                level.addFreshEntity(pig);
            }
        });
    }

    // ------------------------------------------------------------------ powers

    private static final int POWER_X = -220;
    private boolean pipelineSeen;
    private int mostDescribed, mostShards;

    private void powerLegs() {
        legs.add(new Leg("power-wheel", 40, t -> {
            if (t == 0) { release(); teleport(POWER_X, GROUND + 6, 0, 0, 10); third(); com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.TELEKINESIS); }
            if (t == 5) com.axther.heros.core.client.power.PowerClient.WHEEL.setDown(true);
            if (t >= 8 && t < 13) com.axther.heros.core.client.power.PowerWheel.mouse(40, 30);
            if (t == 14) shot("p00-power-wheel");
            if (t == 16) com.axther.heros.core.client.power.PowerClient.WHEEL.setDown(false);
            if (t == 20) {
                var picked = com.axther.heros.core.client.power.PowerClient.selected();
                expect(picked != com.axther.heros.core.power.Power.TELEKINESIS, "pointing on the wheel and letting go chooses that power: " + picked);
                flag = false;
                landedAt = picked.ordinal();
                com.axther.heros.core.client.power.PowerClient.WHEEL.setDown(true);
            }
            if (t == 21) com.axther.heros.core.client.power.PowerClient.WHEEL.setDown(false);
            if (t == 26) {
                int now = com.axther.heros.core.client.power.PowerClient.selected().ordinal();
                var want = com.axther.heros.core.power.PowerTabs.next(com.axther.heros.core.power.Power.values()[landedAt]);
                expect(now == want.ordinal(), "a quick tap of the wheel key steps to the next power on the same page (" + want + ")");
            }
        }));
        legs.add(new Leg("power-telekinesis", 70, t -> {
            if (t == 0) {
                release(); teleport(POWER_X, GROUND + 1.2, 0, 0, 18); third();
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.TELEKINESIS);
                spawnPigs(POWER_X, 0, 5, 1);
            }
            if (t == 8) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 14) setLook(0, -18);
            if (t == 28) mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (t == 30) {
                expect(com.axther.heros.core.client.power.PowerPostAccess.gripping(), "holding the cast key grips the pig in front and holds it up");
                // from the side, so the brackets and the tension lines are not hidden behind the hero
                mc().options.setCameraType(CameraType.THIRD_PERSON_BACK);
                setLook(70, 10);
            }
            if (t == 33) shot("p01-telekinesis-hold");
            if (t == 34) setLook(0, -18);
            if (t == 40) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 41) setLook(60, 4);
            if (t == 43) shot("p02-telekinesis-throw");
        }));
        // after each cast the camera turns aside (yaw, pitch) so the hero does not hide the set piece
        castLeg("power-ember", com.axther.heros.core.power.Power.EMBER, 90, 4, new int[]{5, 9, 14, 20, 30, 50, 80}, 1, 14, 2);
        castLeg("power-frost", com.axther.heros.core.power.Power.FROST, 40, 4, new int[]{3, 8, 20}, 0, 24, 6);
        castLeg("power-crimson-rift", com.axther.heros.core.power.Power.CRIMSON_RIFT, 90, 14, new int[]{20, 38, 40, 41, 42, 46, 54}, 2, 24, 8);
        castLeg("power-black-sun", com.axther.heros.core.power.Power.BLACK_SUN, 150, 6, new int[]{24, 60, 100, 112}, 2, 22, -10);
        castLeg("power-detonation", com.axther.heros.core.power.Power.DETONATION, 320, 10, new int[]{18, 31, 34, 35, 36, 37, 44, 60, 80, 110, 160, 230, 300}, 3, 26, -10);
        castLeg("power-singularity", com.axther.heros.core.power.Power.SINGULARITY, 130, 10, new int[]{30, 70, 101}, 2, 22, 2);
        castLeg("power-tempest", com.axther.heros.core.power.Power.TEMPEST, 190, 8, new int[]{14, 50, 110}, 2, 24, -8);
        castLeg("power-rewind", com.axther.heros.core.power.Power.REWIND, 80, 30, new int[]{10, 34}, 1, 0, 38);
        castLeg("power-stasis", com.axther.heros.core.power.Power.STASIS, 160, 26, new int[]{30, 128, 133}, 1, 0, 30);
        castLeg("power-horizon-cleave", com.axther.heros.core.power.Power.HORIZON_CLEAVE, 60, 24, new int[]{10, 19, 24}, 1, 0, 34);
        castLeg("power-starfall", com.axther.heros.core.power.Power.STARFALL, 420, 4, new int[]{14, 40, 66, 92, 112, 125, 126, 127, 140, 160, 200, 260, 330, 400}, 2, 22, -18);
        castLeg("power-zenith", com.axther.heros.core.power.Power.ZENITH, 560, 2, new int[]{40, 100, 140, 165, 170, 171, 172, 173, 176, 185, 200, 210, 240, 300, 380, 460, 540}, 2, 18, -26);
        // view bobbing: walking on the ground beside a set piece, the effects must stay put on the world
        legs.add(new Leg("power-bob-walk", 80, t -> {
            if (t == 0) {
                release(); teleport(POWER_X + 40, GROUND + 0.1, -60, 0, 55);
                mc().options.setCameraType(CameraType.FIRST_PERSON);
                mc().options.bobView().set(true);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.STASIS);
                bobDrift = 0;
                bobMax = 0;
                bobPoint = null;
            }
            if (t == 4 && FlightController.powered()) click(FlightClient.TOGGLE);
            if (t == 10) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 11) {
                com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
                bobPoint = player().position();
            }
            if (t == 22) { mc().options.keyDown.setDown(true); sequence("bob-walk", 26, 62, 1); }
            if (t == 64) mc().options.keyDown.setDown(false);
            if (t == 79) {
                third();
                expect(bobMax > 0.01, "walking on the ground bobs the view (bob " + fmt(bobMax) + ")");
                expect(bobDrift > 2, "walking, 0.11's near-plane view ray swung up to " + fmt(bobDrift)
                        + " px off the true one (why every effect bobbed); the rays now run through the far plane");
            }
        }));
        legs.add(new Leg("power-destruction-and-rewind", 160, t -> {
            if (t == 0) {
                release(); teleport(POWER_X + 90, GROUND + 6, 0, 0, 22); third();
                com.axther.heros.core.power.PowerTestAccess.destructive(true);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.DETONATION);
                buildVillage(POWER_X + 90, 16);
            }
            if (t == 8) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 9) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 9 + com.axther.heros.core.power.ServerSpell.DETONATE + 30) {
                shot("p40-detonation-crater");
                var srv = mc().getSingleplayerServer();
                broken = com.axther.heros.core.power.PowerTerrain.logged(srv.overworld(), player().position(), 48);
                com.axther.heros.core.power.PowerTestAccess.destructive(null);
                expect(broken > 20, "with destruction on, Detonation blasts a real crater (" + broken + " blocks logged)");
                int standing = villageLeft(srv.overworld());
                expect(standing < villageBlocks / 3, "the shock wave flattens the village: " + standing + " of " + villageBlocks + " blocks still stand");
                firesBefore = firesNear(srv.overworld(), player().blockPosition(), 48);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.REWIND);
            }
            if (t == 76) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 77) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 77 + 26) shot("p41-rewind-restoring-a");
            if (t == 77 + 34) shot("p41-rewind-restoring");
            if (t == 77 + 44) {
                shot("p41-rewind-restoring-c");
                int most = com.axther.heros.core.client.power.PowerPostAccess.mostReturning();
                expect(most > 100, "Rewind flies the village home: " + most + " blocks in the air at once");
            }
            if (t == 159) {
                shot("p42-rewind-restored");
                var srv = mc().getSingleplayerServer();
                int left = com.axther.heros.core.power.PowerTerrain.logged(srv.overworld(), player().position(), 48);
                expect(left == 0, "Rewind puts every broken block back (" + left + " of " + broken + " left)");
                int back = villageLeft(srv.overworld());
                expect(back == villageBlocks, "Rewind rebuilds the village: " + back + " of " + villageBlocks + " blocks");
                if (back != villageBlocks) {
                    for (var e : village.entrySet()) {
                        var now = srv.overworld().getBlockState(e.getKey());
                        if (!now.is(e.getValue().getBlock())) System.out.println("COURSE_NOTE village block missing at " + e.getKey().toShortString()
                                + ": wanted " + e.getValue() + ", found " + now + "; still flying " + com.axther.heros.core.power.PowerTerrain.flying());
                    }
                }
                int fires = firesNear(srv.overworld(), player().blockPosition(), 48);
                expect(fires == 0, "Rewind puts out the blast's fire and all it spread to (" + firesBefore + " burning before, " + fires + " after)");
            }
        }));
        // limit break: hold the cast key on Detonation to full charge, then let go; photographed from the front while it
        // gathers (and once from inside the aura), then the blast it lets loose
        legs.add(new Leg("power-overcharge", 560, t -> {
            int hold = com.axther.heros.core.power.Overcharge.FULL + 8;
            if (t == 0) {
                release(); teleport(POWER_X + 260, GROUND + 6, 0, 0, 5);
                mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.DETONATION);
                spawnPigs(POWER_X + 260, 0, 8, 4);
                // Detonation was cast a moment ago in the leg before; this leg starts it fresh
                var srv = mc().getSingleplayerServer();
                var id = player().getUUID();
                srv.execute(() -> com.axther.heros.core.power.PowerTestAccess.resetCooldowns(srv.getPlayerList().getPlayer(id)));
                mostThisLeg = 0;
                gatherSeen = 0;
            }
            if (t == 8) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t > 8 && t < 8 + hold) gatherSeen = Math.max(gatherSeen, com.axther.heros.core.client.power.PowerPostAccess.gathering());
            if (t == 8 + 20) shot("p50-overcharge-gather-020");
            if (t == 8 + 45) shot("p50-overcharge-gather-045");
            if (t == 8 + 56) mc().options.setCameraType(CameraType.FIRST_PERSON);
            if (t == 8 + 60) shot("p50-overcharge-gather-firstperson");
            if (t == 8 + 64) mc().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (t == 8 + hold - 2) shot("p50-overcharge-gather-full");
            if (t == 8 + hold) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            int out = 8 + hold;
            if (t == out + 2) { third(); setLook(30, -14); }
            int[] ages = {com.axther.heros.core.power.ServerSpell.DETONATE - 2, com.axther.heros.core.power.ServerSpell.DETONATE + 1, com.axther.heros.core.power.ServerSpell.DETONATE + 3, com.axther.heros.core.power.ServerSpell.DETONATE + 8, com.axther.heros.core.power.ServerSpell.DETONATE + 30,
                    com.axther.heros.core.power.ServerSpell.DETONATE + 80, com.axther.heros.core.power.ServerSpell.DETONATE + 160, com.axther.heros.core.power.ServerSpell.DETONATE + 260};
            for (int age : ages) if (t == out + 1 + age) shot(String.format("p51-overcharge-blast-%03d", age));
            if (t == out + 6) {
                float scale = com.axther.heros.core.client.power.PowerPostAccess.lastScale();
                expect(gatherSeen > 0, "holding the cast key on Detonation gathers it (seen on the client)");
                expect(scale > 2.2f, "let go at full charge, Detonation went off x" + fmt(scale));
            }
            if (t == 419) {
                expect(mostThisLeg >= 4, "the overcharge draws " + mostThisLeg + " set pieces at once (at least 4)");
                var srv = mc().getSingleplayerServer();
                broken = com.axther.heros.core.power.PowerTerrain.logged(srv.overworld(), player().position(), com.axther.heros.core.power.ServerSpell.REWIND_RADIUS);
                expect(broken > 2000, "the overcharged Detonation broke " + broken + " blocks");
                com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.REWIND);
            }
            // high over the crater, to watch it fill back in
            if (t == 420) teleport(POWER_X + 260 - 40, GROUND + 46, -40, -45, 42);
            if (t == 422) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            for (int k : new int[]{26, 34, 44, 60}) if (t == 422 + k) shot(String.format("p52-overcharge-rewinding-%02d", k));
            if (t == 422 + 61) {
                int most = com.axther.heros.core.client.power.PowerPostAccess.mostReturning();
                expect(most > 300, "Rewind flies the crater home: " + most + " blocks in the air at once");
            }
            if (t == 423) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 559) {
                shot("p52-overcharge-rewound");
                var srv = mc().getSingleplayerServer();
                int left = com.axther.heros.core.power.PowerTerrain.logged(srv.overworld(), player().position(), com.axther.heros.core.power.ServerSpell.REWIND_RADIUS);
                expect(left == 0, "Rewind puts back all the overcharged blast broke (" + left + " of " + broken + " left)");
            }
        }));
        legs.add(new Leg("power-summary", 5, t -> {
            if (t == 4) {
                expect(pipelineSeen, "the powers post pipeline was attached while spells ran");
                expect(mostDescribed >= 4, "a frame described " + mostDescribed + " set pieces at once");
                expect(mostShards > 20, "chunks of ground flew (" + mostShards + " at once)");
                expect(!com.axther.heros.core.client.power.PowerPostAccess.broken(), "the powers shader never failed");
            }
        }));
    }

    private int broken;
    private double bobDrift, bobMax;
    private net.minecraft.world.phys.Vec3 bobPoint;
    private final java.util.Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> village = new java.util.HashMap<>();
    private int villageBlocks;

    /** Trees and a hut around a point ahead, on the server (the destruction leg's target lands among them). */
    private void buildVillage(double x, double z) {
        var srv = mc().getSingleplayerServer();
        village.clear();
        srv.execute(() -> {
            var level = srv.overworld();
            int gy = (int) Math.floor(GROUND);
            java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> put = (p, st) -> {
                level.setBlock(p, st, 3);
                village.put(p.immutable(), st);
            };
            int[][] trees = {{14, 8}, {-12, 18}, {22, -10}, {-26, -6}, {6, 34}, {32, 20}, {-8, -30}, {40, 2}};
            for (int[] tr : trees) {
                int tx = (int) Math.floor(x) + tr[0], tz = (int) Math.floor(z) + tr[1];
                for (int h = 0; h < 5; h++) put.accept(new net.minecraft.core.BlockPos(tx, gy + h, tz), net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 3; dy <= 5; dy++) {
                    if ((dx == 0 && dz == 0 && dy < 5) || Math.abs(dx) + Math.abs(dz) > 3) continue;
                    put.accept(new net.minecraft.core.BlockPos(tx + dx, gy + dy, tz + dz),
                            net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true));
                }
            }
            // a hut of planks with a cobblestone floor ring
            int hx = (int) Math.floor(x) - 18, hz = (int) Math.floor(z) + 6;
            for (int dx = 0; dx < 6; dx++) for (int dz = 0; dz < 6; dz++) for (int dy = 0; dy < 4; dy++) {
                boolean wall = dx == 0 || dz == 0 || dx == 5 || dz == 5;
                if (!wall && dy < 3) continue;
                put.accept(new net.minecraft.core.BlockPos(hx + dx, gy + dy, hz + dz),
                        dy == 3 ? net.minecraft.world.level.block.Blocks.SPRUCE_PLANKS.defaultBlockState() : net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState());
            }
            villageBlocks = village.size();
        });
    }

    /** How many of the village's blocks stand as built. */
    private int firesBefore;

    private static int firesNear(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos c, int r) {
        int n = 0;
        for (var p : net.minecraft.core.BlockPos.betweenClosed(c.offset(-r, -16, -r), c.offset(r, 24, r))) {
            if (level.getBlockState(p).is(net.minecraft.tags.BlockTags.FIRE)) n++;
        }
        return n;
    }

    private int villageLeft(net.minecraft.server.level.ServerLevel level) {
        int n = 0;
        // by block: leaves settle their distance once placed, so the exact state is not compared
        for (var e : village.entrySet()) if (level.getBlockState(e.getKey()).is(e.getValue().getBlock())) n++;
        return n;
    }

    /** Hover, aim, cast once and photograph the spell at the given ages (ticks after the cast). */
    private void castLeg(String name, com.axther.heros.core.power.Power power, int length, float pitch, int[] shots, int minObjects,
                         float viewYaw, float viewPitch) {
        legs.add(new Leg(name, length, t -> {
            if (t == 0) {
                release(); teleport(POWER_X, GROUND + 6, 0, 0, pitch); third();
                com.axther.heros.core.client.power.PowerClient.choose(power);
                spawnPigs(POWER_X, 0, 18, 4);
                mostThisLeg = 0;
            }
            if (t == 8) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 9) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 11) setLook(viewYaw, viewPitch);
            for (int i = 0; i < shots.length; i++) {
                if (t == 9 + shots[i]) shot(String.format("p%02d-%s-%03d", 3 + power.ordinal(), power.id, shots[i]));
            }
            if (t == 12) expect(com.axther.heros.core.client.power.SpellFx.running() > 0, power.id + " starts its look on the client");
            if (t == 0) mostMarks = 0;
            if (t == length - 1) {
                expect(mostThisLeg >= minObjects, power.id + " draws " + mostThisLeg + " set pieces at once (at least " + minObjects + ")");
                expect(mostMarks > 0, power.id + " draws its shape as world geometry too (" + mostMarks + " shapes at most in a frame)");
            }
        }));
    }

    private int mostThisLeg, gatherSeen, mostMarks;

    private void spawnPigs(double x, double z, double ahead, int n) {
        var srv = mc().getSingleplayerServer();
        srv.execute(() -> {
            var level = srv.overworld();
            for (int i = 0; i < n; i++) {
                var pig = net.minecraft.world.entity.EntityType.PIG.create(level);
                if (pig == null) continue;
                pig.moveTo(x + (i - (n - 1) / 2.0) * 2.5, GROUND, z + ahead + (i % 2) * 2, 0, 0);
                level.addFreshEntity(pig);
            }
        });
    }

    private void powerFrame() {
        String ln = legName();
        if (!(ln.startsWith("power") || ln.startsWith("lowfx") || ln.startsWith("tap-") || ln.startsWith("full-") || ln.startsWith("witness") || ln.startsWith("wheel"))) return;
        pipelineSeen |= com.axther.heros.core.client.power.PowerPost.attached();
        int described = com.axther.heros.core.client.power.PowerPost.described();
        mostDescribed = Math.max(mostDescribed, described);
        mostThisLeg = Math.max(mostThisLeg, described);
        mostMarks = Math.max(mostMarks, com.axther.heros.core.client.power.PowerPostAccess.marks());
        // chunks of ground in the air: this client's own (destruction off) and the server's (destruction on)
        int flying = 0;
        for (var e : mc().level.entitiesForRendering()) if (e instanceof net.minecraft.world.entity.Display.BlockDisplay) flying++;
        mostShards = Math.max(mostShards, flying);
        if (legName().equals("power-bob-walk")) bobMax = Math.max(bobMax, Math.abs(player().bob));
        if (legName().equals("power-bob-walk") && bobPoint != null && com.axther.heros.core.client.fx.HeroCamera.valid()) {
            // the view ray through the middle of the screen, rebuilt as 0.11 did (through a point a tenth of a block in
            // front, with Veil's camera, whose view matrix carries the bob) and as now (through the far plane)
            var veil = foundry.veil.api.client.render.VeilRenderSystem.renderer().getCameraMatrices();
            org.joml.Vector4f oldP = veil.getInverseProjectionMatrix().transform(new org.joml.Vector4f(0, 0, 0, 1));
            oldP.div(oldP.w);
            oldP.w = 1;
            veil.getInverseViewMatrix().transform(oldP);
            org.joml.Matrix4f iproj = new org.joml.Matrix4f(com.axther.heros.core.client.fx.HeroCamera.projection()).invert();
            org.joml.Matrix4f iview = new org.joml.Matrix4f(com.axther.heros.core.client.fx.HeroCamera.view()).invert();
            org.joml.Vector4f newP = iproj.transform(new org.joml.Vector4f(0, 0, 0.9998f, 1));
            newP.div(newP.w);
            newP.w = 1;
            iview.transform(newP);
            org.joml.Vector3f a = new org.joml.Vector3f(oldP.x, oldP.y, oldP.z).normalize();
            org.joml.Vector3f b = new org.joml.Vector3f(newP.x, newP.y, newP.z).normalize();
            double angle = Math.acos(Math.min(1, a.dot(b)));
            double fovY = 2 * Math.atan(1 / com.axther.heros.core.client.fx.HeroCamera.projection().m11());
            bobDrift = Math.max(bobDrift, angle / fovY * mc().getWindow().getHeight());
        }
    }

    /** Puts on (or takes off) armor and the two hands' items, on the server. */
    private void dress(ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet, ItemStack main, ItemStack off) {
        var srv = mc().getSingleplayerServer();
        var id = player().getUUID();
        srv.execute(() -> {
            var sp = srv.getPlayerList().getPlayer(id);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, head);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, chest);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, legs);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, feet);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, main);
            sp.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, off);
        });
    }

    /** A straight approach to the ocean at {@code pitch} degrees down, sampling the gap to the water. */
    private Leg skimLeg(String name, boolean sprint, float pitch, int duration, String shotName) {
        return new Leg(name, duration, t -> {
            if (t == 0) { release(); teleport(24, SEA + 7, -240, 0, pitch); third(); resetSkim(); }
            if (t == 6) hold(true, sprint);
            // a carve along the surface near the end: the skim must hold through the bank
            if (sprint && t == duration - 58) mc().options.keyRight.setDown(true);
            if (sprint && t == duration - 22) { mc().options.keyRight.setDown(false); shot("03b-skim-carve"); }
            if (t > 6) sampleSkim();
            if (t == duration - 30) shot(shotName);
            if (t == duration - 1) {
                expect(!everWet && minGap > 0.08, name + " at " + pitch + " deg stays above the water, lowest gap " + fmt(minGap)
                        + ", top speed " + fmt(maxSpeed));
                expect(FlightController.skimmingWater(), name + " ends in a skim");
            }
        });
    }

    private Leg landingLeg(int pad) {
        String block = PADS[pad].getDescriptionId().replace("block.minecraft.", "");
        return new Leg("landing-" + block, 110, t -> {
            Minecraft mc = mc();
            if (t == 0) { release(); teleport(PAD_X + 2.5, GROUND + 26, pad * 12 + 2.5, 0, 89); third(); flag = false; landedAt = -1; }
            if (pad == 0 && t == 14) sequence("landing-stone", 16, 70, 2);
            if ((t == 6 || t == 14) && !player().getAbilities().flying && player().getY() > GROUND + 10) click(FlightClient.TOGGLE);
            if (t == 22) hold(true, true);
            if (!flag && player().onGround()) {
                flag = true;
                landedAt = t;
                release();
            }
            if (flag && t == landedAt + 3) shot("14-landing-" + block);
            if (t == 109) {
                expect(flag, "a dive onto " + block + " lands");
                BlockState under = mc.level.getBlockState(BlockPos.containing(PAD_X + 2.5, GROUND, pad * 12 + 2.5));
                expect(under.is(PADS[pad]), "the " + block + " pad is untouched after the impact");
            }
        });
    }

    // ------------------------------------------------------------------ the world

    private void buildWorld(ServerLevel level) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = OCEAN_X0; x <= OCEAN_X1; x++) {
            for (int z = OCEAN_Z0; z <= OCEAN_Z1; z++) {
                for (int y = -63; y <= -61; y++) level.setBlock(m.set(x, y, z), Blocks.WATER.defaultBlockState(), 2);
            }
            // a sand beach where the ocean ends
            for (int z = OCEAN_Z1 + 1; z <= OCEAN_Z1 + 8; z++) level.setBlock(m.set(x, -61, z), Blocks.SAND.defaultBlockState(), 2);
            // a low bridge: its underside two blocks over the water
            level.setBlock(m.set(x, -58, BRIDGE_Z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            level.setBlock(m.set(x, -58, BRIDGE_Z + 1), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        }
        for (int z = TUNNEL_Z0; z <= TUNNEL_Z1; z++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int y = TUNNEL_Y - 1; y <= TUNNEL_Y + 1; y++) {
                    boolean hole = dx == 0 && y == TUNNEL_Y;
                    if (!hole) level.setBlock(m.set(TUNNEL_X + dx, y, z), Blocks.STONE.defaultBlockState(), 2);
                }
            }
        }
        for (int i = 0; i < PADS.length; i++) {
            for (int x = PAD_X; x < PAD_X + 5; x++) {
                for (int z = i * 12; z < i * 12 + 5; z++) level.setBlock(m.set(x, GROUND, z), PADS[i].defaultBlockState(), 2);
            }
        }
    }

    // ------------------------------------------------------------------ the loop

    private void tick(ClientTickEvent.Post event) {
        Minecraft mc = mc();
        if (++ticks > 24000) { finish("timeout in " + legName()); return; }
        if (!worldMade) {
            if (mc.getOverlay() != null || !(mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen)) return;
            mc.options.onboardAccessibility = false;
            mc.options.pauseOnLostFocus = false;
            // Windows trims a new window to the work area; the hidden window can take the exact capture size now
            org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), 1920, 1080);
            GameRules rules = new GameRules();
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings("Flight course", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
            worldMade = true;
            mc.createWorldOpenFlows().createFreshLevel("flight-course-" + System.currentTimeMillis(), settings,
                    new WorldOptions(1234L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                    new TitleScreen());
            return;
        }
        var p = mc.player;
        if (mc.screen instanceof net.minecraft.client.gui.screens.DeathScreen) {
            failures.add("the player died in " + legName());
            p.respawn();
            mc.setScreen(null);
            return;
        }
        // the wheel leg's Escape: the pause screen stays up a few ticks (the client sees it), then closes
        if (closePause && mc.screen != null) {
            if (++pauseTicks >= 3) {
                mc.setScreen(null);
                closePause = false;
            }
            return;
        }
        if (p == null || mc.getOverlay() != null || mc.screen != null) return;
        if (!built) {
            if (!p.onGround()) return;
            built = true;
            var srv = mc.getSingleplayerServer();
            var id = p.getUUID();
            srv.execute(() -> {
                ServerLevel level = srv.overworld();
                level.setDayTime(6000);
                buildWorld(level);
                var sp = srv.getPlayerList().getPlayer(id);
                sp.addEffect(new MobEffectInstance(MobEffects.SATURATION, 20 * 60 * 30, 0, false, false));
                sp.connection.teleport(-6.5, GROUND, -240.5, 0, 0);
            });
            wait = 40;
            return;
        }
        if (wait > 0 && leg < 0) { wait--; return; }
        if (leg < 0 || age >= legs.get(leg).ticks()) {
            leg++;
            age = 0;
            wait = 0;
            if (leg >= legs.size()) { finish(null); return; }
            sequence = null;
            System.out.println("COURSE_LEG " + legs.get(leg).name());
        }
        if (leg > 0 && age == 3 && !legs.get(leg).name().startsWith("breach") && !legs.get(leg).name().startsWith("landing")
                && !p.getAbilities().flying && !p.isInWater()) {
            click(FlightClient.TOGGLE);
        }
        currentLeg = legName();
        currentAge = age;
        double palm = com.axther.heros.core.client.flight.avatar.HandReach.palmHeight();
        if (!Double.isNaN(palm)) reach.add(palm);
        legs.get(leg).step().accept(age);
        sampleServer();
        if (freestyle()) traceTick();
        if (sequence != null && age >= seqFrom && age <= seqTo && (age - seqFrom) % seqEvery == 0) {
            shot("seq/" + sequence + "-" + String.format("%03d", (age - seqFrom) / seqEvery));
        }
        if (sequence != null && age > seqTo) sequence = null;
        age++;
    }

    // ------------------------------------------------------------------ freestyle tracing

    /** What the rig's controllers played on the last drawn frame (set by an observer). */
    public static volatile String lastPlaying = "";
    /** Mouse turn rates (degrees per second) applied every frame, like a real mouse. */
    private float mouseYaw, mousePitch;
    private long mouseAt;
    private final List<String> trace = new ArrayList<>(), frameTrace = new ArrayList<>();
    private int legInverted, legLoopChanges, legMainChanges;
    private double legMaxStep;
    private String legLastLoop = "", legLastMain = "", legCounted = "";
    private org.joml.Vector3f prevUp, prevFwd;

    /** Checks every freestyle leg makes: no snap of the body between frames, and (when given) few clip changes. */
    private void freestyleChecks(int maxMainChanges) {
        expect(legMaxStep < 25, "the body never snaps between frames: largest turn in one frame " + fmt(legMaxStep) + " deg");
        if (maxMainChanges >= 0) {
            expect(legMainChanges <= maxMainChanges, "the sustained pose holds while only the mouse moves: " + legMainChanges + " changes");
        }
    }

    private void mouse(float yawPerSecond, float pitchPerSecond) {
        mouseYaw = yawPerSecond;
        mousePitch = pitchPerSecond;
    }

    private boolean freestyle() {
        return leg >= 0 && leg < legs.size() && legName().startsWith("freestyle");
    }

    private void traceTick() {
        var p = player();
        if (!legCounted.equals(legName())) {
            legCounted = legName();
            legInverted = legLoopChanges = legMainChanges = 0;
            legMaxStep = 0;
            legLastLoop = legLastMain = "";
            prevUp = prevFwd = null;
        }
        String loopClip = String.valueOf(com.axther.heros.core.client.flight.Aerobatics.loopClip(p));
        String main = lastPlaying.split("\\|", -1)[0];
        if (age >= 12) {
            if (com.axther.heros.core.client.flight.Aerobatics.inverted(p)) legInverted++;
            if (!loopClip.equals(legLastLoop) && !legLastLoop.isEmpty()) legLoopChanges++;
            if (!main.equals(legLastMain) && !legLastMain.isEmpty()) legMainChanges++;
        }
        legLastLoop = loopClip;
        legLastMain = main;
        var pose = com.axther.heros.core.client.flight.FlightPoses.INSTANCE.pose(p.getId(), 1f);
        trace.add(String.join("\t", legName(), String.valueOf(age), pose.mode().name(),
                com.axther.heros.core.client.flight.FlightPoses.INSTANCE.travelClip(p.getId()),
                String.valueOf(com.axther.heros.core.client.flight.Aerobatics.loopClip(p)), lastPlaying,
                fmt(pose.pitch()), fmt(pose.path()), fmt(pose.bank()), fmt(pose.speed01()), fmt(pose.climb()),
                fmt(FlightController.BODY.speed()), String.valueOf(FlightController.skimmingWater()),
                fmt(com.axther.heros.core.client.flight.Aerobatics.bodyAim(p, 1f)),
                fmt(com.axther.heros.core.client.flight.FlightCamera.cameraRoll()), fmt(p.getYRot()), fmt(p.getXRot()),
                fmt(p.getY() - SEA), String.valueOf(com.axther.heros.core.client.flight.Aerobatics.inverted(p))));
    }

    private void traceFrame(long now) {
        var p = player();
        if (p == null) return;
        float pt = mc().getTimer().getGameTimeDeltaPartialTick(true);
        var pose = com.axther.heros.core.client.flight.FlightPoses.INSTANCE.pose(p.getId(), pt);
        float yaw = com.axther.heros.core.client.flight.FlightPoses.INSTANCE.heading(p.getId(), pt, p.yBodyRot);
        var stack = new com.mojang.blaze3d.vertex.PoseStack();
        com.axther.heros.core.client.flight.Aerobatics.orient(stack, p, yaw, pose, pt);
        stack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180f - yaw));
        var m = stack.last().pose();
        var up = m.transformDirection(new org.joml.Vector3f(0, 1, 0));
        var fwd = m.transformDirection(new org.joml.Vector3f(0, 0, -1));
        if (age >= 12 && prevUp != null && legCounted.equals(legName())) {
            double step = Math.max(Math.toDegrees(up.angle(prevUp)), Math.toDegrees(fwd.angle(prevFwd)));
            legMaxStep = Math.max(legMaxStep, step);
        }
        prevUp = new org.joml.Vector3f(up);
        prevFwd = new org.joml.Vector3f(fwd);
        frameTrace.add(String.join("\t", legName(), String.valueOf(age), String.valueOf(now / 1000),
                f6(up.x), f6(up.y), f6(up.z), f6(fwd.x), f6(fwd.y), f6(fwd.z), lastPlaying,
                fmt(com.axther.heros.core.client.flight.FlightCamera.cameraRoll()), fmt(pt),
                String.valueOf(com.axther.heros.core.client.flight.Aerobatics.inverted(p))));
    }

    private void frame(RenderFrameEvent.Post e) {
        long now = System.nanoTime();
        if (leg >= 0 && leg < legs.size()) powerFrame();
        if (freestyle() && player() != null && mc().screen == null) {
            if (mouseAt != 0 && (mouseYaw != 0 || mousePitch != 0)) {
                float dt = Math.min(0.05f, (now - mouseAt) / 1e9f);
                turn(mouseYaw * dt, mousePitch * dt);
            }
            traceFrame(now);
        }
        mouseAt = now;
        if (skipFrame) {
            skipFrame = false;
        } else if (lastFrame != 0 && leg >= 0 && leg < legs.size()) {
            frames.computeIfAbsent(legName(), k -> new ArrayList<>()).add(now - lastFrame);
        }
        lastFrame = now;
    }

    private void camera(ViewportEvent.ComputeCameraAngles e) {
        if (leg < 0 || leg >= legs.size() || !legName().equals("loop-and-tricks") || age < 20) return;
        if (cameraFrames > 0) {
            double step = Math.max(Math.abs(Mth.wrapDegrees(e.getYaw() - lastYaw)), Math.abs(Mth.wrapDegrees(e.getPitch() - lastPitch)));
            maxCameraStep = Math.max(maxCameraStep, step);
        }
        cameraFrames++;
        lastYaw = e.getYaw();
        lastPitch = e.getPitch();
    }

    // ------------------------------------------------------------------ helpers

    private void sampleSkim() {
        var p = player();
        double gap = p.getBoundingBox().minY - SEA;
        if (p.getZ() > OCEAN_Z0 + 2 && p.getZ() < OCEAN_Z1 - 2) {
            minGap = Math.min(minGap, gap);
            everWet |= p.isInWater();
        }
        double speed = FlightController.BODY.speed();
        maxSpeed = Math.max(maxSpeed, speed);
        // once a boost has caught, the slowest it ever runs (the skim must not bleed it)
        if (speed > 4.5) boostCaught = true;
        if (boostCaught) minSpeed = Math.min(minSpeed, speed);
    }

    private void resetSkim() {
        minGap = 99;
        maxSpeed = 0;
        minSpeed = 99;
        boostCaught = false;
        everWet = false;
    }

    private void sequence(String name, int from, int to, int every) {
        sequence = name;
        seqFrom = from;
        seqTo = to;
        seqEvery = every;
    }

    private void leftHanded(boolean left) {
        mc().options.mainHand().set(left ? net.minecraft.world.entity.HumanoidArm.LEFT : net.minecraft.world.entity.HumanoidArm.RIGHT);
        mc().options.broadcastOptions();
    }

    private void turn(float yawDegrees, float pitchDegrees) {
        player().turn(yawDegrees / 0.15, pitchDegrees / 0.15);
    }

    /** Holds the trick modifier and taps a direction (the leg releases the modifier a few ticks later). */
    private void trick(KeyMapping direction) {
        FlightClient.TRICK.setDown(true);
        click(direction);
    }

    private void hold(boolean forward, boolean sprint) {
        mc().options.keyUp.setDown(forward);
        mc().options.keySprint.setDown(sprint);
    }

    private void release() {
        var o = mc().options;
        for (KeyMapping k : new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint}) k.setDown(false);
    }

    private void third() {
        mc().options.setCameraType(CameraType.THIRD_PERSON_BACK);
    }

    private void setLook(float yaw, float pitch) {
        player().setYRot(yaw);
        player().setXRot(pitch);
    }

    private void teleport(double x, double y, double z, float yaw, float pitch) {
        var srv = mc().getSingleplayerServer();
        var id = player().getUUID();
        srv.execute(() -> srv.getPlayerList().getPlayer(id).connection.teleport(x, y, z, yaw, pitch));
        setLook(yaw, pitch);
    }

    private void click(KeyMapping k) {
        KeyMapping.click(k.getDefaultKey());
    }

    private void shot(String name) {
        Minecraft mc = mc();
        try {
            Files.createDirectories(mc.gameDirectory.toPath().resolve("screenshots/seq"));
        } catch (IOException ignored) {
        }
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), m -> {});
        skipFrame = true;
    }

    private void expect(boolean ok, String note) {
        String line = (ok ? "COURSE_OK " : "COURSE_FAIL ") + "[" + legName() + "] " + note;
        System.out.println(line);
        lines.add(line);
        if (!ok) failures.add(note);
    }

    private void finish(String error) {
        if (error != null) failures.add(error);
        List<String> report = new ArrayList<>(lines);
        report.add("");
        report.add("Frame times per leg (ms): frames avg p50 p95 p99 max, fps (the frame after each screenshot is left out)");
        for (var e : frames.entrySet()) {
            long[] ns = e.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
            if (ns.length < 5) continue;
            double avg = Arrays.stream(ns).average().orElse(0) / 1e6;
            report.add(String.format("%-22s %5d %6.2f %6.2f %6.2f %6.2f %7.2f  %5.1f fps", e.getKey(), ns.length, avg,
                    pct(ns, 0.5), pct(ns, 0.95), pct(ns, 0.99), ns[ns.length - 1] / 1e6, 1000 / avg));
        }
        if (!serverTicks.isEmpty()) {
            report.add("");
            report.add("Server tick times per leg (ms): ticks avg p50 p95 max; peak terrain jobs, block displays, blocks flying home");
            for (var e : serverTicks.entrySet()) {
                long[] ns = e.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
                if (ns.length < 5) continue;
                double avg = Arrays.stream(ns).average().orElse(0) / 1e6;
                int[] pk = peaks.getOrDefault(e.getKey(), new int[3]);
                report.add(String.format("%-26s %5d %6.2f %6.2f %6.2f %7.2f   jobs %d displays %d flying %d", e.getKey(), ns.length, avg,
                        pct(ns, 0.5), pct(ns, 0.95), ns[ns.length - 1] / 1e6, pk[0], pk[1], pk[2]));
            }
        }
        var w = mc().getWindow();
        report.add("");
        report.add("Framebuffer " + w.getWidth() + "x" + w.getHeight() + ", render distance " + mc().options.renderDistance().get()
                + ", graphics " + mc().options.graphicsMode().get() + ", framerate limit " + mc().options.framerateLimit().get());
        report.add("COURSE_RESULT " + (failures.isEmpty() ? "PASS" : "FAIL " + failures));
        report.forEach(System.out::println);
        try {
            Files.write(mc().gameDirectory.toPath().resolve("course-report.txt"), report);
            Files.write(mc().gameDirectory.toPath().resolve("course-clips.txt"), List.copyOf(CLIPS));
            List<String> byLeg = new ArrayList<>();
            CLIPS_BY_LEG.forEach((name, clips) -> byLeg.add(name + ": " + String.join(" ", clips)));
            byLeg.add("");
            byLeg.add("requested but never played: " + REQUESTED.stream().filter(c -> !CLIPS.contains(c)).toList());
            byLeg.add("");
            byLeg.add("what the rig drew in each outfit phase:");
            DRAWN.forEach((phase, what) -> byLeg.add(phase + ": " + String.join(" ", what)));
            Files.write(mc().gameDirectory.toPath().resolve("course-clips-by-leg.txt"), byLeg);
            List<String> sounds = new ArrayList<>();
            sounds.add("# Sounds the game asked to play (leg, tick, id, requested volume, pitch). The run is muted.");
            sounds.addAll(SOUNDS);
            Files.write(mc().gameDirectory.toPath().resolve("course-sounds.txt"), sounds);
            if (!trace.isEmpty()) {
                Files.write(mc().gameDirectory.toPath().resolve("freestyle-trace.tsv"), trace);
                Files.write(mc().gameDirectory.toPath().resolve("freestyle-frames.tsv"), frameTrace);
            }
        } catch (IOException ignored) {
        }
        leg = Integer.MAX_VALUE / 2;
        mc().stop();
    }

    private static double pct(long[] sorted, double q) {
        return sorted[Math.min(sorted.length - 1, (int) (sorted.length * q))] / 1e6;
    }

    private String legName() {
        return leg >= 0 && leg < legs.size() ? legs.get(leg).name() : "setup";
    }

    private static String f6(double v) {
        return String.format("%.6f", v);
    }

    private static String fmt(double v) {
        return String.format("%.3f", v);
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    private static net.minecraft.client.player.LocalPlayer player() {
        return Minecraft.getInstance().player;
    }

    @SuppressWarnings("unused")
    private static Path proof() {
        return Path.of("proof");
    }
}
