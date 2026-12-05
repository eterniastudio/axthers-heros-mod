package mp;

import com.axther.heros.core.client.flight.FlightClient;
import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.flight.FlightManager;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Two real clients on one server. The host opens a superflat LAN world with an ocean and a spawn tower, then watches
 * as a spectator that follows the guest; the guest joins over the network, takes off from the tower and flies a skim,
 * a boost over the water, a dive, a breach and a landing. The host checks what another player sees and hears of that
 * flight and reads the server's own verdicts (water put-backs, movement violations) for the guest. Both windows are
 * hidden from creation; files under run/ carry the handshake between the two processes.
 */
@Mod(value = "mp_check", dist = Dist.CLIENT)
public final class MultiplayerCheck {
    static final int PORT = 25599;
    private static final int GROUND = -60;
    private static final double SEA = -61 + 8.0 / 9.0;
    private static final int TOWER_X = 24, TOWER_Z = -46, TOWER_TOP = GROUND + 10;
    private static final String GUEST = "GuestFlier";

    private final boolean host = "host".equals(System.getProperty("mp.role"));
    /** One-way delay and jitter (ms) the guest's connection runs through; 0 connects directly. */
    private static final int LAG = Integer.getInteger("mp.lag", 0), JITTER = Integer.getInteger("mp.jitter", 0);
    private final List<String> lines = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private int ticks, age, wait;
    private boolean worldMade, built, published, joined, finished;

    // what the host sees of the guest
    private static int watchedId = Integer.MIN_VALUE;
    private static String phase = "setup";
    private static final Map<String, Set<String>> SEEN = new LinkedHashMap<>();
    private static final Map<String, Set<String>> HEARD = new LinkedHashMap<>();

    // the guest's own course
    private record Leg(String name, int ticks, Consumer<Integer> step) {}
    private final List<Leg> legs = new ArrayList<>();
    private int leg = -1;
    private boolean flag, everWet, landed;
    private double maxSpeed, minGap = 99;
    /** The server's verdicts on the guest, read every tick while they are connected (its violation count decays, so rises are summed). */
    private int waterPutBacks, violationsSeen, lastViolations;
    /** What the host saw of the guest's powers: the Rift up close; the far Detonation only as a front. */
    private int riftRunning, riftMarks, farSpells = -1, farArrivals0 = -1;
    private long farLate = Long.MIN_VALUE;
    private static final int FAR_X = 24, FAR_Z = 140, FAR_GAP = 225;

    public MultiplayerCheck() {
        NeoForge.EVENT_BUS.addListener(this::tick);
        if (host) {
            for (String f : new String[]{"mp-ready", "mp-phase", "mp-done"}) {
                try {
                    Files.deleteIfExists(shared(f));
                } catch (IOException ignored) {
                }
            }
        } else {
            buildLegs();
        }
    }

    public static void played(int playerId, String clip) {
        if (playerId == watchedId) SEEN.computeIfAbsent(phase, k -> new LinkedHashSet<>()).add(clip);
    }

    /** Something the host's renderer drew for the guest (an armor piece, the name tag), by phase. */
    public static void drew(String what) {
        SEEN.computeIfAbsent(phase, k -> new LinkedHashSet<>()).add(what);
    }

    public static boolean watched(int playerId) {
        return playerId == watchedId;
    }

    public static void sound(SoundInstance sound) {
        HEARD.computeIfAbsent(phase, k -> new TreeSet<>()).add(sound.getLocation().toString());
    }

    // ------------------------------------------------------------------ shared

    private void tick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (finished) return;
        if (++ticks > 20 * 60 * 10) {
            fail("timeout in " + (host ? "host phase " + phase : "guest leg " + legName()));
            finish();
            return;
        }
        if (mc.getOverlay() != null) return;
        if (mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen) {
            if (worldMade) return;
            worldMade = true;
            mc.options.onboardAccessibility = false;
            mc.options.pauseOnLostFocus = false;
            var w = mc.getWindow();
            org.lwjgl.glfw.GLFW.glfwSetWindowSize(w.getWindow(), host ? 1920 : 1280, host ? 1080 : 720);
            if (host) createWorld(mc);
            else worldMade = false; // the guest waits on the title screen for the host
        }
        if (host) hostTick(mc);
        else guestTick(mc);
    }

    // ------------------------------------------------------------------ host

    private void createWorld(Minecraft mc) {
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings("Multiplayer flight", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel("mp-flight-" + System.currentTimeMillis(), settings, new WorldOptions(4321L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                new TitleScreen());
    }

    private void hostTick(Minecraft mc) {
        LocalPlayer me = mc.player;
        var srv = mc.getSingleplayerServer();
        if (me == null || srv == null || mc.screen != null) return;
        if (!built) {
            if (!me.onGround()) return;
            built = true;
            var id = me.getUUID();
            srv.execute(() -> {
                ServerLevel level = srv.overworld();
                level.setDayTime(6000);
                buildWorld(level);
                level.setDefaultSpawnPos(new BlockPos(TOWER_X, TOWER_TOP + 1, TOWER_Z), 0);
                ServerPlayer sp = srv.getPlayerList().getPlayer(id);
                sp.setGameMode(GameType.SPECTATOR);
            });
            wait = 40;
            return;
        }
        if (wait > 0) { wait--; return; }
        if (!published) {
            published = true;
            boolean open = srv.publishServer(GameType.SURVIVAL, false, PORT);
            expect(open, "the host opens its world to LAN on port " + PORT);
            write("mp-ready", String.valueOf(PORT));
            return;
        }
        Player guest = mc.level.players().stream().filter(p -> GUEST.equals(p.getGameProfile().getName())).findFirst().orElse(null);
        if (joined && read("mp-done") != null && (guest == null || age > 40)) {
            judge(srv);
            finish();
            return;
        }
        // far apart the host no longer tracks the guest; the far phase goes on without seeing them
        if (guest == null && joined && phase.equals("power-far")) {
            hold(me);
            watchPowers();
            String now = read("mp-phase");
            if (now != null && !now.equals(phase)) {
                phase = now;
                age = 0;
            }
            age++;
            return;
        }
        if (guest == null) return;
        if (!joined) {
            joined = true;
            watchedId = guest.getId();
            expect(true, "the guest joined over the network as entity " + watchedId);
            ServerPlayer sg = srv.getPlayerList().getPlayerByName(GUEST);
            if (sg != null) srv.execute(() -> {
                sg.addEffect(new MobEffectInstance(MobEffects.SATURATION, 20 * 60 * 10, 0, false, false));
                // the guest flies dressed: what another player sees includes their armor and what they hold
                sg.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_CHESTPLATE));
                sg.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_BOOTS));
                sg.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
            });
            if (LAG > 0) lines.add("The guest's connection runs through a relay holding traffic " + LAG + " ms each way, +-" + JITTER + " ms jitter.");
        }
        if (!phase.equals("power-far")) follow(me, guest);
        else hold(me);
        watchServer(srv);
        watchPowers();
        String now = read("mp-phase");
        if (now != null && !now.equals(phase)) {
            phase = now;
            age = 0;
            if (phase.equals("power-far")) {
                // the host waits here; the guest is put far off down the line, past the range spells are drawn at
                farArrivals0 = com.axther.heros.core.client.power.Distant.arrivals();
                farSpells = 0;
                ServerPlayer sg = srv.getPlayerList().getPlayerByName(GUEST);
                if (sg != null) srv.execute(() -> sg.connection.teleport(FAR_X + FAR_GAP, GROUND + 12, FAR_Z, -90, 30));
            }
            if (phase.equals("invisible")) {
                ServerPlayer sg = srv.getPlayerList().getPlayerByName(GUEST);
                if (sg != null) srv.execute(() -> sg.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 20 * 30, 0, false, false)));
            }
        }
        age++;
        if (age == 20 || age == 45) shot("mp-" + phase + "-" + age);
    }

    /** The spectator holds still at the far watch point (looking down the line toward the guest). */
    private void hold(LocalPlayer me) {
        me.setPos(FAR_X, GROUND + 20, FAR_Z);
        me.setDeltaMovement(Vec3.ZERO);
        me.setYRot(-90);
        me.setXRot(4);
        me.yRotO = -90;
        me.xRotO = 4;
    }

    private void watchPowers() {
        int running = com.axther.heros.core.client.power.SpellFx.running();
        if (phase.equals("power-rift")) {
            riftRunning = Math.max(riftRunning, running);
            riftMarks = Math.max(riftMarks, com.axther.heros.core.client.power.PowerPostAccess.marks());
        }
        if (phase.equals("power-far")) {
            // only the far Detonation counts (the Rift cast just before may still be drawing)
            farSpells = Math.max(farSpells, com.axther.heros.core.client.power.SpellFx.running(com.axther.heros.core.power.Power.DETONATION));
            if (com.axther.heros.core.client.power.Distant.arrivals() > farArrivals0) farLate = com.axther.heros.core.client.power.Distant.lastLateness();
            if (age == 150 || age == 175) shot("mp-power-far-" + age);
            if (age % 40 == 0) {
                var srv = Minecraft.getInstance().getSingleplayerServer();
                var me = Minecraft.getInstance().player;
                ServerPlayer sh = srv == null || me == null ? null : srv.getPlayerList().getPlayer(me.getUUID());
                ServerPlayer sg = srv == null ? null : srv.getPlayerList().getPlayerByName(GUEST);
                System.out.println("MP_DEBUG far age " + age + " host(server) " + (sh == null ? "?" : sh.position()) + " guest " + (sg == null ? "?" : sg.position())
                        + " fronts known " + com.axther.heros.core.client.power.Distant.known() + " arrivals " + com.axther.heros.core.client.power.Distant.arrivals());
            }
        }
    }

    private void watchServer(net.minecraft.client.server.IntegratedServer srv) {
        ServerPlayer sg = srv.getPlayerList().getPlayerByName(GUEST);
        var t = sg == null ? null : FlightManager.INSTANCE.track(sg);
        if (t == null) return;
        int water = t.waterPutBacks(), v = t.violations();
        if (water != waterPutBacks) {
            System.out.println("MP_DEBUG water put-back #" + water + " in " + phase + " at " + age + " pos=" + sg.position() + " pitch=" + sg.getXRot());
            waterPutBacks = water;
        }
        if (v > lastViolations) {
            violationsSeen += v - lastViolations;
            System.out.println("MP_DEBUG violation #" + v + " in " + phase + " at " + age + " pos=" + sg.position() + " pitch=" + sg.getXRot());
        }
        lastViolations = v;
    }

    /** The spectator camera rides a few blocks behind and above the guest, looking at them. */
    private void follow(LocalPlayer me, Player guest) {
        Vec3 g = guest.position();
        Vec3 heading = guest.getDeltaMovement().multiply(1, 0, 1);
        if (heading.lengthSqr() < 1e-4) heading = Vec3.directionFromRotation(0, guest.getYRot()).multiply(1, 0, 1);
        heading = heading.normalize();
        Vec3 eye = g.subtract(heading.scale(7)).add(heading.z * 3, 3, -heading.x * 3);
        me.setPos(eye.x, eye.y, eye.z);
        me.setDeltaMovement(Vec3.ZERO);
        Vec3 look = g.add(0, 0.6, 0).subtract(eye.add(0, me.getEyeHeight(), 0));
        float yaw = (float) (Mth.atan2(look.z, look.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) -(Mth.atan2(look.y, look.horizontalDistance()) * Mth.RAD_TO_DEG);
        me.setYRot(yaw);
        me.setXRot(pitch);
        me.yRotO = yaw;
        me.xRotO = pitch;
    }

    private void judge(net.minecraft.client.server.IntegratedServer srv) {
        Set<String> all = new TreeSet<>();
        SEEN.values().forEach(all::addAll);
        Set<String> sounds = new TreeSet<>();
        HEARD.values().forEach(sounds::addAll);
        expect(!all.isEmpty(), "the host draws the guest as the flight avatar (" + all.size() + " clips seen)");
        expect(all.stream().anyMatch(c -> c.startsWith("takeoff")), "the host sees the guest's takeoff beat");
        expect(all.stream().anyMatch(c -> c.startsWith("afterimage_skim")), "the host sees the guest skimming");
        expect(all.contains("afterimage_skim_fast") || all.contains("afterimage_skim_fast_mirror"),
                "the host sees the guest's boosted skim");
        expect(all.contains("water_dive"), "the host sees the guest's dive break the surface");
        expect(all.contains("water_breach"), "the host sees the guest burst back out");
        expect(sounds.contains("minecraft:entity.warden.sonic_boom"), "the host hears the guest's boost (the Warden's sonic boom)");
        expect(sounds.contains("minecraft:entity.player.splash.high_speed"), "the host hears the guest's dive splash");
        expect(waterPutBacks == 0, "the server never put the guest back out of the water (" + waterPutBacks + " put-backs)");
        expect(violationsSeen == 0, "the server never put the guest back for moving too fast (" + violationsSeen + " put-backs)");
        Set<String> skim = SEEN.getOrDefault("skim", Set.of());
        expect(skim.contains("nametag") && skim.stream().anyMatch(c -> c.startsWith("afterimage_skim")),
                "the guest's name tag shows over them while they fly on the rig");
        expect(skim.contains("armor:chest") && skim.contains("armor:feet"), "the host sees the guest's chestplate and boots on the rig");
        Set<String> invisible = SEEN.getOrDefault("invisible", Set.of());
        expect(invisible.stream().anyMatch(c -> c.startsWith("afterimage") || c.startsWith("anime")) && invisible.contains("armor:chest"),
                "an invisible guest still flies on the rig for a spectator, armor and all (vanilla shows spectators invisible players)");
        expect(invisible.contains("body:faint") && skim.contains("body:solid") && !skim.contains("body:faint"),
                "the rig draws the guest solid, and faint once invisible (as the regular model shows a spectator an invisible player)");
        expect(!HEARD.values().stream().anyMatch(h -> h.contains("axthers_heros:core.flight.fade")),
                "the guest's flight never faded out under them");
        expect(riftRunning > 0 && riftMarks > 0, "the host draws the guest's Crimson Rift, its cut as world geometry (" + riftMarks + " shapes)");
        expect(farSpells == 0, "a Detonation " + FAR_GAP + " blocks off, past the range spells are drawn at, sends the host no spell");
        expect(farLate != Long.MIN_VALUE, "but its front reaches the host: a marker on the horizon and the boom");
        expect(farLate != Long.MIN_VALUE && Math.abs(farLate) <= 2, "the boom arrives when the front really does (" + farLate + " ticks off)");
        lines.add("");
        SEEN.forEach((k, v) -> lines.add("seen in " + k + ": " + String.join(" ", v)));
        HEARD.forEach((k, v) -> lines.add("heard in " + k + ": " + String.join(" ", v)));
    }

    private void buildWorld(ServerLevel level) {
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = 0; x <= 48; x++) {
            for (int z = -40; z <= 560; z++) {
                for (int y = -63; y <= -61; y++) level.setBlock(m.set(x, y, z), Blocks.WATER.defaultBlockState(), 2);
            }
        }
        for (int y = GROUND; y <= TOWER_TOP; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) level.setBlock(m.set(TOWER_X + dx, y, TOWER_Z + dz), Blocks.STONE.defaultBlockState(), 2);
            }
        }
    }

    // ------------------------------------------------------------------ guest

    private void buildLegs() {
        legs.add(new Leg("takeoff", 40, t -> {
            if (t == 0) { opts().keyJump.setDown(true); click(FlightClient.TOGGLE); }
            if (t == 24) opts().keyJump.setDown(false);
            if (t == 39) expect(FlightController.powered(), "the guest takes off from the tower in hero flight");
        }));
        legs.add(new Leg("skim", 160, t -> {
            // down off the tower at 30 degrees, then the skim takes over at the surface
            if (t == 0) { look(0, 30); opts().keyUp.setDown(true); }
            if (t > 0) sample();
            if (t == 159) {
                expect(!everWet && FlightController.skimmingWater(), "the guest settles into a skim and stays dry, lowest gap " + fmt(minGap));
            }
        }));
        legs.add(new Leg("boost", 80, t -> {
            if (t == 0) click(FlightClient.BOOM);
            sample();
            // a tap of S ends the boost well before the ocean does
            if (t == 36) opts().keyDown.setDown(true);
            if (t == 40) opts().keyDown.setDown(false);
            if (t == 79) {
                expect(maxSpeed > 4.5, "the guest's boost over the water reaches " + fmt(maxSpeed) + " b/t");
                expect(!everWet, "and the boosted skim stays on the surface");
            }
        }));
        legs.add(new Leg("dive", 70, t -> {
            if (t == 0) { look(0, 89); flag = false; }
            if (!flag && me().isInWater()) flag = true;
            if (t == 69) {
                release();
                expect(flag && !me().getAbilities().flying, "the guest's deliberate dive goes under and hands over to swimming");
            }
        }));
        legs.add(new Leg("breach", 90, t -> {
            if (t == 0) { look(0, -70); opts().keyJump.setDown(true); }
            if (t == 60) opts().keyJump.setDown(false);
            if (t == 89) expect(FlightController.powered() && me().getY() > SEA, "the guest surfaces with jump held and flies again");
        }));
        legs.add(new Leg("fly-home", 360, t -> {
            if (t == 0) { look(180, 18); opts().keyUp.setDown(true); opts().keySprint.setDown(true); landed = false; }
            if (!landed && t > 10 && me().onGround()) {
                landed = true;
                release();
                expect(true, "the guest flies back and lands");
            }
            if (t == 359 && !landed) expect(false, "the guest flies back and lands");
        }));
        // up again with a double jump (the power stays on after a landing), and the host makes the guest invisible
        legs.add(new Leg("invisible", 90, t -> {
            if (t == 0) opts().keyJump.setDown(true);
            if (t == 2) opts().keyJump.setDown(false);
            if (t == 4) opts().keyJump.setDown(true);
            if (t == 30) opts().keyJump.setDown(false);
            if (t == 89) expect(!me().onGround(), "the guest lifts off again and hovers");
        }));
        // powers: a Rift the host watches from close by
        legs.add(new Leg("power-rift", 110, t -> {
            if (t == 0) { release(); look(0, 35); com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.CRIMSON_RIFT); }
            if (t == 4) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 5) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 30) expect(com.axther.heros.core.client.power.SpellFx.running() > 0, "the guest's own client draws its Rift");
        }));
        // a full-charge Detonation far from the host (the host has put the guest there)
        legs.add(new Leg("power-far", 260, t -> {
            int hold = com.axther.heros.core.power.Overcharge.FULL + 8;
            if (t == 0) release();
            // facing the host: the blast lands about 210 blocks from it, past 192 and inside the front's reach
            if (t == 20) { look(90, 40); com.axther.heros.core.client.power.PowerClient.choose(com.axther.heros.core.power.Power.DETONATION); }
            if (t == 24) com.axther.heros.core.client.power.PowerClient.CAST.setDown(true);
            if (t == 24 + hold) com.axther.heros.core.client.power.PowerClient.CAST.setDown(false);
            if (t == 24 + hold + 6) expect(com.axther.heros.core.client.power.PowerPostAccess.lastScale() > 2.2f, "the guest's held Detonation went off at full charge");
        }));
        // the host closes the world about two seconds after this; the guest reports first
        legs.add(new Leg("done", 30, t -> {
            if (t == 0) write("mp-done", "1");
            if (t == 29) finish();
        }));
    }

    private void guestTick(Minecraft mc) {
        if (mc.level == null && leg >= 0) {
            // after "done" the host closes its world: that disconnect is the expected end
            if (!legName().equals("done")) fail("the guest lost the connection during " + legName());
            finish();
            return;
        }
        if (mc.level == null) {
            if (mc.screen instanceof TitleScreen && !joined && read("mp-ready") != null) {
                joined = true;
                String address = "localhost:" + PORT;
                if (LAG > 0) {
                    try {
                        new LagProxy(PORT + 1, PORT, LAG, JITTER).start();
                        address = "127.0.0.1:" + (PORT + 1);
                        lines.add("Connected through a relay holding traffic " + LAG + " ms each way, +-" + JITTER + " ms jitter.");
                    } catch (IOException ex) {
                        fail("the lag relay could not open: " + ex);
                    }
                }
                ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address),
                        new ServerData("Host", address, ServerData.Type.OTHER), false, null);
            }
            return;
        }
        LocalPlayer p = mc.player;
        if (p == null || mc.screen != null) return;
        if (leg < 0) {
            if (!p.onGround() || ++wait < 60) return;
            expect(Math.abs(p.getY() - (TOWER_TOP + 1)) < 0.6, "the guest spawns on the host's tower, y=" + fmt(p.getY()));
        }
        if (leg < 0 || age >= legs.get(leg).ticks() || (legName().equals("fly-home") && landed && age > 20)) {
            leg++;
            age = 0;
            if (leg >= legs.size()) { finish(); return; }
            write("mp-phase", legName());
            System.out.println("MP_LEG " + legName());
        }
        legs.get(leg).step().accept(age);
        age++;
    }

    private void sample() {
        LocalPlayer p = me();
        if (p.getZ() > -38) {
            minGap = Math.min(minGap, p.getBoundingBox().minY - SEA);
            everWet |= p.isInWater();
        }
        maxSpeed = Math.max(maxSpeed, FlightController.BODY.speed());
    }

    // ------------------------------------------------------------------ helpers

    private String legName() {
        return leg >= 0 && leg < legs.size() ? legs.get(leg).name() : "setup";
    }

    private static net.minecraft.client.Options opts() {
        return Minecraft.getInstance().options;
    }

    private static LocalPlayer me() {
        return Minecraft.getInstance().player;
    }

    private static void look(float yaw, float pitch) {
        me().setYRot(yaw);
        me().setXRot(pitch);
    }

    private static void click(KeyMapping k) {
        KeyMapping.click(k.getDefaultKey());
    }

    private static void release() {
        var o = opts();
        for (KeyMapping k : new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint}) k.setDown(false);
    }

    private static void shot(String name) {
        Minecraft mc = Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), m -> {});
    }

    private static Path shared(String name) {
        return Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize().getParent().resolve(name);
    }

    private static void write(String name, String value) {
        try {
            Files.writeString(shared(name), value);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static String read(String name) {
        try {
            Path f = shared(name);
            return Files.exists(f) ? Files.readString(f).trim() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void expect(boolean ok, String note) {
        String line = (ok ? "MP_OK " : "MP_FAIL ") + "[" + (host ? "host" : "guest") + "] " + note;
        System.out.println(line);
        lines.add(line);
        if (!ok) failures.add(note);
    }

    private void fail(String note) {
        expect(false, note);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        lines.add("MP_RESULT " + (host ? "host " : "guest ") + (failures.isEmpty() ? "PASS" : "FAIL " + failures));
        lines.forEach(System.out::println);
        try {
            Files.write(Minecraft.getInstance().gameDirectory.toPath().resolve("mp-report.txt"), lines);
        } catch (IOException ignored) {
        }
        Minecraft.getInstance().stop();
    }

    private static String fmt(double v) {
        return String.format("%.3f", v);
    }
}
