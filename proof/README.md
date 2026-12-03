# Proof: Super Human Era 0.7.0 flight course

Everything here comes from one automated run of `testing/flight-course`. The run used the packaged `axthers_heros-0.7.0+1.21.1.jar` from the game's `mods` folder, with GeckoLib 4.9.6 and Veil 4.5.2.

- `course-log.txt`: every check the run made. Result: **COURSE_RESULT PASS**, 36 of 36 checks.
- `course-report.txt`: the same checks, plus frame times per leg and the capture conditions.
- `course-clips.txt`: every animation clip the avatar renderer actually selected during the run.
- `screenshots/`: real in-game frames at 1920×1080 from the hidden test window.

## Capture conditions

- **Window:** created hidden and undecorated, then sized to exactly 1920×1080. It was never shown on screen and never took focus.
- **Settings:** sound muted (master volume 0), render distance 12, simulation distance 8, Fancy graphics, vsync off, frame limit 260.
- **World:** superflat. One player, no mobs, daytime and clear weather locked.
- **PC:** RTX 5070 Ti. The run shared the PC with other work.

## What the frame times do and do not show

Averages were 1.0 to 2.0 ms per frame (about 500 to 990 fps). The 99th percentile was 2.2 to 6.6 ms. Worst single frames:
- 73 ms on the first takeoff (shader and resource warm-up)
- 24 ms on the first skim
- 18 ms in the loop leg
- 16 ms on the first hard landing

These are optimistic. A hidden window may not present to the screen, and the 260 fps limit did not hold. Treat them as relative costs between legs, not as a 1080p guarantee for a visible game window.

## Not shown here

- **Video:** none. These are stills only.
- **Audio:** sound was muted, so nothing was listened to.
- **Multiplayer:** no real multiplayer or dedicated-server network test was run.
- **Not tested:** slim skins, armor, held items, and other players seen in flight.
- **Underwater shot dropped:** the front-camera shot of the boosted skim was removed. That camera sits below the water while skimming and showed the flier from underwater.
