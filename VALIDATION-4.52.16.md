# Adaptation Wheel 4.52.16

Minecraft 1.20.1, Java 17, protocol 38, Adapt Boost 1.8.6. Local builds only.

## Wheel sound

The original wheel recording was resampled in short segments and mixed with new ratchet and metal resonance layers. The 44.1 kHz mono Vorbis cue runs for 0.89 seconds. Its main strike begins at the classic overshoot (0.53 s), followed by a softer catch at 0.70 s. The next step starts at 18 game ticks. The packaged OGG has SHA-256 `2c58d80a388a2566593e63e409c3240c7e67b8910313580dc005cd5fbdf18669`.

## Checks

- All four offline Gradle builds passed. Core tests cover the overshoot, rebound, repeated calls, simultaneous and staggered turns, idle restart and the classic preview queue. Both online variants ran the loopback transport test.
- Forge 47.4.0 passed 316/316 required GameTests in a separate server run without the embedded library.
- Verified training data, advisor flag, nested library, cadence class, new OGG bytes and the SHA-256 of every delivered JAR.
- The trained-online JAR ran in isolated worlds on Forge 47.4.16 with and without OptiFine I6 pre6. A local probe set one stage and then two simultaneous stages to five ticks before completion. The normal gameplay handlers completed them. Both runs reported three sound events and three turns. No synthetic sound was added to the video.

| Client | Single start | Pair starts | Interval in pair |
| --- | ---: | ---: | ---: |
| Forge | 0.863 s | 2.944 s, 3.844 s | 0.901 s |
| Forge with OptiFine | 0.909 s | 2.953 s, 3.855 s | 0.902 s |

The 1920×1080 60 fps preview uses the Forge client camera and the client's OpenAL mix. Matching the recorded audio against the OGG found all three strokes at 0.882, 2.942 and 3.862 seconds. The recording uses normal game speed and a fixed test camera.

Only trained-online ran in graphical clients. The menu playback queue was tested in code. Network latency, low server TPS and other skins were not separately tested. The isolated clients blocked authentication and cape requests. The OptiFine run logged the same startup OpenGL 1282 texture error seen previously. Both clients completed normally.

## SHA-256

```text
35bb2bee056feef67a09f159525154ad4151ec850c931d0fafb2d29b00f775fa  adaptation-wheel-1.20.1-4.52.16-trained-online.jar
9366649ddde0903ca56bb6385c47b75050944b52a4149f43b6db8e7591525f66  adaptation-wheel-1.20.1-4.52.16-trained.jar
5a58eda453296a9844fa947ad358870ff86c0d9be2dc0f10e41abc3787b907ca  adaptation-wheel-1.20.1-4.52.16-untrained-online.jar
6afa02d4b219fac00bd89be8cab82d8e51b6115b74200dfe55fe147b3cb3edbc  adaptation-wheel-1.20.1-4.52.16-untrained.jar
```
