# Proof: Super Human Era 0.15.0, the power identity pass

Everything here comes from automated runs of the packaged `axthers_heros-0.15.0+1.21.1.jar`, loaded from the game's
`mods` folder, in hidden windows that never took focus (RTX 5070 Ti, 1920x1080). The baseline is the 0.14.1 jar,
run through the same new witness and performance legs before any change (`baseline-0141-report.txt`). What changed,
power by power, and every balance change: `docs/POWER_PASS.md`.

## Sheets (real in-engine captures)

| File | What it shows |
| --- | --- |
| `sheet-01-powers.jpg` | One frame per power from the cast legs. |
| `sheet-02-witness.jpg` | The witness wall: one identical station per power, the same stationary camera, HUD hidden: before, the moment, after, and after Rewind (the gold block a "player" placed after the fight stays). |
| `sheet-03-witness-gray.jpg` | The "after" frames in grayscale, unlabelled. |
| `sheet-04-tap-full.jpg` | All seven chargeable powers tapped and fully charged, same moments, destruction off (as on a protected server). |
| `sheet-05-wheel.jpg` | Both pages, compact, GUI scale 2 (with the card and footprint diagram), ultimates off on the server (locked), night. |
| `sheet-06-low-effects.jpg` | Reduced effects with the post pipeline off: the shapes alone (Rift, Cleave, Black Sun, Singularity). |
| `sheet-07-baseline.jpg` | The same stations after each power on 0.14.1 (wider camera) and now. On 0.14.1 Rift, Black Sun, Detonation, Starfall and Zenith all left the same round bowl. |
| `sheet-08-multiplayer.jpg` | The multiplayer host about 210 blocks from a full-charge Detonation: no spell is drawn, its column on the horizon is. |
| `frames/` | Full-size "after" and "rewound" frames of every station. |

## Results

- **GameTests: 88 of 88** (`gametests.txt`; 71 before this pass). New: a positive and a negative case per power
  (the Rift strikes its plane and spares a target five blocks off it, and turns with the aim; Detonation leaves a bowl
  with no cracks; Ember meets a wall as a wall and spends itself in the air without touching the ground; Frost takes
  only its cone, and its ice rewinds to water; Black Sun lifts before it lets go and scars a ring with a quiet middle;
  Singularity pulls items and arrows in and lets go only locally; Tempest follows the aim; Rewind spares a later
  build; overlapping Stasis restores the flags once; Cleave spares what stands above its plane; Starfall cracks without
  melting; Zenith melts without cracking; a thrown body meets the wall's face), the wheel's pages, ids, hysteresis and
  fallbacks, and the charge's tap, full, limit, overcharge-off and cancel. The test server is headless (no client
  classes or rendering are loaded).
- **Full flight course: COURSE_RESULT PASS, 245 checks** (`course-report.txt`): every flight leg (regression), every
  power, and the new legs:
  - `wheel-pages`: the pages, the page key equips nothing, two keyboard steps equip, Escape keeps the equipped power,
    the dead zone keeps it, a long hold keeps it, the wheel key does nothing over a held cast and the charge goes on,
    a fresh press opens it, a tap stays on its page, scrolling leaves the hotbar slot, ultimates off refuses the page.
  - `focus-cancel`: losing focus mid-charge drops it and nothing is cast.
  - `tap-*` / `full-*`: each chargeable went off x1.0 and x2.5.
  - `lowfx-*`: with post effects off no post pipeline is attached, and each shape is still drawn as world geometry.
  - `witness-*`: on every one of the nine stations Rewind was cast, every block is back (0 differ) and the player's
    block stays. On 0.14.1 every station came back with 2 to 13 grass and dirt cells wrong.
  - Every power draws its shape as world geometry (counted per leg).
  - All eight power gestures were seen playing on the flight rig (`docs/ANIMATIONS.md`).
- **Iris** (1.8.14-beta.1 with Sodium 0.8.13 and the project's test shaderpack): all 13 power legs and two witness
  stations pass; the world-geometry shapes draw through the pack (`iris-report.txt`).
- **Multiplayer** (two hidden clients over LAN): the host sees the guest's Rift cut as world geometry; a full-charge
  Detonation about 210 blocks from the host (past the 192 blocks spells are drawn at, inside its 240-block front)
  sends the host no spell, but its front reaches the host and the boom arrives on the exact tick it should. Passes
  directly and through the lag relay (100 ms each way, ±20 ms) (`mp-*.txt`).

## Performance (same three scenes, same camera and hardware; hidden window)

| Scene | Frame p95, 0.14.1 → 0.15.0 | Frame worst | Server tick p95 | Server tick worst |
| --- | --- | --- | --- | --- |
| Ordinary fight (Ember x3, Frost x2, a grip) | 3.71 → 1.87 ms | 20.6 → 11.7 ms | 5.36 → 3.12 ms | 14.2 → 14.7 ms |
| One full-charge Zenith | 7.10 → 3.08 ms | 23.3 → 13.4 ms | 4.11 → 2.51 ms | 9.0 → 5.8 ms |
| Five ultimates at once, then Rewind | 7.77 → 3.93 ms | 72.3 → 61.6 ms | 3.74 → 2.72 ms | 6.5 → 6.2 ms |

The scenes do different work now (Ember no longer craters; Black Sun, Singularity and Starfall no longer melt, crack or
raise a fireball), so these compare the same scenes, not the same work. Peak terrain jobs, block displays and blocks
flying home are in `course-report.txt`. Packet counts were not measured.

## Not shown here

- **A dedicated server** was not started: that needs the Minecraft EULA accepted, which was not done on your behalf.
  The headless GameTest server ran all 88 tests with no client code loaded.
- **Audio** was never heard: the runs are muted. The twelve new sounds were checked by level (ffmpeg) and every sound
  request is logged per leg.
- **Not captured:** each power from first person, from a fixed third observer, over water and in a dark cave; a third
  multiplayer player; a player coming into a front's range after it started (the server handles it; not exercised);
  a front across dimensions; remapped keys; a small window (only GUI scale 2 was shot).
- **Grayscale:** at the witness camera, Starfall and Zenith are the least distinct pair (both bowls): Starfall shows a
  pit with a broken crown and cracks, Zenith terraces with fire. Their skies differ far more (a falling rock against a
  falling sun).
- Large shaderpacks (Complementary, BSL) were not tried.
