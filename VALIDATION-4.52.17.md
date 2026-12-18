# Adaptation Wheel 4.52.17

Minecraft Java 1.20.1, Forge, protocol 38, Adapt Boost 1.8.6. Local builds only.

## Audio

The stage sound uses the original user-provided Mahoraga wheel recording. A short crossfade skips 1.009 s of the middle of the roll. There is no pitch shift, retiming or added percussion. The metallic strike starts near 0.53 s and the ring fades out at 1.92 s. Adjacent steps keep the 18-tick cadence. The recording was converted to 44.1 kHz mono with a sub-bass filter and gain adjustment. The bundled OGG measures -15.74 LUFS and -2.79 dBTP. Four overlaid copies at 0.9-second intervals peaked at -1.80 dBTP in the offline mix test.

The optional local resource pack uses the complete 3.005 s recording with gain adjustment and mono encoding. The heavy strike then occurs after the visual turn and recordings overlap if several stages finish together.

## Checks

- All four clean offline builds and core tests passed. Both online variants passed the loopback transport test. Verified all output hashes, variant markers, training data, embedded Boost and language files. The OGG in all four JARs has SHA-256 b6dbb32fcea5275e757141e7de8324506bee1432e9c679b0dd7a6a98759a1fdf.
- Forge 47.4.0 passed 316/316 required GameTests in a separate server invocation without the embedded library.
- Three isolated Forge 47.4.16 client runs used the trained-online JAR. A local probe advanced one stage and then a pair to five ticks before completion. Normal gameplay handlers produced the turns and sounds. Each run recorded three playback events.
- The captured OpenAL mix was compared against the decoded audio at all three starts. Correlation with the combined waveform was 0.996 on Forge, 0.993 with OptiFine I6 pre6 and 0.973 on Forge with the full-length resource pack. The full-length variant overlaps audibly on consecutive turns. The 1080p60 video uses the Forge client and its own audio. The three sounds begin at 0.86, 3.40 and 4.26 s in the video.
- The isolated clients blocked authentication and cape requests. The OptiFine log showed the same startup OpenGL 1282 texture error as in the previous test. No playback errors occurred. Other looks, multiplayer and low TPS were not tested.

## SHA-256

```text
069ba3b2c354a83eee06d6641ae11769d8febf8b4150536bfaa9d3d7b5df936a  adaptation-wheel-1.20.1-4.52.17-trained-online.jar
f43b4b304f26d59031f3ede88efebd27d064b8580c324fa138d931b51beaaa19  adaptation-wheel-1.20.1-4.52.17-trained.jar
c88dae920fd74d33d97b6cbab6ae46f5b719943d4a264b0fe2cc83958210e45d  adaptation-wheel-1.20.1-4.52.17-untrained-online.jar
e83bf966f5e630d0df7ea2d33196683be8fbda8a21421a0bb32ea29ec03fab30  adaptation-wheel-1.20.1-4.52.17-untrained.jar
```
