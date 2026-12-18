# Adaptation Wheel 4.52.14

Minecraft 1.20.1, Java 17, protocol 38. The four local builds include Adapt Boost 1.8.6. No publication.

## Build and regression coverage

- Gradle 8.8 ran with `--offline`. The Adapt Boost build and core checks passed. All four wheel builds passed their core checks. Both online variants passed NeuralTransportTest against a loopback service.
- 316/316 required Forge 47.4.0 GameTests passed in a separate invocation, without the embedded library. The final invocation skipped downloadAssets. The log checks in OutsideGameTestLevelCheck intentionally emit error lines.
- CombatKnowledgeTest repeats the same input sequence eight times. The recorded history contains the events already observed. The test checks duplicate suppression, separate actors, phase changes, expiry, timing, protection results and reload.
- CombatKnowledgeNbtGameTests loads an old combat card with a predicted slime hit and an older CombatTransitions tag alongside damaged rows. Rewriting the save removes those obsolete fields. Other combat data and unrelated tags survive a compressed NBT round trip.
- The packaging checks verified the version, training data, advisor flag, exact nested library bytes and SHA-256 of all four copies. The packaged English and Russian strings and class files were checked for old notices and prediction keys.

## Client checks

The production trained-online JAR was checked by its loaded SHA-256 on Forge 47.4.16 in isolated game directories on a private desktop. The probe kept the game window active and used a 30 FPS cap. It checked the J catalogue, the detail screen, the settings button, the local turn start and the optimization bridge. F8 opened performance settings. F9 and F10 left the inactive profile alone and showed no unlock hint.

### Standard Forge

All progress came from measured frames. Times are approximate wall-clock seconds since setup in this run.

| Stage | Seconds | J entry, details, settings | Turn started | Boost active |
| --- | ---: | --- | --- | --- |
| 0 | 11.08 | Hidden | No | No |
| I | 15.71 | Hidden | No | No |
| II | 40.87 | Hidden | No | No |
| III | 81.05 | Hidden | No | No |
| IV | 136.36 | Visible | Yes | Yes |

The saved client config had completedStages = 4 on exit. Existing progress and the original config keys remain supported. A person inspecting the TOML or the JAR can still see the internal identifiers.

### OptiFine I6 pre6

The first 11 seconds used real frame samples at 30 FPS. The in-game smoke test then used synthetic measurement windows to verify the thresholds, silent intermediate stages, one turn on completion, menu access and the release and resumption of the optimization profile. This was an accelerated test. The OptiFine startup log contains OpenGL 1282 for a texture object, also seen in the 4.52.13 test. The test completed. Both runs blocked authentication network access, and OptiFine could not fetch the test account's cape.

Only the trained-online JAR ran in the graphical clients. The obsolete attack forecast was checked via core tests, save migration and packaged code inspection. No separate live slime encounter or multiplayer test was run.

## SHA-256

```text
80119160f319e30b44915ce80b4233cfbc5c42fc0d1c2aeabaca709055702424  adaptation-wheel-1.20.1-4.52.14-trained-online.jar
370a087773c42b668568fbd7d7878cb0c4c9823b5b85d0fbbfc7f1fd119c55a5  adaptation-wheel-1.20.1-4.52.14-trained.jar
819d3f5dbc44e198122d8a2e16ab971618f1548d1ba97cf4d745fce8db529f19  adaptation-wheel-1.20.1-4.52.14-untrained-online.jar
a541a3945bd98de77784f322ccf08ce75190355efaf82ba5ecd0af6bed6defb7  adaptation-wheel-1.20.1-4.52.14-untrained.jar
```
