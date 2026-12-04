# Proof: Super Human Era 0.12.0, powers

Everything here comes from automated runs of the packaged `axthers_heros-0.12.0+1.21.1.jar`, loaded from the game's `mods` folder in a hidden window that never takes focus. The same JAR is in `releases/`.

## What changed in 0.12.0

- **View bobbing no longer moves the effects.**
  - **The cause:** Veil puts the walking bob into its view matrix, which moves its camera origin a few centimetres off the eye. 0.11's shaders aimed every view ray through a point a tenth of a block in front of that origin, so each step swung every ray. While walking, the ray through the middle of the screen swung up to **694 px** off the true one (measured in the `power-bob-walk` leg).
  - **The fix:** the shaders now use the matrices the world was actually drawn with (`HeroCamera`), and aim their rays at the far plane.
  - `sheet-bob-walk.jpg` shows the Stasis circle holding still on the ground through a walk.
- **Nuke-scale hits.** Ember, Black Sun and Singularity end in a fireball; Detonation, Starfall and Zenith in a mushroom cloud. Each is raymarched in the shader and has:
  - a white-hot flash, then billows that roll as they climb;
  - a fiery underside, then sunlit smoke;
  - a stem and a skirt of dust.

  The blast lights the land around it, with shadows. God rays, a lens streak and real bloom come from an HDR pipeline (`power_post` → `power_bright` → blur chain → `power_final`). The nukes get eight impact frames, one of them a negative, then an overexposed flash.
- **A shock wave you can outrun the sound of.** Every big hit sends a wave out at 60 blocks a second, on the server and on screen together.
  - It throws and hurts what it passes, tears down trees and buildings, burns the ground black and sets it alight.
  - Far off, the flash comes first; the boom, the shake and a gust of grit arrive with the wave.
  - Smoke rises from the burning ground and ash falls.

  | Power | Crater radius | Wave reach | Flattened within |
  | --- | --- | --- | --- |
  | Zenith | 42 | 176 | 100 |
  | Starfall | 28 | 128 | 66 |
  | Detonation | 20 | 96 | 48 |
- **The server never stalls.** Craters, waves, fissures and Rewind run as jobs on a shared 16 ms budget each tick. The log holds up to 600,000 changes.
  - Rewind puts back everything within 192 blocks, however much broke.
  - It first takes every landed chunk home, so a chunk that fell into another torn spot can't block that spot's restore.
  - Fire is only set where nothing flammable is near, so spreading fire cannot burn what Rewind could not restore.

## Results

- **Full course** (every flight leg, every power, the bob walk, and destruction with Rewind): **COURSE_RESULT PASS**. Details are in `power-checks.txt`.
  - The destruction leg builds a little village (eight trees and a hut, 624 blocks) and detonates among them:
    - the wave flattened most of it;
    - Detonation logged about 5,100 changed blocks;
    - Rewind left none of them, and rebuilt all 624 village blocks.
  - No "Can't keep up" server warnings in the run.
- **GameTests:** all 68 required tests passed on 0.12.0, including both Rewind tests and the duplication test.

## Frame times

Averages across the power legs were 0.9 to 2.3 ms, with 99th percentiles under 7.6 ms. The worst single frames were 30 ms, as Detonation landed among the village in the destruction leg, and 19 ms as Zenith landed (hundreds of chunks and particles spawn at once). These were measured in a hidden window on an RTX 5070 Ti, so read them as relative costs. A mushroom cloud filling the screen costs about 1 ms more on average on this card.

## Not shown here

- **Audio:** never listened to. Only vanilla sound events are used, and far-off booms are timed to the wave.
- **Iris:** the powers were not run under a shaderpack.
- **Multiplayer and dedicated servers:** the powers were not run with two players or on a dedicated server. The flung chunks are server entities (at most 600), so on a busy server they cost bandwidth.
- **Server tick time:** not measured directly. The jobs are budgeted, and only the absence of lag warnings was checked.
