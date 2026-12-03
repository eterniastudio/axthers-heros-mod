# Axther's Heros Mod

Hero flight from Arcana for Minecraft **1.21.1**, NeoForge **21.1.219**, and Java **21**.

## Fly

| Control | Action |
| --- | --- |
| **H** | Take off. Press again to release the power and slow-fall in Survival. |
| **W / A / S / D** and mouse | Follow your aim or bank sideways. Hold **S** to move opposite your aim. Look down to climb backwards. |
| **Space / Sneak** | Rise or descend. Aim down while moving forward for a faster landing. |
| **Sprint + W** | Hold through three sonic booms as you approach sustained top speed. |
| **G** | Switch between **Steady**, which follows your aim and settles into a hover, and **Fluent**, which carries momentum through turns and dives. Release **W** in Fluent to look around. Hold **A/D** to carve along your current course, or **Space/Sneak** to bend it vertically. |
| **B** | Fire a sonic boom in the direction you face and jump to **96 blocks/s** at default settings. Momentum holds even after you release forward. Press **S** to brake, or land to end the boost. Recharges in 2.5 seconds. |
| **R** / **back + R** | Front flip / backflip. Keep steering with the mouse through the full rotation. |
| **left + R** / **right + R** | Barrel roll in that direction. First person follows the rotation. The chase camera eases through a shallower bank. |

**Afterimage** keeps the swept-arm silhouette through acceleration, coasting and high-speed flight. The inside knee tucks into a carve. Coming out of a dive opens the arms to catch the air, and skimming one to three blocks above exposed water lowers one arm toward the wake. These poses follow your movement in both handling modes.

Powered flight fits through a one-block opening. Line up with the gap and fly level. Sneak to deliberately descend and land. Keep pitching the mouse past vertical to fly inverted, or complete the loop to return upright. First person follows the mouse directly. The chase camera eases into a turn and pulls farther back under boost.

At default Hero settings the booms cross at roughly **28, 33 and 38 blocks per second**. They leave one, two and three pressure rings, reaching radii of **4.2, 8.5 and 13 blocks**. A manual boost sends out four waves, reaching **18 blocks**. Drop below a band and accelerate again to trigger it on the next pass.

Press **F5** to see the flight rig and wake. First person shows wind sweeping in from the edges during a surge. On touchdown, the impact samples nearby surfaces and sends temporary block displays out in rings. Each client has a 72-display budget. The displays clear in at most 28 ticks and leave terrain intact.

Survival flight costs hunger. At three food icons or fewer, you can still fly at cruise speed and finish an active boost. Logging out or respawning clears the power. The flight keys are rebindable in Controls.

## Install

Install the mod JAR and GeckoLib on both client and server. Install Veil on each client. The packaged version was tested with the following releases.

- [GeckoLib 4.9.6 for NeoForge 1.21.1](https://modrinth.com/mod/geckolib/version/k7D9pAsm)
- [Veil 4.5.2 for NeoForge 1.21.1](https://modrinth.com/mod/veil/version/IpGnlNgK)

Veil drives the sonic rings, flight trails, first-person wind and landing pulse. Iris shaderpacks may also require Iris Veil Compat. [Veil developer wiki](https://github.com/FoundryMC/Veil/wiki)

## Build and run

Use the included Gradle wrapper with Java 21. Run `gradlew.bat runClient` to play, `gradlew.bat build` to produce the JAR in `build/libs`, or `gradlew.bat runGameTestServer` to run the flight regression suite. The development client uses `run-1.21.1` for worlds and settings.

Open `art/flight/hero_flight.bbmodel` in Blockbench to edit the player rig and its 58 animations.
