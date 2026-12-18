# Adaptation Wheel 4.52.15

Minecraft 1.20.1, Java 17, protocol 38, Adapt Boost 1.8.6. Local builds only.

## Timing

Five eligible seconds qualify, followed by 5, 10, 15 and 25 seconds of stage work. The fourth stage now completes at 60 eligible seconds instead of 135. The threshold remains 1 through 59 FPS. Ineligible frames, healthy frame rates and menu time do not grant work. There is no change to other adaptation schedules.

The settings and J menu stay hidden for this ability until completion. The post-unlock text takes its four durations from the timer. Existing saves retain their completed stages and elapsed work up to the new threshold. Work at the threshold completes the stage on the next eligible sample.

## Verification

- All four variants passed offline Gradle builds, core tests, FPS state checks and sampler checks. Both online variants passed the loopback transport test.
- With simulated 30 FPS frame timestamps there was no unlock at 59 seconds and one at 60 seconds. Separate tests exercised 1, 59 and 60 FPS, menus, invalid gaps, old work above each shortened threshold and completed saves.
- Forge 47.4.0 passed 316/316 required GameTests in a separate server run without the embedded library.
- The advisor and training markers, the exact embedded Boost bytes, the absence of the removed notices and the SHA-256 values of the four copied JARs were checked.

## Live client

The trained-online JAR ran on Forge 47.4.16 in two isolated worlds with the game window active on a private desktop and the frame cap set to 30. Both checks used real rendered frames for all four stages. The times below are wall-clock seconds from probe setup, including initial equipment synchronization, menu checks and frame sampling.

| Profile | I | II | III | IV |
| --- | ---: | ---: | ---: | ---: |
| Forge | 10.61 | 20.65 | 35.75 | 61.04 |
| Forge with OptiFine I6 pre6 | 10.79 | 20.95 | 36.65 | 60.91 |

The client checks observed the J catalogue, detail view, settings button, wheel turn start and Boost activation. All stayed hidden or inactive until IV. F8 opened performance settings. F9 and F10 left the inactive profile alone. The post-unlock Russian help displayed the new durations, and both client configurations saved stage IV.

Only trained-online ran in the graphical clients. Old saves were tested through the timer tests. The isolated clients blocked authentication requests and OptiFine's cape request. OptiFine also logged the previously observed OpenGL 1282 texture error at startup. Both clients completed the tests and exited normally.

## SHA-256

```text
adbddf2664709bbdf0b925ad1398bd4ab6ef787f74896aacd336a1f9caeb38c6  adaptation-wheel-1.20.1-4.52.15-trained-online.jar
9f6d01b2c6f1512994937e747ceae92d7e3349854d5002d8ec8c9e95927b8697  adaptation-wheel-1.20.1-4.52.15-trained.jar
de9d823e96714d86a6ce50ad8d2986f95ba14db24584473c89c27436492c5413  adaptation-wheel-1.20.1-4.52.15-untrained-online.jar
383e2fa47b78e0ea67288e2edd2026bb0986fccea25e0c787ef50e4562ac6647  adaptation-wheel-1.20.1-4.52.15-untrained.jar
```
