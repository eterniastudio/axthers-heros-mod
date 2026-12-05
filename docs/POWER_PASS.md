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

## Implementation matrix (what shipped)

| Power | Footprint (server) | Cast tell | Impact | Aftermath | Sound | Post-free form |
|---|---|---|---|---|---|---|
| Telekinesis | grip target; thrown body meets the real face (`Strike`, velocity kept from before the collision) | four brackets pinch shut, two broken tension lines bending with lag; `cast_grip` | lines snap straight; contours trail the throw; a flat dust fan on the face it met (wall, floor, body streaks, water wake) | none (no crater) | `tk_tension`, `tk_snap`, then the struck block's own sounds | all geometry |
| Ember | bolt; bounded burst (unchanged); contact frame from the server | sparks creep to the knuckles while charging (no circle, rocks or dark world); `cast_flick` | core flare, 3-5 petals peel off the surface, dark heart; Cinder Bloom: two ranks | floor: fan of scorch (real, plus a decal); wall: flames up the face; water: steam only; air: burst, no ground | blaze shot, firecharge, fire crackle; hiss on water | petals and scorch as geometry |
| Frost | `ImpactShapes.Cone` 38 deg; budgeted freeze job | breath front ring and the cone's edges; `cast_sweep` | rime races over the surfaces really inside (trunk, then needles) | facets on the bodies the server says were caught; needles falling; no snow, nothing permanent but ice on still water | crackle racing with the front, no boom | all geometry |
| Crimson Rift | `ImpactShapes.Seam`: one oblique slab 1.4 thick | registration marks at the plane's ends; misprint copies sliding into register at full charge; `cast_cut` | hairline of daylight; dust off both faces in opposite directions | long narrow fault; the seam opens black and shuts like a book; crimson scar | shears snapping shut, stone settling along the cut | all geometry |
| Black Sun | elevated pull (vertical lift); outward front; `ImpactShapes.Annulus` ring strike | crimson rim on the horizon, shadow ribbons standing up, the corona turning edge-on; Totality arcs | the rim falls as a dark ring, a band of light sweeps out with the front | shallow ring scar, quiet middle; no fireball, no lava | `black_sun_choir` losing its high notes | all geometry |
| Detonation | bowl + outward pressure (no fissures) | three seals lock in turn | white core column, mushroom cloud (the only one); Cathedral collars | bowl | three distinct locks, a crack, the long roll at the front | seal rings, column, collars |
| Singularity | inward pull with tightening orbits (outward motion damped), local snapback; flutes | compact eye near the aim; filaments sliding in; `cast_draw` | one bright point in an emptied space | inward flutes to a pinched middle; a clean ripple; Event Knot loops | `singularity_whistle` cut off, `singularity_click` | filaments, point, flutes |
| Tempest | moving funnel (unchanged), release on real trajectories | | gravel off the leading toe, leaves up the wall, spray over water | a ragged track along the real path; the spiral unthreads bottom up | grit and wind heard turning round the base | track and spiral |
| Rewind | 1,024-block log; real progress, done, nothing-to-undo beats | a clock hand turning back (`cast_turn`) | blocks fly home; far work answers with pinpricks; a cut closes from across the plane | the clock closes on the server's word that the last block landed | `rewind_hand`, block arrival sounds, one `rewind_tick` at the real end | clock and pinpricks |
| Stasis | 20-block sphere; holds counted across casts, restored once; notches from real hits | a faceted boundary running out to 20 | flecks hang still, held projectiles get echoes | notches go dark together, the pane comes apart in triangles | `stasis_escapement` stopping, `stasis_restart` | all geometry |
| Horizon Cleave | `ImpactShapes.Wafer` (unchanged test); terrain is a shared-budget job | an edge-on glint at chest height; `cast_level` | a thin wafer running out; cross-sections where it meets solid blocks | a line of same-height cuts; tops slide off after the front | `cleave_wire`, landings heard where they fall | all geometry |
| Starfall | pit + seeded crown of ejecta + buckling cracks; no mushroom, no melt, no fire | ground gathered into the rock | only the leading face burns; the dark mass stays a moment; Crownfall streaks | broken crown outline; late landings heard one by one | `starfall_howl`, a blunt blow, late impacts | geometry |
| Zenith | terraced molten bowl, widest wave with fire; no cracks | the sun's prominences; an amber band on the land; `cast_raise` | a broad solar disk, a wall of light rolling out with the front | arches of plasma collapsing; Last Dawn petals at the horizon | `zenith_chord`, a sharp contact, the roll on arrival | geometry |

## Balance changes (before -> after)

| Power | Before | After | Why |
|---|---|---|---|
| Telekinesis | throw impact: crater r 2+0.9 v, wave 14 (3 dmg) | no crater, no wave; the thrown body and what it hits are hurt as before | a throw, not a blast |
| Ember | burst r 4.5 sqrt(k); plus crater 5.5 and wave 32 (up to 8 dmg) | burst unchanged; no crater, no wave; charging no longer shoves nearby mobs | fast tap stays fast; Ember is not an ultimate |
| Frost | snow layers laid in the cone | no snow; fire in the cone goes out | no new permanent decorative blocks |
| Crimson Rift | sphere r16 slash 9-18; crater 14 + wave 60 (up to 10 dmg) + 10 fissures | plane slab 1.4 thick x 26 long x 13 tall: slash (9-18) x sqrt(charge), shut 6; no wave, no bowl | a planar cut must not hurt off-plane targets; the charge now scales the slash instead of the wave |
| Black Sun | crater 14 + wave 72 + fissures, scorch 20 with fire | wave 72 kept; ring strike 8 x sqrt(charge) six ticks later; no crater, fissures, scorch or fire | the outward release and the ring are its shape |
| Detonation | bowl + wave + 10 fissures | bowl + wave | cracks belong to Starfall |
| Singularity | implode 14; crater 10 + wave 48 (up to 10 dmg) | implode 14 x sqrt(charge), local snapback up to 1.8; no crater, no wave | the release is local; distinguished from Black Sun's outward one |
| Starfall | bowl, molten floor, mushroom, scorch 50 with fire, ignite 8 s | bowl, crown, cracks; no melt, no scorch, no fire, no ignite | mass, not fire |
| Zenith | bowl + 16 fissures | terraced bowl, no fissures | breadth; cracks are Starfall's |
| Cancelled charge | (new path) | costs max(25%, charge) of the cooldown | security review |

## Integrity fixes found on the way

- Grass spreading onto dirt a crater laid bare, and dying under a fallen chunk, is now logged (`PowerGroundMixin`).
- Beside a block Rewind is flying home, grass holds still until it lands.
- A landed chunk the same blast later destroys no longer abandons its source (the source is put back).
- A charge dropped by a cancel costs cooldown in proportion to its progress (security review).
- Frost puts out fire only where the break event allows (claims), like Rewind's douse (security review).
- The wheel's mouse hook now uses up the motion it holds back, so closing the wheel no longer jerks the camera.
