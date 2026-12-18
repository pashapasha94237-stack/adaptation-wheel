# Adaptation Wheel 4.52.8

Minecraft 1.20.1, Java 17 and Forge 47.4.0+. The Create integration uses the optional damage registry. The selected release files still work on a profile without Create.

| Native Create damage type | Adaptation |
|---|---|
| `crush` | Crushing wheels |
| `mechanical_drill`, `mechanical_saw` | Shared protection from saws and drills |
| `mechanical_roller` | Moving mechanical rollers |
| `run_over` | Train collisions |
| `potato_cannon` | Potato Cannon impact |
| `fan_fire`, `fan_lava` | Existing heat protection |
| `cuckoo_surprise` | Existing blast protection |

Stored saw, fan, clock and legacy generic potato projectile rows migrate to the corresponding keys. When old progress shares a key, the highest stage wins. At an equal stage, the further active progress wins.

## Verification

- Four offline Gradle builds passed `build` and `coreTest`. Both Online variants passed the optional advisor transport tests against a local test endpoint.
- Forge GameTest server passed all 304 required tests with the existing isolated fixtures.
- Real client on Forge 47.4.16 passed in separate worlds with Create 6.0.8, Create 0.5.1.f, Create 6.0.8 with OptiFine HD U I6 pre6, and without Create. The client cases used the final Trained + Online JAR.
- In the integrated server, an actual powered drill started cutting adaptation and an actual powered saw inflicted zero damage after it reached stage IV. A real potato projectile hit the player and created one Potato Cannon row. Unpowered machinery and an impact rejected during the hurt cooldown did not add progress.
- Direct damage from all nine of Create's native sources was checked via the registered source factories. A 5 HP impact was reduced to 3 HP at stage II and 0 HP at stage IV. Vanilla fire, lava and explosions shared their respective stages. Ordinary wall collisions remained independent of train collisions.
- Confirmed migration of existing rows, in-game localization and an empty unencountered Create catalogue when Create is absent.
- Scope of the checks covers native damage and the listed scenarios. Airflow and other non-damage effects rely on Create's own mechanics. Train routes, complete factories, shaders and Create add-ons were outside these scenarios.
- The packaged Adapt Boost 1.8.5 was checked byte-for-byte in every JAR. All four SHA-256 values match the files in the local distribution.
