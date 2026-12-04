# Proof: Super Human Era 0.13.0, powers

Everything here comes from automated runs of the packaged `axthers_heros-0.13.0+1.21.1.jar`, loaded from the game's `mods` folder in a hidden window that never takes focus. The same JAR is in `releases/`.

## What changed in 0.13.0: limit break

- **Overcharge.** Hold the cast key on a blast power (Ember, Crimson Rift, Black Sun, Detonation, Singularity, Starfall, Zenith) to gather it, and let go to cast it. A tap casts it as before.
  - The server times the hold itself; the client only says when the key went down and up.
  - A full charge takes 3.5 seconds and makes the blast **2.5 times bigger** by default: fireball or mushroom cloud, crater, shock wave and damage.
  - `overcharge` in the server config sets the most a full charge gives, from 1 to 4. Sizes are capped (crater 72, wave 400, flattened ground 200), so the biggest still fits the log (now 1.2 million changes) and Rewind's reach (now 224 blocks).
- **The gathering** (`sheet-50-overcharge.jpg`):
  - a raymarched flaming aura with lightning over it;
  - circles under the hero's feet, and rocks torn up and hanging round them (real blocks on the server too);
  - the world drained dark with depth outlines in the power's colour, under a storm sky;
  - from inside (first person), the aura burns in round the edges of the screen;
  - at full charge, a pillar of light and a heartbeat, and the meter reads LIMIT BREAK.
- **Letting go:** the rocks are thrown out in a ring of force, the lens kicks open, and an impact frame plays. `sheet-51-overcharge.jpg` shows the ×2.5 Detonation: ink frames, then a fireball that becomes a mushroom cloud filling the sky.
- **Fixes found on the way:**
  - In one run, fire spreading from the blast burnt a single village leaf that Rewind could not restore. Fixed in 0.13.1 (below).
  - The Singularity and overcharge GameTests cancel their spells before ending, so a late implosion can no longer land on the next test.

## 0.13.1: Rewind restores fire damage

- Fire a power sets is no longer held back from fuel. Instead, while a fire block on a logged spot ticks, everything it burns away, catches alight or spreads into is logged first (a mixin on vanilla `FireBlock`), so the log follows the fire as far as it spreads and Rewind puts it all back. TNT the fire primes is left out, so it is never doubled.
- Rewind's restore reads the log again when it finishes, and restores anything fire took while it worked.
- **Checked:**
  - GameTest `rewind_restores_what_power_fire_burnt`: power fire in a wooden box, ticked until it burns into it; every burnt plank is back and no fire is left. GameTests 70 of 70, three runs.
  - Course legs `power-destruction-and-rewind` and `power-overcharge`, run twice: 186 fires were burning in the village before Rewind and none after; the village was rebuilt 624 of 624, and the ×2.5 Detonation's 10,251 changes were all put back.

## Results

- **Full course** (every flight leg, every power, the bob walk, destruction with Rewind, and the new `power-overcharge` leg): **COURSE_RESULT PASS**. Details are in `power-checks.txt`.
  - **Overcharge leg:** a full hold cast Detonation ×2.5. The blast broke 10,618 blocks, and Rewind put back every one of them.
  - **Destruction leg:** Rewind rebuilt the village 624 of 624. The two legs were also run twice on their own, and passed both times.
  - No "Can't keep up" server warnings in the run.
- **GameTests:** all 69 passed (four runs). The new one, `overcharge_grows_the_blast`, checks:
  - a tap casts a plain blast;
  - a hold gathers, and a full charge casts at the server's multiplier;
  - the size caps hold, and Rewind reaches the biggest flattened ring;
  - an overcharged Black Sun becomes a mushroom cloud.

## Frame times

Averages across the power legs were 0.9 to 2.3 ms. The overcharge leg averaged 2.2 ms, with a 99th percentile of 5.6 ms and a worst frame of 30 ms as the ×2.5 Detonation landed. These were measured in a hidden window on an RTX 5070 Ti, so read them as relative costs.

## Not shown here

- **Audio:** never listened to. Only vanilla sound events are used.
- **Iris:** the powers were not run under a shaderpack.
- **Multiplayer and dedicated servers:** neither the powers nor overcharge were run with two players or on a dedicated server.
- **Server tick time:** not measured directly. The jobs are budgeted, and only the absence of lag warnings was checked. A ×4 Zenith (the config's maximum) was not run in the course; its sizes are only checked against the caps in a GameTest.
