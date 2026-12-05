# Super Human Era

Superhero flight for Minecraft **1.21.1**, NeoForge **21.1.219**, and Java **21**. Formerly Axther's Heros Mod: the mod id is still `axthers_heros`, so existing configs and worlds keep working.

## Fly

| Control | Action |
| --- | --- |
| **H** | Take off (hold jump as you press it to launch straight up). Press again to release the power and slow-fall in Survival. After a landing the power stays on: double-tap jump to lift off again. |
| **W / A / S / D** and mouse | Follow your aim or bank sideways. Hold **S** to brake: past a standstill it becomes backward flight. Look down while flying backward to climb backward. |
| **Space / Sneak** | Rise or descend. Aim down while moving forward for a faster landing. |
| **Sprint + W** | Hold through three sonic booms as you approach sustained top speed. |
| **G** | Switch between **Steady**, which follows your aim and settles into a hover, and **Fluent**, which carries momentum through turns and dives. Release **W** in Fluent to look around. Hold **A/D** to carve along your current course, or **Space/Sneak** to bend it vertically. |
| **R** | Fire a sonic boom in the direction you face and jump to **96 blocks/s** at default settings. A boost never slows you, and its speed holds after you release forward, while you look around and while you skim. Press **S** to brake (even with **W** still held), or land, to end it. Recharges in 2.5 seconds. |
| **Alt + W** / **Alt + S** | Front flip / backflip: hold **Left Alt** and tap the direction. Keep steering with the mouse through the full rotation. |
| **Alt + A** / **Alt + D** | Barrel roll in that direction. |

**Loops:** pull the mouse up past straight up while flying forward at speed (W held) and you go over the top into inverted flight. Hovering or flying slowly, looking up or down stops at the vertical, as on foot. Let go of W while upside down and the view rolls back upright.

Every key is rebindable in Controls. Boost moved from B to R, and tricks from R + direction to Alt + direction in 0.8.0. A game that already saved its controls keeps the old keys until you rebind them or press Reset in Controls. Powered flight uses a **15/16-block hitbox** and fits through a one-block opening.

## Powers

Thirteen powers sit on a **power wheel** with two pages: **Powers** (Telekinesis, Ember, Frost) and **Ultimates** (the other ten). Every power works on foot or in flight.

| Control | Action |
| --- | --- |
| **Hold Z** | Open the wheel on the equipped power's page. Point with the mouse or scroll (the view stays still), and let go to equip what you point at. Pointing back into the middle, Escape, or losing focus keeps what was equipped. |
| **Tab** (while the wheel is open) | Show the other page. It equips nothing until you let go of Z. The player list waits while the wheel owns Tab. |
| **← / →** (while the wheel is open) | Step to the previous or next slot, for playing without the mouse. |
| **Tap Z** | Step to the next power on the equipped page. |
| **V** | Use the equipped power (never the one the wheel is pointing at). Hold it on a blast power to charge. |

The wheel's slots never move: three wide wedges on Powers (the grip at the top, Ember clockwise, Frost counterclockwise), ten equal sectors on Ultimates. The equipped one has a notch, the one under the pointer extends its rim, a cooling one shows a shrinking arc and its seconds, and a page the server switched off shows a lock and says so. The middle shows the glyph, the name, one line on how to use it, and whether it is ready; beside the wheel, a card with what it does and a small diagram of where it reaches. The hotbar shows the same glyph with the page's mark, a charge rim and the cooldown. Opening the wheel while you hold V does nothing until V is let go and Z pressed again, so browsing can never throw a grip or fire a charge.

**Each power leaves its own mark.** One second of the impact, or what it leaves behind, should name it, with the HUD hidden and no colour to go on:

| Power | What it does | What it leaves |
| --- | --- | --- |
| **Telekinesis** | Hold V to grip what you look at: four brackets pinch shut round it and two tension lines bend as it lags behind your hand. Let go to throw it; it trails its own outline and hurts what it hits. With nothing in reach, a palm of force. | Dust pressed flat against the face it hit (on a wall the fan lies on the wall). No crater. |
| **Ember** | A fast bolt with a bright seed and a tail of split cinders. Hold V to charge a **Cinder Bloom**: sparks creep in to your knuckles. | It opens like a flower against what it hit: a floor takes a fan of scorch ahead of it, a wall takes flames up its face, water only hisses and steams. |
| **Frost** | A breath of cold that shows its real cone as it goes; what it catches is chilled and slowed and crusts with facets. | Rime drawn over the surfaces inside the cone, trunk first, needles second; still water freezes, fire goes out. No snow is laid. |
| **Crimson Rift** | A binding circle; red registration marks at the two ends of one slanted plane; then the cut: a hairline of daylight, dust leaving its two faces in opposite directions. Only what the plane passes through is struck. | A long narrow fault down the aim and a slanted incision through a wall, the same plane in both. The seam opens black, edged in crimson, and shuts like a book. |
| **Black Sun** | A black sun high over the mark: the horizon takes a thin crimson rim and dust and shadow stand up off the ground, drawn upward. The corona turns edge-on. | Its rim falls as a dark ring; a band of light sweeps out along the ground; a shallow ring scar with a quiet middle. |
| **Detonation** | Three seals lock in turn, each with its own mechanism: the bottom bolts to the ground, the middle turns home, the top slams down. | A white core launches a column and a **mushroom cloud** (the only one). A bowl. |
| **Singularity** | A compact violet eye near the ground: everything loose (mobs, items, arrows) slides sideways into tightening orbits and in. | At its tightest, one bright point in an emptied space and a dry click. The ground is fluted in toward a pinched middle. |
| **Tempest** | A tornado that follows your aim: gravel skips off its leading toe, leaves climb its wall, water throws a spray band. | A ragged track along the path it really took, so from above you see where you turned. |
| **Rewind** | A clock at your feet turns back. Every block your powers broke within 1,024 blocks flies home, the last broken first; far-off work answers with pinpricks of gold. | The clock fills with the real share done and closes when the last block has really landed, with one forward tick. With nothing to undo it says so. |
| **Stasis** | A faceted boundary runs out to 20 blocks and time stops inside: flecks hang still, stopped arrows keep thin echoes, and a blow leaves a restrained notch. | When it breaks the notches go dark together, the pane comes apart in triangles, and every stored blow lands at once. |
| **Horizon Cleave** | An edge-on glint at chest height, then a thin level wafer running out, bright where it passes through solid blocks. | A line of same-height cuts across every post it went through; what stood on the cut slides off after the front reaches it. |
| **Starfall** | The casting ground is gathered into a dark rock overhead; as it falls only its leading face burns. | The mass stays in sight as the ground gives way: a pit, a jagged crown of ejecta whose heavy chunks land one by one, cracks in the ground. No fire, no mushroom. |
| **Zenith** | A second sun grows over your head (a dark surface under a bright rim, prominences looping off it) and falls where you aim. | Its lower half spreads into a broad disk and a wall of light rolls out over the land; concentric heat terraces with a molten middle; arches of plasma collapsing round it. |

Casting on the flight rig plays each power's own hand: a guiding hand for the grip, a flick for Ember, an open sweep for Frost, two fingers cutting for the Rift, a level palm for the Cleave, an arm raised for Zenith, elbows drawn in for Singularity, a hand turned like a clock for Rewind. Left-handed fliers use the other side. On foot the arm swings as before.

**Limit break.** Hold V on a blast power (Ember, Crimson Rift, Black Sun, Detonation, Singularity, Starfall, Zenith) to charge it, and let go to cast it. A tap casts it as usual. At full charge (3.5 seconds) the meter over the hotbar reads **LIMIT BREAK** and the cast goes off up to **2.5 times bigger** (`overcharge` in `axthers_heros-powers-server.toml`, 1 to 4; 1 turns it off). A charge only makes a power bigger, never another kind: there is no mushroom on anything but Detonation and no molten floor on anything but Zenith. Each has its own full-charge form: Cinder Bloom (two ranks of petals), Misprint (the cut's two faint copies slide into register), Totality (broken corona arcs swing into one disk), Cathedral (the cap punches through two condensation collars), Event Knot (three loops braid round the eye and vanish in reverse), Crownfall (bright fragments streak through the ejecta) and Last Dawn (arches open like petals round the horizon). These are all looks; none adds a hit. Ember charges in the hand; the others gather an aura, circles and hovering rocks as before. Losing focus or opening a screen mid-charge drops it (nothing is cast), and a dropped charge still costs part of the cooldown.

**What powers do to the world.** Every change is logged, so **Rewind puts it all back** within 1,024 blocks. It first stops anything still flying and any wave still running, then restores each block where nothing has been built since; a block a player put down after the fight stays. Grass that crept onto dirt a crater laid bare, or died under a fallen chunk, is put back too. Chunks out there that nobody has loaded are loaded for it while it works, at most 48 at a time per Rewind. You see it happen backward: torn-out blocks fall back in, landed chunks lift off and arc home, burnt blocks re-form from embers. Fire a power lights spreads like any fire and the log follows it, so Rewind restores what it burnt. Claims and spawn protection are respected (powers ask the same break and place events a player would), and chests and other block entities are never touched. With `destructive = false` in `axthers_heros-powers-server.toml` no block is changed at all; every mark above is then drawn without touching the ground.

| Power | Shape (default, then fully charged) |
| --- | --- |
| Zenith | terraced bowl 42 (72), widest wave 176 (400) with fire |
| Starfall | pit 28 (48), crown and cracks, wave 128 (320), no fire |
| Detonation | bowl 20 (35), wave 96 (240) |
| Black Sun | ring 8-12.5 (12.6-19.8), wave 72 (180), no bowl |
| Singularity | flutes 9 (14), no wave |
| Crimson Rift | one plane 26 long (41), 1.4 thick, no wave |
| Horizon Cleave | a level cut out to 72 |

**Seen from afar.** The flash comes first; the sound, the shake and a gust of grit arrive only when a blast's front reaches you, at its real speed. A player past the 192 blocks spells are drawn at but inside a front's reach (a full-charge Detonation, Starfall or Zenith) still sees a column of its light on the horizon and hears it arrive on time, even one who comes into range after it started.

**Every shape is drawn as plain world geometry** (seams, rings, ribbons, facets), so it holds with post effects off and under a shaderpack. The Veil post pipeline `axthers_heros:powers` adds light on top: black holes that lens the world, suns, raymarched fireballs and mushroom clouds in HDR, bloom, god rays, a blast's light with shadows. Big hits can also play an anime **impact frame** and a beat of **hit-stop**. **Reduced effects** (`reduced_effects` in `axthers_heros-powers-client.toml`) turns off flashes, whiteouts, inverted ink frames, colour grades, the screen-wide slash and lens kicks, and halves the shake, keeping every shape and warning; each of those can also be switched off on its own.

**Sound.** Twelve of the powers' sounds are original, synthesised for this mod (`art/powers/make_sounds.py`): the grip's tension and snap, the Singularity's whistle and click, the Black Sun's choir, the Stasis escapement and restart, the Cleave's wire, Zenith's chord, Starfall's howl, Rewind's turning hand and its last tick. The rest are vanilla sound events, referenced, not copied. Every sound has a subtitle.

## Water

Powered flight **skims water instead of falling in by accident**. Coming down toward exposed water at any ordinary angle, at any speed up to a full boost, eases you onto the surface. The hitbox stays **0.15 blocks** above it, and the downward part of your motion becomes speed along the surface, so a skim never costs momentum or a boost. The skim never pulls you down from higher up, never lifts you while you climb, and lets go when the water ends. Falling water (waterfalls) and lava are never skimmed, and terrain still blocks you as usual.

**To dive in**, look nearly straight down (**85°** below the horizon, measured from world down) for a moment and fly downward. A flick of the mouse, flying backward with **S**, or a flip or roll passing through straight down never opens the dive. Below the surface, flight hands over to normal swimming and breath. **Surface with Space held** to burst back into flight.

The server applies the same rule to every move it receives and puts a flier back if they sink in without a dive.

Skimming has its own **Afterimage** poses. A relaxed low pass, a committed fast skim and banked carves each have their own silhouette. Very low over the water, one hand trails through the spray: inverse kinematics solve that arm each frame so the palm touches the real surface at whatever height the skim settles. Pulling up hard throws a crescent of spray. A dive and a breach each get their own entry and exit. A boost over water drives a pressure ring and a sheet of spray into the surface.

## Silhouettes

A flying hero is drawn on a jointed GeckoLib rig in place of the player model. It is GeckoLib's replacement renderer for the player itself, not a stand-in entity, so the hurt flash, invisibility, the glowing outline and the name tag follow the real player, and no second body is drawn underneath. The rig wears the player's skin (wide or slim arms, with the outer layers), armor in every slot (dyed leather, trims, glint, modded armor models and heads as helmets), what each hand holds, the cape, and a worn elytra folded on the back. Its hierarchy runs root, body, hips (pelvis), chest, torso, neck, head, a shoulder bone for each side, upper arm and forearm, thigh and shin. The neck takes a share of every head turn. Each shoulder rises as its arm lifts past 50°, reaches forward on the outside of a carve and is pressed back by the wind at speed. Animation state is kept per player.

It plays **94 clips**. Each sustained pose answers a flight state. Rising or sinking slowly on the spot, sliding sideways, a held boost (both fists forward), a tight 1×1 squeeze, a fast low pass over land, near-vertical rocket climbs and missile dives, and hard carves past 48° of bank each have their own pose. Carve poses play only for a turn held for a moment; sweeping the mouse back and forth leans the travel pose instead, so the body never thrashes between silhouettes. Backward flight tilts into its own climb and sink. One-shot beats cover braking through a standstill into reverse, running out a fast touchdown and a straight-up launch with jump held. A player whose main hand is set to left leads with the left side: the travel, skim, dive, climb, boost and low-pass poses have mirrored twins. `docs/ANIMATIONS.md` lists every clip, its trigger and whether the automated course saw it play.

## Landings

A landing's strength is how hard you hit the ground, not how fast you were flying along it. A fast, shallow touchdown is a skid, a dive into the ground is a hard landing. On touchdown the impact samples the surface you hit and sends temporary block displays out in rings. They leave the terrain untouched, are capped at 72 per client, and clear within 28 ticks.

## Visuals

Every screen effect runs through one Veil post pipeline, `axthers_heros:flight`, which is attached only while something is on screen.

- **Shockwaves bend the image.** A sonic boom sends out a refracting air shell. Landings, takeoffs, dives and booms over water send a ring across the surface. Walls between you and a shell hide it.
- **Energy glows in HDR.** At speed and under boost, a hero's wake carries a hot core, and sonic rings and force rings burn a bright rim. This glow is drawn into a separate HDR buffer that shares the world's depth, then blooms through a four-level blur.
- **Booms and landings light the world.** Veil deferred point lights flash on each boom, takeoff, landing and crash, and a boosting hero carries a cool light.
- **Speed is felt at the edges.** Radial blur streams from the point you are flying toward. Wind streaks run in first person. The edges of the screen darken with speed, dives and hard turns. A boost adds colour fringing and a cold grade.

## Sound

The flight wind is built on Minecraft's elytra flight sound. Booms use the **Warden's sonic boom**, kept well below its vanilla volume and pitched lower for each tier, over the mod's own air crack. A dive splashes harder the faster you enter, and a breach splashes and relaunches.

## Settings

| File | Settings |
| --- | --- |
| `axthers_heros-flight-server.toml` (synced to clients) | Speeds and boost cap, survival costs, crash and landing damage, movement validation. `[water]`: `water_skim`, `skim_clearance` (0.15), `dive_angle` (85), `dive_exit_angle` (80), `dive_intent_ticks` (2). |
| `axthers_heros-flight-client.toml` | Camera roll (0 keeps the horizon level, 1 is full cinematic roll), chase camera, shake, speed and dive FOV, landing hitch, speed lines, wind volume, coach. |
| `axthers_heros-visuals-client.toml` | Post effects, glow and glow strength, dynamic lights, shockwave distortion, speed blur, chromatic aberration, flash. Every effect can be turned off. |
| `axthers_heros-powers-server.toml` (server) | Powers on or off, ultimates on or off, `destructive` (on), whether powers hit players (follows PvP), damage and cooldown scale, `overcharge`. The wheel shows the server's choices. |
| `axthers_heros-powers-client.toml` | The equipped power, the wheel's page and each page's last choice (saved by id), compact wheel, `reduced_effects`, impact frames, hit-stop, flashes, lens effects, screen shake. |

## Install

Install the mod JAR and GeckoLib on both client and server. Install Veil on each client. Tested with:

- [GeckoLib 4.9.6 for NeoForge 1.21.1](https://modrinth.com/mod/geckolib/version/k7D9pAsm)
- [Veil 4.5.2 for NeoForge 1.21.1](https://modrinth.com/mod/veil/version/IpGnlNgK)

**Iris (optional):** tested with Iris 1.8.14-beta.1 and Sodium 0.8.13, using a small test shaderpack written for this project (a shadow pass, lit entities and terrain, a final grade). Veil 4.5.2 refuses Sodium older than 0.8.12, so the older Iris 1.8.12 / Sodium 0.6 pair will not start. With the pack on, the full flight course passes. The rig, armor, held items, trails and shockwave shells all draw through the pack. The HDR glow halo does not show. Veil also turns its dynamic buffers off under Iris, so the dynamic lights are off too; that comes from Veil's code, not from looking at it in game. Large packs such as Complementary or BSL were not tried.

**Iris uses R too.** Iris binds Reload Shaders to R, the boost key, so a boost would also reload the shaderpack. The game says so once per world in chat; rebind one of them in Options > Controls. The same notice appears for any other mod's in-game key that shares a flight key.

## Build, test and edit

- `gradlew.bat build` produces `build/libs/axthers_heros-<version>.jar`. Earlier release JARs are kept in `releases/`.
- `gradlew.bat runGameTestServer` runs the server and movement regression suite.
- `testing/flight-course` contains a hidden-window client. It flies a scripted course: ocean, beach, low bridge, a 1×1 tunnel, open fields and landing pads in five materials. It checks the skim, dive, breach, momentum, camera continuity, the hand-trail IK, cleanup, that every new clip actually plays on screen, and that the expected sounds are requested. It records 1920×1080 screenshots, frame sequences, frame times and every sound. Build the mod first, then run `gradlew.bat runClient --offline --no-configuration-cache` in that folder. Add `-Ponly=dive,breach` to fly only some legs. `python testing/flight-course/make_video.py` turns the frame sequences into the animated clips in `proof/video/`.
- `testing/multiplayer` runs two hidden clients. The host opens a LAN world and watches as a spectator, the guest joins over the network and flies a skim, a boost, a dive, a breach and a landing. The host checks what it sees and hears of the guest, plus the server's water put-back and movement-violation counts. Run `gradlew.bat runHost --offline --no-configuration-cache`, then `runGuest` in a second terminal, or `bash run_pair.sh <label> [lag ms] [jitter ms]` to run both, optionally with the guest's connection passed through a local relay that delays traffic both ways. The guest flies wearing a chestplate and boots, and the host also checks the guest's name tag and armor on the rig, and an invisible guest.
- `testing/flight-course` also flies outfit legs: armor in every slot with a sword and shield, a slim skin with a cape, a bow and a torch, and an elytra. Add `-Piris` to fly the whole course under Iris and Sodium with the test shaderpack in `testing/flight-course/shaderpack`, in a separate game folder (`run-iris`).
- `proof/` holds the evidence from the last runs.
- `art/flight/hero_flight.bbmodel` is the editable Blockbench rig with all 94 clips. `art/flight/water_clips.py` and `art/flight/variety_clips.py` author the generated clips, `art/flight/sync_bbmodel.py` copies them into the rig, `art/flight/restructure_rig.py` added the neck and shoulder bones to both the rig and the runtime geometry, and `art/flight/inventory.py` writes `docs/ANIMATIONS.md`.
