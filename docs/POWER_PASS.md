# The Power Identity Pass (0.15.0)

Branch `power-identity-pass`, from `master` at `e068762` (0.14.1+1.21.1). Stack unchanged: Minecraft 1.21.1, NeoForge
21.1.219, Java 21 (Temurin 21.0.7), Gradle 9.2.1 wrapper, GeckoLib and Veil as before.

The aim: one second of an impact or its aftermath names the power, with bloom off and the HUD hidden. Shapes are
world geometry (`WorldMarks`), so they hold with the post pipeline off; the post pipeline only adds light.

## Baseline (0.14.1, recorded before any change)

- GameTests 71/71 (0.14.1 release run).
- Witness stations and perf scenes run on the 0.14.1 jar: `build/baseline-0141/` (frames, `course-report.txt`).
  - Every station rebuilt after Rewind except grass and dirt (2-13 cells each): vanilla grass spreading onto exposed
    dirt and dying under fallen chunks was never logged. Found by the witness wall; fixed in this pass.
  - Rift, Black Sun, Detonation, Starfall and Zenith all left the same round bowl; Rift also radial fissures; every
    full-charge fireball became a mushroom and melted its crater.
- Perf (hidden 1920x1080 window, RTX 5070 Ti): frames avg/p95 ms fight 2.15/3.71, Zenith x2.5 2.59/7.10, five
  ultimates + Rewind 4.41/7.77 (worst 72); server tick p95 5.36 / 4.11 / 3.74 ms.

## Coverage checklist (actual state)

| Power | Execution path | Footprint | Cast tell | Impact | Aftermath | Sound | Low-effects form | State |
|---|---|---|---|---|---|---|---|---|
| Telekinesis | `PowerManager.grip/release/tickThrown` | grip target; contact fan at the real collision face | | | | | | todo |
| Ember | `ServerSpell.ember` | bolt; bounded burst; fan scorch by surface | | | | | | todo |
| Frost | `ServerSpell.frost` | `ImpactShapes.Cone` 38 deg | | | | | | todo |
| Crimson Rift | `ServerSpell.rift`, `PowerTerrain.seam` | `ImpactShapes.Seam` (oblique plane) | registration marks; misprint at limit break | hairline of daylight, dust off both faces | long narrow fault, crimson scar | shears, then stone settling | seam/marks/scar as world geometry | slice done |
| Black Sun | `ServerSpell.blackSun` | elevated pull; `ImpactShapes.Annulus` | | | | | | todo |
| Detonation | `ServerSpell.detonation` | bowl + outward pressure (no fissures) | three seals lock in turn | white core column, mushroom | bowl | three locks, crack, long roll at the front | seal rings, column, collars as geometry | slice done |
| Singularity | `ServerSpell.singularity` | inward pull; local snapback | | | | | | todo |
| Tempest | `ServerSpell.tempest` | moving funnel | | | | | | todo |
| Rewind | `ServerSpell.rewind`, `PowerTerrain.Restore` | 1,024-block log | | | | | | todo |
| Stasis | `ServerSpell.stasis` | 20-block sphere | | | | | | todo |
| Horizon Cleave | `ServerSpell.cleave` | `ImpactShapes.Wafer` | | | | | | todo |
| Starfall | `ServerSpell.starfall` | pit + seeded crown (`ImpactShapes.crown`) | | | | | | todo |
| Zenith | `ServerSpell.zenith` | breadth; terraces | | | | | | todo |

## Balance changes (before -> after)

| Power | Before | After | Why |
|---|---|---|---|
| Crimson Rift | sphere r16 slash 9-18; crater 14 + wave 60 (up to 10 dmg) + 10 fissures | plane slab 1.4 thick x 26 long x 13 tall: slash (9-18) x sqrt(charge), shut 6; no wave, no bowl | a planar cut must not hurt off-plane targets; the charge now scales the slash instead of the wave |
| Detonation | bowl + wave + 10 fissures | bowl + wave | cracks belong to Starfall |

## Integrity fixes found on the way

- Grass spreading onto dirt a crater laid bare, and dying under a fallen chunk, is now logged (`PowerGroundMixin`).
- Beside a block Rewind is flying home, grass holds still until it lands.
- A landed chunk the same blast later destroys no longer abandons its source (the source is put back).
- A charge dropped by a cancel costs cooldown in proportion to its progress (security review).
