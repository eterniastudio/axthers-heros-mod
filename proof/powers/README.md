# Proof: Super Human Era 0.11.x, powers

Everything here comes from automated runs of the packaged `axthers_heros-0.11.0+1.21.1.jar`, loaded from the game's `mods` folder in a hidden window that never takes focus. The same JAR is in `releases/`.

## What changed in 0.11.0

- **Destruction is on by default**, and much bigger:
  - Craters open outward over a few ticks. The bowl is 22 blocks across for Zenith, 15 for Starfall, 12 for Detonation and 9 for Crimson Rift.
  - Fissures crack out across the ground, fire scorches a wide ring, and Starfall and Zenith leave magma rims.
  - Flung chunks trail smoke and come down as real blocks where they land.
  - Tempest rips up the ground it crosses, Black Sun and Singularity swallow it, Frost freezes water and lays snow, and a thrown body punches a hole.
  - Every change is logged. Rewind first stops anything still flying, then puts everything back within 64 blocks.
  - Claims, spawn protection and block entities are always respected.
- **Anime impact frames on every big hit:**
  - about a quarter second of flat ink frames: black on white, white on black, the power's colour, then white and black again;
  - manga speed lines from the hit;
  - a hit-stop freeze and a lens slam with radial blur and split colour;
  - shock rings through the air and over the ground, and a dust wave;
  - the speed lines then fade over the real picture.

  The frames and the freeze can each be switched off on the client.
- **Security review fixes:**
  - Rewind's restores now ask the placement event, and putting out fire asks the break event, as any block a power changes does.
  - **0.11.1** closes two duplication exploits:
    - A landed chunk is linked to the spot it was torn from. Rewind restores that spot only while the chunk still lies where it fell, and removes the chunk as it does. Mining landed chunks and rewinding therefore never makes blocks from nothing.
    - Blocks a power placed (ice, snow, magma) are undone only while still there.
    - Frost no longer turns lava to obsidian.
    - New GameTest: `powers/rewind_never_duplicates_a_landed_block`.

## Results

- **Full course** (every flight leg plus every power): **COURSE_RESULT PASS, 155 of 155**. The power checks are in `power-checks.txt`.
  - Destruction on, then Rewind: Detonation logged 1,289 changed blocks, and Rewind restored all of them (0 left).
  - No "Can't keep up" server warnings during the run, including Zenith's 22-block crater.
- **GameTests:** **all 68 required tests passed** on 0.11.1 (twice in a row). Tests that reach far (Stasis, Singularity, destruction) run in their own batches so they cannot touch their neighbours.
- **Two players** (direct connection): host and guest PASS. This checks flight only.

## Screenshots

`screenshots/` holds every frame, and each `sheet-*.jpg` is one power's frames side by side. The impact frames are the shots one to three ticks after each hit:

| Sheet | Impact frames in shots |
| --- | --- |
| `sheet-06` (Crimson Rift) | `041`, `042` |
| `sheet-08` (Detonation) | `035` to `037` |
| `sheet-09` (Singularity) | `101` |
| `sheet-14` (Starfall) | `125` to `127` |
| `sheet-15` (Zenith) | `170` to `173` |

## Frame times

Across the power legs, averages were 1.0 to 1.6 ms and 99th percentiles under 3.8 ms. The worst single frames were 15.5 ms (Zenith's impact) and 14.2 ms (Crimson Rift's). These were measured in a hidden window on an RTX 5070 Ti, so read them as relative costs only.

## Not shown here

- **Audio:** never listened to (vanilla sound events only).
- **Iris:** the powers were not run under a shaderpack.
- **Multiplayer and dedicated servers:** the powers were not run in the two-player test or on a dedicated server. Hundreds of flying chunks are server entities, so on a busy multiplayer server they cost bandwidth.
- **Server tick time:** not measured directly. Only the absence of lag warnings was checked.
