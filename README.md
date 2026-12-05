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

Thirteen powers sit on a **power wheel**. **Hold Z** to open it: move the mouse toward a power (the view stays still) or scroll, and let go to choose it. **Tap Z** to step to the next power. **V** uses the chosen one. The icon beside the hotbar shows the chosen power and its cooldown. Every power works on foot or in flight.

| Power | What it does |
| --- | --- |
| **Telekinesis** | Hold V to grip what you look at (mobs, players when PvP is on, items, arrows) and carry it where you aim; let go to throw it. Something thrown hurts what it hits. With nothing in reach, V is a shove of force. |
| **Ember** | A fast fire bolt that bursts into a fireball and sets things alight. |
| **Frost** | A cone of cold that freezes, slows and puts out fire. |
| **Crimson Rift** | The world turns red and black, a rune circle fills the screen and binds the ground, then one cut splits the view and shatters it. |
| **Black Sun** | A black hole in a crimson sky bends the world behind it and drags everything up into it, then collapses. |
| **Detonation** | Three magic circles stack into a pillar of light, then a blast that climbs into a mushroom cloud. |
| **Singularity** | A violet eye that swallows everything loose around it (mobs, items, arrows), then implodes. |
| **Tempest** | Calls down a tornado that follows your aim and whirls up whatever it touches. |
| **Rewind** | A golden clock runs backward: you heal, fires go out, and every block your powers broke within 1,024 blocks flies back into place. |
| **Stasis** | Time stops in a 20-block sphere. Blows landed while it holds all land at once when it breaks. |
| **Horizon Cleave** | A ring of light sweeps out from you at chest height and cuts through everything at that height. |
| **Starfall** | An eclipse gathers the ground into a boulder, sets it burning and drops it. |
| **Zenith** | A sun grows over your head, lights the land below it, then falls where you aim, like a nuke. |

**Limit break.** Hold V on any blast power (Ember, Crimson Rift, Black Sun, Detonation, Singularity, Starfall, Zenith) to overcharge it, and let go to cast it. A tap casts it as usual.
- **While you gather it:**
  - a flaming aura wraps you, with lightning crawling over it;
  - magic circles turn under your feet;
  - the ground tears loose and rocks lift off to hang round you;
  - the world drains dark and outlines itself in the power's colour, under a storm sky;
  - the lens narrows and the ground shakes harder and harder.
- **At full charge (3.5 seconds):** a pillar of light climbs to the sky and a heartbeat starts. The meter over the hotbar reads **LIMIT BREAK**.
- **When you let go:** the rocks are thrown out in a ring of force and the lens kicks open. The blast goes off up to **2.5 times bigger**: fireball, mushroom cloud, crater, shock wave and damage.
  - An overcharged Ember, Black Sun or Singularity grows from a fireball into a full mushroom cloud.
  - Past about twice the size, every blast melts its crater floor.
- **On the server:** it times the hold itself. `overcharge` in `axthers_heros-powers-server.toml` sets the most a full charge gives (1 to 4; 1 turns it off). Sizes are capped (crater 72, shock wave 400, flattened ground 200) so even a 4× Zenith fits the server's log and Rewind's reach.

The big set pieces are drawn by their own Veil post pipeline, `axthers_heros:powers`:
- magic circles, and black holes that lens the world behind them;
- suns, a molten boulder and light pillars;
- a raymarched tornado, the stasis bubble and a geodesic cage;
- **raymarched fireballs and mushroom clouds**, which billow, roll, burn white, then orange, then out to smoke lit by the sky.

All of it is tested against the world's depth, so terrain hides it correctly. The pipeline renders in HDR, with real bloom, god rays and a lens streak from a blast's light, and a tonemap that keeps fire's colour as it burns white. A blast also **lights the land around it, with shadows**, and Zenith's falling sun and Starfall's meteor light the ground below them as they come.

**Powers blow up the world, like a nuke going off.** Every big hit sends a **shock wave** racing out at 60 blocks a second. It throws and hurts everything it passes, and tears down trees, walls and roofs. It burns the ground black and sets it alight, and fuses sand near the middle to glass.

| Power | Crater radius | Shock wave reach | Flattened within |
| --- | --- | --- | --- |
| Zenith | 42 | 176 | 100 |
| Starfall | 28 | 128 | 66 |
| Detonation | 20 | 96 | 48 |
| Black Sun | 14 | 72 | 36 |
| Crimson Rift | 14 | 60 | 30 |

Fully overcharged (the default 2.5×):

| Power | Crater radius | Shock wave reach | Flattened within |
| --- | --- | --- | --- |
| Zenith | 72 | 400 | 200 |
| Starfall | 48 | 320 | 144 |
| Detonation | 35 | 240 | 104 |
| Black Sun | 24 | 180 | 78 |
| Crimson Rift | 24 | 150 | 65 |

- Craters open from the middle out, and Starfall and Zenith leave molten floors and magma lips.
- Forked fissures crack out across the land, and hundreds of chunks fly, trail smoke and come down as real blocks.
- Tempest rips up the ground it passes over, and Horizon Cleave cuts everything at chest height out to 72 blocks so the tops slide off.
- Frost freezes water and lays snow, and a body thrown with telekinesis punches a hole and sends out a small wave.

**Seen from afar:**
- The flash comes first.
- The sound, the shake and a gust of grit arrive only when the shock wave reaches you, at its real speed, as with a real blast.
- Smoke climbs from the burning ground, and ash falls for a while afterwards.

The server never stalls for it: craters, waves, fissures and Rewind all work through a shared time budget each tick.

Every change is logged, so **Rewind puts it all back** within 1,024 blocks, however much broke: it first stops anything still flying and any wave still running, then restores each block where nothing has been built since. Chunks out there that nobody has loaded are loaded for it while it works, at most 48 at a time per Rewind, so a long reach never floods the server with chunk loads.

**You see it happen backward.** The last block broken goes home first, so a blast runs in reverse, its far edge first and its centre last, over about three seconds:
- a block the blast tore out falls back in from beyond its spot and high above it, spinning, and settles exactly into place with its own placing sound;
- a chunk that came down somewhere lifts off where it lay and arcs home;
- a block fire burnt re-forms out of golden embers.

Up to 1,800 blocks fly at once on each player's screen; any more simply appear as they land. The server sets each block only when its flight lands, and only if nothing was built there meanwhile. Fire a blast sets spreads like any fire, and the log follows it: every block that fire (or fire spread from it) burns, and every spot it spreads to, is logged, so Rewind puts out the fire and puts back what it burnt. TNT the fire sets off is not brought back, and fire that spreads beyond Rewind's 1,024 blocks is out of its reach. Claims and spawn protection are respected (powers ask the same break and place events a player would), and chests and other block entities are never touched. To keep the ground intact, set `destructive = false` in `axthers_heros-powers-server.toml`; the ground then shatters only visually.

**Impact frames.** Every big hit plays like an anime impact. For about a quarter of a second the screen flips through flat ink frames: black silhouettes on white, white on black, the power's colour, with manga speed lines bursting from the hit. The nukes get eight frames, one of them the picture's own negative, then a blinding overexposed flash. The world freezes for a beat, the lens slams in with a radial blur and split colour, shock rings tear through the air and across the ground, a wave of dust runs out along it, and the speed lines fade over the real picture. The frames and the freeze can each be switched off in `axthers_heros-powers-client.toml` (`impact_frames`, `hit_stop`), for anyone bothered by flashing images.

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
| `axthers_heros-powers-server.toml` (server) | Powers on or off, ultimates on or off, `destructive` (on), whether powers hit players (follows PvP), damage and cooldown scale. |
| `axthers_heros-powers-client.toml` | Impact frames, hit-stop, and the power the wheel last chose. |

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
