# Adaptation Wheel 4.52.10

Minecraft 1.20.1, Java 17 and Forge. The client and server use WheelNetwork protocol 37. The existing `environment:unseen_foes` row keeps its saved progress when it becomes Reading Tracks.

## Mechanics

- Mining Luck adds one ore material at 15%, 30% and 60% on stages I-III. Stage IV always adds at least one, or two on a 25% roll. The hook runs on actual block drop generation. It uses the original Fortune yield and preserves Silk Touch. Ore placed or moved by a piston is recorded after installation. Older placed ore has no provenance record.
- Fishing Luck replaces a confirmed junk-table result with fish at 25%, 60%, 100% and 100%. At stage IV, each fifth completed open-water catch adds a separate treasure-table roll. The per-player counter is visible in the wheel menu. The progression and reward hooks run after Forge has accepted the catch.
- Reading Tracks uses private server cues and client-side line of sight. Warm marks indicate recent attacks, and cyan geometry shows footsteps and silhouettes. The separate PvP option defaults to off and requires server PvP. Ordinary walking can trigger a player silhouette on stage IV. Crouching players outside three blocks can conceal stationary movement and slow walking.

## Checks

- Built all four variants with the offline Gradle cache. Core tests passed in each build. Both Online variants passed the local transport checks. Embedded Adapt Boost and the SHA-256 values were checked.
- The final Forge GameTest server passed all 304 required tests.
- The final Trained + Online build ran in an integrated Forge 47.4.16 client with and without OptiFine I6 pre6. Native Fortune III breaking started the adaptation. Stage IV exceeded the normal Fortune maximum, placed ore stayed on the standard roll, and Silk Touch returned the ore block.
- The fishing fixture used the native rod retrieval path with the bite and open-water state set for a repeatable scenario. A canceled catch gave neither drops nor progress. Seventy stage III draws in ordinary water produced fish only. The fifth accepted open-water catch gave a separate treasure item.
- An actual incoming hit from an invisible mob started Reading Tracks. On stage II the client received and rendered footprints while leaving the body hidden. On stage IV it rendered a stationary mob silhouette. A solid wall stopped the cues. The server PvP switch was checked with a second player entity, without connecting a second client.
- The standalone 3D mockup was inspected in Chrome and passed its stage, target type, scrubber and wall interaction checks.
