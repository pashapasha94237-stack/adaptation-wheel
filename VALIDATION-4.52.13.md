# Adaptation Wheel 4.52.13

Local test of Trained + Online for Minecraft Java 1.20.1. Network protocol 38 requires matching clients and servers.

## Build and tests

- The offline Gradle build, core tests, and NeuralTransportTest passed. The transport test used a loopback service.
- Forge 47.4.0 GameTest server passed all 316 required tests. The server test run excludes the embedded library. The production JAR contains the verified Adapt Boost 1.8.5 library.
- The blade test checks 20 incoming paths across five heights, two offsets and both arms. Five head angles for each pose check the third-person model transform. Other tests cover near misses, intervening hits, embedded arrows, manual aim, projectile ownership and pickup.
- Actual arrow ticks test gravity, drag and moving targets. Guidance tests check duration, strength, loss of target, walls and PvP rules.
- Sonic tests cover frontal absorption, base damage at stages II through V, a six-tick windup, manual aim, durability, exclusions and piercing without repeat damage.

## Client

Forge 47.4.16 ran the same JAR with and without OptiFine I6 pre6. SHA-256 `9863eaef8a6211f6ee97d54cda00cd7832118046c206362681f1f8613b3161f7`.

The test arena gives the player stage IV and automates use and aim. Mobs keep their AI and have zero movement speed. The skeleton fires its own arrows. The probe observes the original entity IDs through launch, contact, ownership transfer and damage. Minecraft renders the projectiles normally.

| Profile | Arrows touching blade | Returned to skeleton | Aimed at husk | Warden HP | Player HP |
| --- | ---: | ---: | ---: | ---: | ---: |
| Forge | 5/5 | 3 | 2 | 500 to 480 | 20/20 |
| Forge with OptiFine | 5/5 | 3 | 2 | 500 to 480 | 20/20 |

The recorded Forge run used arrows 13, 15, 17, 21 and 23. The two manually directed arrows hit the husk. All six successful parries cost 12 durability in total. The 20-second MP4 uses real-time footage, labelled slow motion and one replay. Audio is the game mix captured with OpenAL Soft.

The isolated environment blocked authentication key and cape requests. OptiFine logged OpenGL 1282 during loading, before the arena. The same startup message was previously documented without the mod in VALIDATION-4.52.5.md. No remote multiplayer, shader packs or simultaneous crossfire were tested in these client runs.
