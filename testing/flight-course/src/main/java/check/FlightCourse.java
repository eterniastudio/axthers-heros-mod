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
    /** Every clip the avatar played during the run (sustained and one-shot). */
    public static final java.util.Set<String> CLIPS = new java.util.LinkedHashSet<>();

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
            if (t == 0) click(FlightClient.TOGGLE);
            if (t >= 4 && t < 28) mc().options.keyJump.setDown(true);
            if (t == 28) mc().options.keyJump.setDown(false);
            if (t == 40) shot("01-takeoff");
            if (t == 59) expect(FlightController.powered(), "H takes off into hero flight");
        }));
        legs.add(skimLeg("skim-cruise", false, 30f, 90, "02-skim-cruise"));
        legs.add(skimLeg("skim-surge", true, 20f, 110, "03-skim-surge"));
        legs.add(new Leg("skim-boost", 100, t -> {
            if (t == 0) { teleport(24, SEA + 5, -240, 0, 15); third(); resetSkim(); }
            if (t == 6) { hold(true, true); }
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
            if (t == 0) { teleport(24, SEA + 6, 60, 0, 89); flag = false; }
            if (t == 6) hold(true, false);
            if (!flag && player().isInWater()) { flag = true; shot("06-dive-entry"); }
            if (t == 79) {
                release();
                expect(flag, "a held near-vertical look and forward flight go into the water");
                expect(!player().getAbilities().flying, "under water, flight hands over to swimming");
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
        legs.add(new Leg("loop-and-tricks", 260, t -> {
            if (t == 0) { teleport(24, -10, -100, 0, 0); third(); cameraFrames = 0; maxCameraStep = 0; }
            if (t == 6) mc().options.keyUp.setDown(true);
            if (t >= 20 && t < 92) {
                player().turn(0, 5 / 0.15);
                String clip = Aerobatics.loopClip(player());
                if (clip != null && t % 12 == 0) shot("09-" + clip);
            }
            if (t == 110) click(FlightClient.TRICK);
            if (t == 130) shot("10-front-flip");
            if (t == 160) { mc().options.keyLeft.setDown(true); click(FlightClient.TRICK); }
            if (t == 163) mc().options.keyLeft.setDown(false);
            if (t == 178) shot("11-barrel-roll");
            if (t == 205) { mc().options.keyDown.setDown(true); click(FlightClient.TRICK); }
            if (t == 208) mc().options.keyDown.setDown(false);
            if (t == 220) shot("12-backflip");
            if (t == 259) {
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
            }
        }));
        for (int i = 0; i < PADS.length; i++) legs.add(landingLeg(i));
        legs.add(new Leg("cleanup", 60, t -> {
            if (t == 58) {
                System.out.println("COURSE_CLIPS " + CLIPS);
                for (String clip : java.util.List.of("afterimage_skim_entry", "afterimage_skim", "afterimage_skim_fast",
                        "afterimage_skim_carve_right", "afterimage_skim_pullup", "water_dive", "water_breach")) {
                    expect(CLIPS.contains(clip), "the water clip " + clip + " plays in real flight");
                }
            }
            if (t == 59) {
                long shards = mc().level.getEntitiesOfClass(Display.BlockDisplay.class, player().getBoundingBox().inflate(128)).size();
                expect(shards == 0, "every landing fragment is gone, " + shards + " left");
            }
        }));
    }

    /** A straight approach to the ocean at {@code pitch} degrees down, sampling the gap to the water. */
    private Leg skimLeg(String name, boolean sprint, float pitch, int duration, String shotName) {
        return new Leg(name, duration, t -> {
            if (t == 0) { release(); teleport(24, SEA + 7, -240, 0, pitch); third(); resetSkim(); }
            if (t == 6) hold(true, sprint);
            // a carve along the surface near the end: the skim must hold through the bank
            if (sprint && t == duration - 50) mc().options.keyRight.setDown(true);
            if (sprint && t == duration - 25) { mc().options.keyRight.setDown(false); shot("03b-skim-carve"); }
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
        if (++ticks > 9000) { finish("timeout in " + legName()); return; }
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
            System.out.println("COURSE_LEG " + legs.get(leg).name());
        }
        if (leg > 0 && age == 3 && !legs.get(leg).name().startsWith("breach") && !legs.get(leg).name().startsWith("landing")
                && !p.getAbilities().flying && !p.isInWater()) {
            click(FlightClient.TOGGLE);
        }
        legs.get(leg).step().accept(age);
        age++;
    }

    private void frame(RenderFrameEvent.Post e) {
        long now = System.nanoTime();
        if (lastFrame != 0 && leg >= 0 && leg < legs.size()) {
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
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), m -> {});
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
        report.add("Frame times per leg (ms): frames avg p50 p95 p99 max, fps");
        for (var e : frames.entrySet()) {
            long[] ns = e.getValue().stream().mapToLong(Long::longValue).sorted().toArray();
            if (ns.length < 5) continue;
            double avg = Arrays.stream(ns).average().orElse(0) / 1e6;
            report.add(String.format("%-22s %5d %6.2f %6.2f %6.2f %6.2f %7.2f  %5.1f fps", e.getKey(), ns.length, avg,
                    pct(ns, 0.5), pct(ns, 0.95), pct(ns, 0.99), ns[ns.length - 1] / 1e6, 1000 / avg));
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
