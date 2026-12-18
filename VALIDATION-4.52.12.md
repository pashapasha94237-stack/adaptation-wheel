# Adaptation Wheel 4.52.12

Minecraft 1.20.1 on Forge. Reading Tracks now reveals the target through the standard living-entity renderer, with normal materials, skins, poses and lighting. The renderer makes this decision for the wheel wearer while the private cue is active and the target is in range and in line of sight. The entity invisibility flag is preserved. The network protocol remains 37.

## Verification

- The final Trained + Online build was checked in Forge 47.4.16 with and without OptiFine I6 pre6. A zombie and spider were revealed from real in-world server cues. Stage II footsteps and wall occlusion passed.
- A client-side player fixture checked that the renderer draws the complete default player skin while the entity still has invisibility. An active cue produced no reveal with player tracking disabled. The enabled PvP case was also checked at the server policy layer with a second player entity. This used one connected client.
- The final screenshot uses Night Vision to make the normal colors easier to see. It shows the player, zombie and spider together.
- The updated 3D mockup was inspected in Chrome and passed its stage, target type, scrubber and wall control checks.
- All 304 required Forge GameTests passed. All four variants passed the offline Gradle builds and core tests. The two Online variants passed the local transport tests. The embedded Adapt Boost and the exported SHA-256 values were checked.
