# Adaptation Wheel 4.52.18

Minecraft Java 1.20.1, Forge, protocol 38, Adapt Boost 1.8.6. Local builds only.

## Motion and sound

The stage cue is byte-identical to the full recording in the optional 4.52.17 sound pack. SHA-256 is 6446aab456113a30f1dbd965321516f1e603cb00ae457e78521ab6f857982163. The decoded recording lasts 3.005 s with a silent tail. The new stage interval is 60 game ticks. Movement winds back 5 degrees, advances in time with the teeth, reaches 48.5 degrees at 1.55 s, recoils to 43.8 degrees at 1.75 s and settles at 45 degrees by 3.0 s. Other looks share the stage yaw while retaining their own effects. Existence spin and adaptation progression are unchanged.

## Checks

- All four clean offline builds and core tests passed. Tests include millisecond sampling of yaw, continuity, preview timing, remote state, simultaneous turns, strike, recoil and handoff to continuous spin. Both online variants passed loopback transport tests.
- All four JARs were checked for variant, training data, embedded library, packaged sound hash, language files and delivery SHA-256.
- Forge 47.4.0 passed 316/316 required GameTests. The archive retry test deliberately blocks its destination.
- The trained-online JAR ran in isolated Forge 47.4.16 clients with and without OptiFine I6 pre6. A local probe advanced one stage and later two simultaneous stages up to five ticks before completion in a test world. Normal handlers performed the completions. Three sounds, three 45-degree steps, and the final angle of 135 degrees were verified on both runs. QA used the standard gold look. Authentication and cape requests were blocked during the offline run. OptiFine logged the previously observed startup OpenGL 1282 texture warning. Both clients completed.
- The full Forge video is 1920x1080 at 60 fps, with game audio and no retiming. The short clip is the first 4.3 seconds of that capture. The decoded MP4 audio matches the packaged sound at 0.879, 4.639 and 7.619 seconds (waveform correlation above 0.98 for each). The gap between the last two recorded starts measured 2.98 seconds. Against the 1.55-second sound landmark, the logged peak angles were 12, 21 and 24 ms later in that recording. The OptiFine run measured 21, 30 and 41 ms. These are tick timestamps relative to the captured audio, not display latency measurements.
- Multiplayer, low TPS, alternative looks and in-menu preview were not separately exercised in game.

## SHA-256

```text
66489d366698c78419e58989cb3ec5d50f05f58ceef7f6f18e8cef6a46ef959e  adaptation-wheel-1.20.1-4.52.18-trained-online.jar
afcb97a8af320a6fca98e0ff3a4c7397cc480de7b3d22b7393918873b6db84e3  adaptation-wheel-1.20.1-4.52.18-trained.jar
4fb4fbb84e15315cb75f07a82b6ad5ca22b74a36d2593add86273b43d7ba8dfa  adaptation-wheel-1.20.1-4.52.18-untrained-online.jar
8869612e50d9f12b71ab71a308d73f7d7f5896642e85328aed066623bf5df8ef  adaptation-wheel-1.20.1-4.52.18-untrained.jar
```
