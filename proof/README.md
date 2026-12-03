# Proof: Super Human Era 0.8.0

Everything here comes from automated runs of the packaged `axthers_heros-0.8.0+1.21.1.jar`, loaded from each game's `mods` folder with GeckoLib 4.9.6 and Veil 4.5.2. Every game window was created hidden and never took focus.

## Single-player flight course (`testing/flight-course`)

- `course-log.txt`: every check the run made. Result: **COURSE_RESULT PASS**, 93 of 93 checks.
- `course-report.txt`: the same checks, plus frame times per leg and the capture conditions.
- `course-clips.txt`: every clip the avatar's animation controllers were playing on a drawn frame. A clip counts only once GeckoLib is actually running it, not when the picker names it.
- `course-clips-by-leg.txt`: the leg where each clip was first seen.
- `course-sounds.txt`: every sound the game asked to play, with its leg, tick, requested volume and pitch.
- `screenshots/`: 42 real frames at 1920×1080.
- `video/`: four animated WebP clips built from frame sequences (skim and boost, dive, loop and tricks, landing on stone). Frames were captured every 2 or 3 game ticks at 1920×1080 and play back at that real-time spacing, scaled to 960×540.

What the run checks, beyond 0.7.0:
- **Every new clip plays.** That covers rise and sink on the spot, both strafes, the boost and its left-handed mirror, backward climb and sink, the squeeze in the 1×1 tunnel, the low pass and its mirror, steep climb and dive, both hard carves, and the dive, climb, skim and fast-skim mirrors. It also covers the reverse turn, the run-out touchdown, the vertical launch, the stepped soft landing and the striding launch.
- **Hand-trail IK.** On every tick the trail was solving, the trailing palm's height over the water was measured. The median was 0.029 blocks against a target of -0.02, over 78 ticks. The 90th percentile was 0.39, set by the frames where the reach is still easing in.
- **Tricks on the new keys.** Holding Alt and tapping W, S, A or D plays the front flip, backflip, left roll and right roll.
- **Sounds.** The takeoff starts the elytra wind loop. A boost requests the Warden's sonic boom at volume 0.22 to 0.42 (vanilla plays it at 3.0) over the mod's own burst. A dive requests the high-speed splash.

## Two-player test (`testing/multiplayer`)

Two hidden clients ran at the same time, each with its own game folder. The host opened a superflat LAN world (an integrated server, port 25599) and watched as a spectator riding behind the guest. The guest joined over the network and flew a route: a takeoff from a tower, a skim, a boost over the water ended with S while W was still held, a deliberate dive, a breach and a flight back to land.

- `multiplayer/guest-report.txt`: **PASS**, 8 of 8. The guest stayed dry through the skim (lowest gap 0.156) and the 4.8 b/t boost, dove in, breached and landed.
- `multiplayer/host-report.txt`: **PASS**, 13 of 13. The host drew the guest as the flight avatar, playing their takeoff, skim, boosted skim, dive and breach. It heard their Warden boom and dive splash. The server made **0** water put-backs and **0** speed put-backs, and the guest's flight never faded. Its debug log, which records every put-back, had none. The report also lists every clip and sound the host saw and heard, by leg.
- `multiplayer/screenshots/`: the host's view at 1920×1080, two frames per leg.

This test found a real bug, fixed in 0.8.0. Holding W while tapping S nets to no input on the client, so the boost carried on. The server ended the boost on S alone and dropped its speed allowance. It then put the guest back every tick until it grounded them and their flight faded. S now ends a boost on the client too, even with W held.

## Capture conditions

- **Window:** created hidden and undecorated, sized to exactly 1920×1080 for the course host. It was never shown and never took focus.
- **Settings:** sound muted (master volume 0), render distance 12, Fancy graphics, vsync off, frame limit 260.
- **World:** superflat. No mobs, daytime and clear weather locked.
- **PC:** RTX 5070 Ti, shared with other work during the run.

## What the frame times do and do not show

Per-leg averages were 0.6 to 1.3 ms per frame. The 99th percentile was 1.4 to 4.6 ms. The worst single frame was 78 ms, on the first takeoff (shader warm-up); every other leg's worst frame was under 23 ms. The frame after each screenshot is left out. These numbers are optimistic: a hidden window may not present to a screen, and the 260 fps limit did not hold. Read them as relative costs between legs.

## Not shown here

- **Audio was not listened to.** The runs are muted. `course-sounds.txt` proves what the game asked to play and at what volume, not how it sounds.
- **Not a dedicated server.** The two-player test uses a LAN-opened integrated server. A dedicated server needs its EULA accepted, which has not been done on your behalf.
- **Not tested:** slim skins, armor and held items on the avatar, network latency, and Iris shaderpacks.
