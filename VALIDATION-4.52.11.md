# Adaptation Wheel 4.52.11

Minecraft 1.20.1 on Forge. Reading Tracks now draws a translucent teal pass of the posed entity model. The same renderer supplies its limb animation, facing, and scale. The pass uses the base model and keeps armor, glowing eyes, and other vanilla layers in their normal rendering. It still checks the private cue, distance, line of sight, and the world PvP setting. The network protocol is 37.

## Verification

- The final Trained + Online build rendered an invisible zombie and spider in Forge 47.4.16 with and without OptiFine I6 pre6. Both screenshots showed the model shape, including raised zombie arms and the spider legs. Stage II footsteps and wall occlusion passed in both clients.
- All 304 required Forge GameTests passed. All four variants passed the offline Gradle build and core tests. The two Online variants passed the local transport tests. The packaged Adapt Boost and the exported SHA-256 values were checked.
- The interactive 3D mockup was inspected in Chrome. Stage, target, time and wall controls passed their smoke checks.
- The game checks exercise the standard living-entity renderer. Independently implemented third-party renderers and shader packs were outside the client checks.
