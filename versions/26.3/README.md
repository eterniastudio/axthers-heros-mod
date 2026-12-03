# Axther's Heros Mod

Hero flight for Minecraft **26.3** and NeoForge **26.3.0.118**, ported from Arcana's camera-steered flight controller.

## Install

Place the JAR from `build/libs` and [GeckoLib 5.5.7 for NeoForge 26.3](https://modrinth.com/mod/geckolib/version/2s1O42FX) in your Minecraft instance's `mods` folder. Install both on the client and on a dedicated server.

## Fly

| Control | Action |
| --- | --- |
| **H** | Activate hero flight and take off. Press again to release it. In Survival an airborne release gives you a slow fall to the ground. |
| **W / A / S / D** and mouse | Look and fly forward, move sideways, or brake. In Steady, release forward to coast into a hover. |
| **Space / Sneak** | Rise or sink. While the power is active, double-tap jump to toggle flying. |
| **Sprint** while flying forward | Build speed toward a surge. |
| **G** | Switch between Steady and Sway. Sway carries momentum through turns and dives. |

Flight is available immediately in Survival. Flying costs hunger exhaustion, with a higher rate during a surge. At three food icons or fewer, you can still fly at cruise speed. Logging out or respawning clears the active power. Rebind H and G in Minecraft's Controls menu.

## Build and run

Use Java 25 and the included Gradle wrapper. On Windows run `gradlew.bat build` to build the mod, `gradlew.bat runClient` to play in development, or `gradlew.bat runGameTestServer` to run the flight regression tests.
