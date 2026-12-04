# Proof: Super Human Era 0.10.0, powers

Everything here comes from automated runs of the packaged `axthers_heros-0.10.0+1.21.1.jar`, loaded from the game's `mods` folder in a hidden window that never takes focus. The same JAR is in `releases/`.

## Results

- **Full course** (`testing/flight-course`, every flight leg plus every power): **COURSE_RESULT PASS, 155 of 155**. That is 122 flight checks (including the 0.9.1 freestyle legs) and 33 power checks. The power checks are in `power-checks.txt`.
- **GameTests:** **all 67 required tests passed**. That is 61 for flight and 6 for powers:
  - Detonation leaves terrain untouched by default and never hurts its caster.
  - Cooldowns block a recast but not another power.
  - Stasis holds a falling zombie in mid-air, then lets it fall.
  - Singularity pulls loose items in.
  - Telekinesis grips a zombie, lifts it where the caster looks, and throws it.
  - With destruction switched on, Rewind restores every block Detonation broke.
- **Two players** (`testing/multiplayer`, direct connection): host and guest PASS. This checks flight only; powers were not tested with two players.

## What the course checks for powers

- **The wheel:**
  - Pointing on it and letting go chooses that power.
  - A quick tap steps to the next one.
- **Telekinesis:** holding the cast key grips the pig in front and holds it up; letting go throws it.
- **Every power:**
  - its look starts on the client;
  - it describes at least its set pieces to the shader at once.
- **Across all of them:**
  - the powers pipeline was attached;
  - up to 6 set pieces were drawn in one frame;
  - up to 90 chunks of ground flew at once;
  - the shader never failed.
- **Destruction on, then Rewind:** Detonation blasted a real crater (about 230 blocks logged), and Rewind put back every one (0 left).

## Screenshots

`screenshots/` has every frame. Each `sheet-*.jpg` puts one power's frames side by side:

| Sheet | Shows |
| --- | --- |
| `sheet-00` | the power wheel open |
| `sheet-01`, `sheet-02` | telekinesis holding a pig up, and throwing it |
| `sheet-04` | Ember in flight |
| `sheet-05` | Frost |
| `sheet-06` | Crimson Rift: the red and black domain, the rune circle, the cut, the cage and the shattered ground |
| `sheet-07` | Black Sun |
| `sheet-08` | Detonation: three circles, the pillar of light, the blast and its fireball |
| `sheet-09` | Singularity |
| `sheet-10` | Tempest, the tornado |
| `sheet-11` | Rewind |
| `sheet-12` | Stasis |
| `sheet-13` | Horizon Cleave: the clock circle, then the blade sweeping out |
| `sheet-14` | Starfall: the beam, the eclipse, the boulder gathering and heating, the impact |
| `sheet-15` | Zenith: the sun growing, descending and striking |
| `sheet-40` to `sheet-42` | destruction on: the real crater, Rewind restoring it, and the ground restored |

## Not shown here

- **Audio:** never listened to. The runs are muted; each power uses vanilla sound events only.
- **Iris:** the powers were not run under a shaderpack.
- **Two players:** powers were not run in the two-player test or on a dedicated server.
- **Frame times:** across the power legs, averages were 1.0 to 1.3 ms and 99th percentiles under 2.8 ms. The worst single frame was 7.7 ms. They were measured in a hidden window on an RTX 5070 Ti, so read them as relative costs only.
- **Shutdown hang:** a test client hung once while saving on quit, after its results were written, as in earlier releases.
