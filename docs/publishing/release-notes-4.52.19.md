# Adaptation Wheel 4.52.19

Minecraft Java 1.20.1 · Forge 47.4.x · Java 17 · Client and server

**Changes since [4.52.4](https://github.com/pashapasha94237-stack/adaptation-wheel/releases/tag/v4.52.4).** This release brings together 4.52.5 through 4.52.19. Fire a World Slash and switch straight back to Parry, return a Warden's sonic boom, escape Create's crushing wheels and track invisible attackers.

[Русский список изменений по версиям](https://github.com/pashapasha94237-stack/adaptation-wheel/blob/v4.52.19/CHANGELOG.md#45219) · [Verification report](https://github.com/pashapasha94237-stack/adaptation-wheel/blob/v4.52.19/VALIDATION-4.52.19.md)

## Choose one JAR

**[Trained + Online (Main)](https://github.com/pashapasha94237-stack/adaptation-wheel/releases/download/v4.52.19/adaptation-wheel-1.20.1-4.52.19-trained-online.jar)** is the recommended build. It works without a model, account or external service. The advisor is off by default.

| File ending | Starting knowledge | Optional advisor gateway |
| --- | --- | --- |
| `-trained-online.jar` | 506 prepared hints | Available |
| `-trained.jar` | 506 prepared hints | Unavailable |
| `-untrained-online.jar` | Built-in rules and gameplay learning | Available |
| `-untrained.jar` | Built-in rules and gameplay learning | Unavailable |

All four editions learn during play and include Adapt Boost 1.8.7. Back up your world, remove the old wheel JAR and install just one variant. **Update clients and servers together.** The network protocol changed from 32 to 38. Create and OptiFine are optional.

## Sword of Extermination

* **World Slash.** The cut uses the direction you were looking when you released the button. Hit detection is more accurate at the edges. A fast, high-contrast cut and short-lived marks on surfaces and targets replace the line of smoke. Block cutting stays off by default.
* **Switch straight back to Parry.** The 45-second cooldown now applies only to World Slash and is shared across all swords held by the same player. Use Shift + right-click to change modes during the cooldown.
* **Blade contact.** The hand guides the sword into the incoming projectile's path. The server checks the blade and its edges. On contact, the same arrow pauses for two ticks and flies back.
* **Better returns.** Stage II accounts for arrow drop and drag. Stage III leads moving targets. Stages IV and V briefly correct the return path. Hold Left Alt while guarding to direct the return with your crosshair.
* **Warden sonic boom.** Wear an active wheel, face the Warden and guard in Parry mode. Stage I against the Warden blocks frontal damage and knockback for two durability. Stage II sends a counterwave back. Stage V can hit multiple enemies.
* Fixed parrying arrows stuck in blocks, targeting on reflected shulker bullets and Warden Echo damage when the first target heals. The shared arrow defense is now **Arrows and projectiles** and covers supported mutant skeleton arrows.

## Create machinery

* Added defenses for crushing wheels, rollers, trains and potato cannons. Drills and saws share a track. The wheel carries existing progress into the shared tracks and shows the machinery names and hints in J.
* Encased fans start adaptation when they actually change your movement. Resistance to push and pull grows through 20%, 40%, 70% and 100% by default.
* At stage IV against crushing wheels, crouch and move toward the exit to escape the grip.
* Hot fan currents use heat protection. Cuckoo clock explosions use blast protection.

## Mining, fishing and invisible enemies

* **Mining Luck.** Mine natural ore with Fortune. The chance of an extra material rises from 15% to 30% to 60%. Stage IV guarantees one extra material and gives a 25% chance of two. Placed ore and ore moved by pistons are excluded.
* **Fishing Luck.** Junk turns into fish 25% of the time at stage I, 60% at II and always from III. At IV every fifth open-water catch also brings an extra treasure.
* **Reading Tracks.** Previous progress against invisible enemies carries over. Learn to locate a hit, follow tracks and see the detected mob or player with its normal model, skin, pose and movement. Only the wearer sees the cues. Walls block sight. Player tracking requires the world's PvP setting.

## Wheel motion, sound and menus

* The golden wheel winds back, accelerates with the ratchet clicks, strikes the stop at 1.55 seconds and settles 45 degrees forward after recoil. The complete three-second cue is synchronized with the turn. Preview it in the appearance menu.
* When several stages finish together, the turns play 60 ticks apart. Healing and rewards apply immediately. Continuous rotation at stage V keeps its previous speed.
* A hidden ability now takes one minute of qualifying active play. Progress carries across sessions. Its name and timing details stay hidden until stage IV.
* Removed next-attack predictions and cleared stale forecasts from saved data. The analyzer shows observed events and actual protection results.
* Fixed the J menu's server protection values, active row counts, rapid key presses, English plurals and status messages. The world border hint now gives the minimum diameter.

## Learning, saves and networking

* Precise, confirmed observations take priority over guesses. The analyzer separates attack phases, ties effects and defenses to the correct event and no longer treats ownerless evoker fangs as potion damage. Reverting a manual category restores the original stage duration.
* Fixed duplicate observations from one potion, rejected effect refreshes, drinking Harming potions, resuming boss adaptation after a blocked arrow and hits received while changing another adaptation.
* The learning archive separates worlds with different definitions, recovers valid entries around a damaged row and retries writes after temporary failures. Long histories use NBT lists. Fixed world restudy, conflicting records during a merge and stale player data after reset.
* The server keeps active progress in memory and writes it when player data is saved. Owners receive changed entries. Observers receive wheel appearance and animation updates.
* Old pocket contents wait for a free inventory slot, even across deaths. Fixed returning a wheel from the crafting grid, reserving original slots for recovered items and spending an unrelated anchor charge when respawning at a remembered bed.
* Fixed AFK detection during slow camera turns, cobweb momentum, furnace acceleration, light through slabs, the start of insomnia and Riptide movement with a trident.

## Experimental analysis and privacy

* **Manual setup replaces program and model downloads.** Open J > Learning > Model for the Windows x64 setup guide. Install compatible Qwen weights and the official llama.cpp b12855 Vulkan runtime separately if you want to use them. The wheel checks file hashes and supports both `runtime` and `runtime-b12855`.
* **Enable the experiment again after updating.** The managed model requires fresh consent and runs in a Windows AppContainer. Turning it off stops the managed process. Startup and timeout handling have been improved. CPU review still works on its own.
* Online editions use an optional separate gateway on 127.0.0.1 port 9877. Configure provider credentials on that gateway. The game no longer reads provider keys or custom provider addresses. The gateway receives category, confidence, risk band and evidence flags. It may forward those to a provider whose pricing and privacy policy apply.
* An optional local service on port 9876 can receive a projectile type and proposed category. Both independent services run outside the managed sandbox. The built-in analyzer keeps working if they are unavailable.
* Optional computer-state events for LAN and remote servers require opt-in. The server receives event names for battery, memory, log errors, repeated notifications and configuration edits. Actual measurements, messages and file contents stay out of those signals. The repeat filter keeps hashes. Guests cannot see prior world details.
* Updated Adapt Boost from 1.8.5 to 1.8.7, refreshed its hints and removed developer probes from both packaged components.

## Verification and source

All four editions passed core tests. Both online editions passed the transport tests. The Forge GameTest server passed **321 of 321 required tests**. The main JAR was checked in Minecraft with and without OptiFine. The in-game Qwen3.5 9B Vulkan check used Forge without OptiFine. The OptiFine control also logged OpenGL 1282 without the wheel installed. A live external provider and a full multiplayer modpack were outside this test run.

The attached `-sources.zip` includes the wheel sources, tests, build scripts and the corresponding [Adapt Boost 1.8.7 source archive](https://github.com/pashapasha94237-stack/adaptation-wheel/blob/v4.52.19/embedded-src/adapt-boost-1.20.1-forge-1.8.7-sources.zip), including its third-party notices and ModernFix sources. The supplied sound recording is separate from the MIT license for the code. `SHA256SUMS.txt` covers the four JARs and the source ZIP.

[Full comparison from v4.52.4 to v4.52.19](https://github.com/pashapasha94237-stack/adaptation-wheel/compare/v4.52.4...v4.52.19)
