# Proof: Super Human Era 0.9.0

Everything here comes from automated runs of the packaged `axthers_heros-0.9.0+1.21.1.jar`, loaded from each game's `mods` folder with GeckoLib 4.9.6 and Veil 4.5.2. Every game window was created hidden and never took focus. All runs below used the same final JAR.

## What changed in 0.9.0

- **The rig is drawn as the player.** The client-only stand-in entity is gone. A flying hero is now drawn by GeckoLib's replaced-entity renderer for the player itself. Animation state is kept per player, and no vanilla body is drawn underneath. Hurt flash, invisibility, the glowing outline and the name tag now follow the real player.
- **Neck and shoulders.** The rig gained a neck and a shoulder bone on each side, in both the Blockbench source and the runtime geometry (`art/flight/restructure_rig.py`).
  - The neck takes 40% of every head turn.
  - Each shoulder rises as its arm lifts past 50°. The arm gives that angle back, so its direction is unchanged.
  - The outside shoulder reaches forward in a carve, and the wind presses both shoulders back at speed.
  - The hand-trail IK now solves in the shoulder's frame.
- **What the player wears.** The rig draws:
  - armor in every slot: dyed leather, trims, glint, modded armor models through NeoForge's client item extensions, GeckoLib armor, and heads worn as helmets;
  - what each hand holds;
  - the cape;
  - a worn elytra, folded on the back.
- **Fixed on the way:**
  - The elytra was drawn at half size from the waist, because vanilla models start in their baby layout.
  - The server put a lagging player back into the water after a breach. Flight started on the server a round trip before the client's skim took over. The server now waits for that round trip, sized from the player's measured latency.
  - Lagging observers missed the breach beat.
  - A spectator saw an invisible flier as solid; it is now faint, as on the regular model.
- **Key conflict notice.** Iris binds Reload Shaders to R, the boost key you chose. The game now says so once per world, and does the same for any other mod's key that shares a flight key. Nothing is rebound.

## Single-player flight course (`testing/flight-course`)

- `course-log.txt`: **COURSE_RESULT PASS**, 108 of 108 checks. That is the 93 from 0.8.0 plus the new ones.
- `course-report.txt`, `course-clips.txt`, `course-clips-by-leg.txt` and `course-sounds.txt`: as in 0.8.0. The clips-by-leg file now ends with what the rig drew in each outfit phase.
- `screenshots/`: 48 frames at 1920×1080, including `29`–`34` for the outfits.
- `video/`: animated WebP clips of skim and boost, dive, loop and tricks, and the stone landing.

New checks, each read from what the renderer actually drew:
- **Armor, wide skin:** a diamond helmet, iron chestplate, dyed leather leggings and golden boots are drawn in flight, with a sword in the main hand and a shield in the off hand. Arms are wide.
- **Slim skin:** a slim skin flies with slim arms, a cape, a bow and a torch, and no armor once it is taken off.
- **Elytra:** a worn elytra is drawn and the cape gives way to it, as on the regular model.
- **Hand IK:** median palm height over the water 0.019 blocks, over 78 ticks.

## The same course under Iris (`iris/`)

The course was flown with Iris 1.8.14-beta.1 and Sodium 0.8.13 installed in the mods folder. The shaderpack was written for this project (`testing/flight-course/shaderpack`): a shadow pass, lit entities and terrain, and a final grade.

- `iris/course-log.txt`: **COURSE_RESULT PASS**, 108 of 108. One check is that the player is told once about the R conflict.
- `iris/screenshots/`: six full frames under the pack, and `compare-*.png` sheets with the plain run above and the Iris run below.
  - **Draws through the pack:** the rig, armor, held items, the slim skin, the elytra, the wake trail and the boom shell.
  - **Missing under the pack:** the HDR glow halo around a boosting body.
  - **Lights:** Veil turns its dynamic buffers off under Iris, so its point lights are off too. That comes from Veil's code; I did not check it on screen.
- **Not tried:** large packs such as Complementary or BSL.
- **Iris 1.8.12 / Sodium 0.6.13 does not start:** Veil 4.5.2 refuses Sodium below 0.8.12.

## Two-player tests (`multiplayer/`)

Two hidden clients ran on a LAN-opened world, as in 0.8.0. The guest now flies in a chestplate and boots with a sword, and finishes with a hover while the host makes them invisible.

Each folder holds that run's `host-report.txt` and `guest-report.txt`:

| Run | Guest's connection | Host | Guest |
| --- | --- | --- | --- |
| `direct` | straight to the server | PASS 17/17 | PASS 9/9 |
| `lag100` | through a relay: 100 ms each way, ±20 ms jitter | PASS 17/17 | PASS 9/9 |
| `lag250`, `lag250b`, `lag250c` | 250 ms each way, ±50 ms jitter (about half a second round trip) | PASS 17/17, three times | PASS 9/9, three times |

Every run checks:
- the host draws the guest on the rig with their chestplate and boots, and their name tag shows over them in flight;
- the invisible guest is drawn faint, armor solid, for the spectating host;
- the host sees and hears the takeoff, skim, boosted skim, dive and breach;
- the server makes **0** water put-backs and **0** speed put-backs, and the flight never fades.

The guest's boost reached 4.8 blocks per tick and its skim stayed dry at every latency.

Before the breach fix, one of the 250 ms runs failed with 2 put-backs during the breach. That bug is fixed and covered by a new GameTest, `core/water_breach_waits_for_the_client`.

`multiplayer/screenshots/`: the host's view from the last 250 ms run, two frames per phase.

## GameTests

`gradlew.bat runGameTestServer`: **all 61 required tests passed** (60 from 0.8.0 plus the breach regression). This runs in a dedicated-server environment, so the rig's client classes stay out of the server.

## Capture conditions

As in 0.8.0:
- **Window:** hidden, 1920×1080.
- **Settings:** sound muted, render distance 12, Fancy graphics, vsync off, frame limit 260.
- **World:** superflat.
- **PC:** RTX 5070 Ti, shared with other work.

## Frame times

**Plain run.** Per-leg averages were 0.59 to 1.32 ms, and per-leg 99th percentiles 1.38 to 4.14 ms. The worst single frames were:
- 46.7 ms on the first takeoff (warm-up);
- 45.4 ms when the armor, sword and shield were first drawn;
- every other leg under 19 ms.

**Under Iris.** Averages were 0.76 to 1.81 ms, and 99th percentiles 1.45 to 5.98 ms. The worst single frames were 82 ms on the first takeoff, 80 ms when the armor was first drawn, and 66 ms on the first vertical boom.

These numbers are optimistic: a hidden window may not present to a screen. Read them as relative costs.

## Not shown here

- **Audio was not listened to.** The runs are muted, and `course-sounds.txt` lists what was requested.
- **Not a dedicated server with real clients.** The two-player tests use a LAN-opened integrated server, because a dedicated server needs its EULA accepted, which has not been done on your behalf.
- **Untested paths:** armor trims, modded and GeckoLib armor, and heads worn as helmets are implemented but were not flown. Only vanilla armor, a dyed leather piece and a vanilla elytra were.
- **Other player layers are not on the rig.** Stuck arrows, bee stingers, shoulder parrots and other mods' player render layers are not drawn while flying on the rig.
- **Rare shutdown hang.** A test client sometimes hung on quit, after its report was written, while saving the world. It hung in vanilla's chunk-unload loop with no mod code on any thread. It happened in 2 of about 12 single-player runs and was cleared by stopping that test process.
