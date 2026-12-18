# Adaptation Wheel 4.52.9

Minecraft 1.20.1, Java 17 and Forge. The previous Create damage integrations are included. The two movement additions use only Create's own airflow and crushing controller.

## What changed

- An air current that changes the motion of a player wearing an active wheel starts the airflow adaptation. Continuous contact does not add bonus hits. The standard four stages remove 20%, 40%, 70% and 100% of that fan tick's change in velocity. The fan still affects other entities and loose items normally.
- At stage IV of the Crushing Wheels adaptation, the Sneak key releases the captured player. Hold the key until clear of the chamber. Releasing the key restores the regular capture rules. The adaptation uses the player's assigned Sneak key.

## Verification

- Core tests passed during all four release builds. The two online variants also passed the advisor transport tests using a local endpoint. An initial candidate run failed the existing local model installer readiness check. The retry and the four release builds passed that check.
- 304 of 304 required Forge GameTests passed.
- The final Trained + Online JAR was checked in separate integrated Forge 47.4.16 worlds. Profiles used Create 0.5.1.f, Create 6.0.8, Create 6.0.8 with OptiFine I6 pre6, and a control profile without Create.
- A placed and powered Create fan was tested in both directions. Each stage changed velocity by the expected amount. A stopped fan and a player without the wheel did not start the adaptation. Repeat airflow did not accelerate the stage. Disabling the adaptation restored full airflow, and a nearby dropped item still moved.
- Two powered Create wheels generated a real crushing controller. The controller held the player at stage III, with the adaptation disabled, and at stage IV before crouching. Crouching released an existing capture and let the player leave the chamber. The client crouch binding sent the actual input to the integrated server, which released the player and let gravity carry them out of the chamber.
- All four packaged JARs passed the variant, version and embedded Adapt Boost checks. The SHA-256 values were checked again after copying them to the shared distribution directory.
