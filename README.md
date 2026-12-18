# Adaptation Wheel

<img src="docs/publishing/curseforge-logo.png" alt="Adaptation Wheel" width="112">

[Download 4.52.19](https://github.com/pashapasha94237-stack/adaptation-wheel/releases/tag/v4.52.19) · [Changes since 4.52.4](docs/publishing/release-notes-4.52.19.md) · [Adapt Boost 1.8.7 source](embedded-src/adapt-boost-1.20.1-forge-1.8.7-sources.zip)

**4.52.19** keeps the three-second wheel turn, adds a manual setup guide for local analysis and protects items left in legacy wheel storage. The main build is **Trained + Online Advisor**.

**Wear the wheel. Learn from every hit.** Wear a craftable golden wheel to build resistance to the damage and hazards you survive. Unlock boss immunity and wield the Sword of Extermination.

**Environment:** Client and server · **Minecraft Java 1.20.1** · **Forge 47.4.0+** · **Java 17**. For multiplayer, install the same mod version on the server and every client.

[CurseForge project](https://www.curseforge.com/minecraft/mc-mods/adaptation-wheel) · [One Adaptation Turn (4K 60 FPS)](#one-adaptation-turn) · [Adaptation to Existence - Wheel Rotation (4K 60 FPS)](https://youtu.be/4GS9t3USQzI) · [Gojo - Infinite Void (4K 60 FPS)](https://youtu.be/B14F_-cPGTg) · [Sukuna - Malevolent Shrine (4K 60 FPS)](https://youtu.be/LTwNyA2Tq_Q) · [Nine wheel looks](#wheel-looks-from-curseforge)

## One adaptation turn

https://github.com/user-attachments/assets/a8a0cc26-d5be-489f-8882-7dcad43a8fde


**A head-slot artifact for Minecraft 1.20.1 (Forge) that learns to protect you from whatever hurts you.**

[Русская версия](README.ru.md) · [Changelog (RU)](CHANGELOG.md) · [Releases](https://github.com/pashapasha94237-stack/adaptation-wheel/releases) · [Report a bug](https://github.com/pashapasha94237-stack/adaptation-wheel/issues)

![Minecraft 1.20.1](https://img.shields.io/badge/Minecraft-1.20.1-5b8c3a) ![Forge 47.4+](https://img.shields.io/badge/Forge-47.4.0%2B-1f6feb) ![Java 17](https://img.shields.io/badge/Java-17-b07219) ![Version 4.52.19](https://img.shields.io/badge/version-4.52.19-d4a017) ![License MIT](https://img.shields.io/badge/license-MIT-green)

![The adaptation menu (J): wheel summary, running adaptations, protection by category](docs/screenshots/menu-summary.jpg)

The wheel adapts to damage, mob species, harmful effects and conditions, including attacks from other mods. Four stages take it from **20% to 100% protection**. Repeat hits that deal damage speed the current stage up. Bosses get a fifth stage with full protection and a charged sword finisher. The built-in analyzer classifies attacks locally. The wheel also learns 39 non-combat adaptations, unlocks an embedded FPS optimizer, and comes with the Sword of Extermination and nine looks.

The wheel, the sword, and **Adapt Boost 1.8.7** ship in one JAR. Distant Horizons can be installed as a separate mod.

## Contents

- [Screenshots](#screenshots)
- [Features](#features)
- [Installation](#installation)
- [Configuration](#configuration)
- [Building from source](#building-from-source)
- [Tests and QA](#tests-and-qa)
- [Project layout](#project-layout)
- [Known limitations](#known-limitations)
- [Licence and credits](#licence-and-credits)

## Screenshots

| | |
| --- | --- |
| ![Details of one adaptation](docs/screenshots/menu-details.jpg) Details: protection now, stage track, what it gives, history, analyzer verdict | ![A boss after all five stages](docs/screenshots/menu-boss-existence.jpg) A boss after stage V: immunity and a one-hit kill |
| ![HUD](docs/screenshots/hud.jpg) HUD under the effect icons; a finished stage lights up | ![Learning screen](docs/screenshots/learning.jpg) Learning screen: three modes, world study, knowledge counters |
| ![Looks screen](docs/screenshots/looks-screen.jpg) Looks screen with a live preview on your character | ![Malevolent Shrine](docs/screenshots/look-malevolent-shrine.jpg) «Malevolent Shrine» look: blades flash around the wearer |
| ![Ouroboros](docs/screenshots/look-ouroboros.jpg) «Ouroboros» look | ![Infinite Void](docs/screenshots/look-infinite-void.png) «Infinite Void» look: black core, star dust |

## Features

### The wheel

- **Craft:** 8 gold ingots around a Nether Star (`/give @s adaptationwheel:wheel`). Right-click wears it in the head slot; the previous helmet goes to your hand. No durability, no armour points.
- **Adaptation starts with the first hit you survive.** Stages **I-IV** give **20 → 40 → 70 → 100 %** protection against that source. Stage time depends on the category (fire 8/20/32/44 s, physical and projectiles 20/50/80/110 s, magic and bosses 40/80/120/160 s, see the table below). The end of a stage: a sound, one 45° turn of the wheel, a full heal (can be turned off).
- **Repeat hits accelerate.** Each hit of the same source during a stage adds +30 % to the countdown speed (×1.30, ×1.60, ×1.90…). The menu and HUD show time in «seconds of adaptation at ×1» plus a gold speed chip; a hit flashes «+30% speed». **Element experience:** every mastered source of a category makes new sources of that category start 5 % faster, up to +35 %.
- **Shared protection.** Related sources share all four stages. Groups include lava and fire, drowning and suffocation, falling blocks, falls and elytra impacts, prickly plants, retaliatory thorns, arrows and supported crossbow bolts, and explosions including beds and respawn anchors in the wrong dimension. Stage IV covers every source in its group at the default settings.
- **Wither roses.** The rose trains protection against the Wither status effect. The Wither boss and its skulls have their own progress and gain no speed bonus from mastering the rose effect.
- **Stage V - Adaptation to Existence.** Available against mobs with **100 HP or more** (Warden, Ender Dragon, Wither, modded bosses). After stage IV the wheel spins continuously for 200 s by default. Stage V grants full protection and lets a fully charged melee strike with the Sword of Extermination finish that boss in one hit. Both options are configurable.
- **Pause rules.** Taking the wheel off, the global switch or a disabled entry pauses progress and protection. Death keeps the earned stages and resets the running stage.

| Category | I | II | III | IV |
| --- | --- | --- | --- | --- |
| Fire | 8 s | 20 s | 32 s | 44 s |
| Physical attacks, projectiles | 20 s | 50 s | 80 s | 110 s |
| Explosions, electricity | 25 s | 55 s | 85 s | 115 s |
| Light attacks | 32 s | 67 s | 102 s | 137 s |
| Magic and bosses | 40 s | 80 s | 120 s | 160 s |
| Negative effects, poison, suffocation | 12 s | 30 s | 48 s | 66 s |
| Hunger, cold, darkness, environment | 10 s | 25 s | 40 s | 55 s |

### Darkness, hunger, cold and effects

- **Negative effects** (every HARMFUL effect, modded ones included): a new application is shortened by 20/40/70 % per stage and blocked at 100 %.
- **Hunger:** rotten flesh, low food and starvation are one adaptation; at 100 % food and saturation stay at 20, so you can sprint and regenerate without eating.
- **Cold:** starts with freezing; at 100 % freezing damage is blocked.
- **Darkness:** learned in a dark cave. Stages give real light around you (5 → 10 → 15) and stage IV adds **infinite night vision** with its own toggle in the menu.

### Local analyzer and learning

- **14 categories** (fire, physical, projectile, explosion, magic, effect, hunger, cold, darkness, environment, light, electric, poison, suffocation), each with its own stage times.
- **Evidence order:** datapack tags `adaptationwheel:adaptation/<category>` → vanilla damage-type tags and known vanilla types → observed delivery and attributed elements → compatibility tables (428 damage types from a 616-mod corpus, 13 tags) → the type's own mod tags → attributed effects → name vocabulary → harmful effect → fallback. Every verdict carries a confidence value and a reason shown in the menu.
- **Three learning modes** (Ctrl+L): *Base only*; *Learns in combat* (remembers real hits, effects and how protection worked); *Combat + world study* (reads the damage types and effects of installed mods ahead of time, 8 definitions/s by default, never generates chunks and never grants stages). Memory lives in player NBT and in `adaptationwheel/learning/<trained|untrained>/<UUID>.json`.
- **Experimental deep analysis** is off by default. In **J > Learning**, turn it on for background review. CPU review works on its own. For optional Qwen on Windows x64, open **Model** and install the official llama.cpp b12855 Vulkan build and the matching GGUF manually. The mod checks hashes and asks before running llama-server in a Windows AppContainer. It uses a private socket, GPU and a separate workspace. It does not fetch programs, models or libraries. Untrusted programs are dangerous. Verify your source, expect extra GPU memory use and turn the feature off to stop it.
- **Online advisor** builds can send the classification, confidence, risk band and evidence flags to a user-managed loopback gateway on port 9877. The gateway can forward the request to your chosen provider. A separate local service on port 9876 can review the projectile type and proposed category. Both switches default to off. Configure providers and credentials outside Minecraft.
- **Multiplayer privacy.** Remote servers, including LAN hosts, receive optional battery, memory, log error, settings change and repeated notification triggers only if you allow it in Memory and privacy. Only event names are shared. Singleplayer works without this permission.
- **Learned patterns:** three agreeing known abilities can cautiously refine a new weak category; contradictions abstain; guesses never train themselves; stages and immunity never transfer.
- **Manual fix:** press **K** in the details to correct a category (or take the correction back). Only the name and the stage times of that row change; the analyzer keeps collecting data.
- **`/adaptation why <adaptation>`** explains category, confidence, reason, facts, danger pace, what a mob mainly hits with, and element experience.
- **Two builds:** `trained` ships 506 reviewed hints for modded mobs and attacks; `untrained` starts from the game's data alone.

### The J menu and HUD

- **J** opens the menu while the wheel is in your inventory, held in either hand, or equipped. You can rebind the key, use `/adaptation menu`, or Shift + right-click with the wheel in hand. The menu closes if you lose the last wheel.
- Opens on the **Wheel Summary**: a ring of marks, «What's next», counters (running / waiting for a hit / disabled), a tip, protection per category with weak spots, and a session journal.
- **Tabs «Mine» and «Catalogue»** with counts, search by name or id, a category filter, grouped rows (Learning / Waiting for a hit / Done / Disabled / Not met), per-row switches.
- **Details:** a «Now» card (protection, stage → target, bar, time and speed or the pause reason), «What it gives», analysis with the confidence bar, «Where the knowledge comes from», history, a folded settings block with the source id for Configured.
- **Keyboard:** arrows, Enter, Space, Home, Ctrl+F, type-to-search, Esc; K (category fix), Ctrl+L (learning), Ctrl+K (looks).
- **Layouts:** list and details side by side on wide GUIs, a compact header on short ones; unit-tested over every GUI size.
- **HUD** under the effect icons: running adaptations with stage, target protection, time and speed; a finished stage lights up; «N more» when space runs out.
- **Tooltips:** the wheel shows what it does, your counts and the bound key; the sword shows its multipliers and Shift details.

### Sword of Extermination

- Craft: quartz block, string, end rod, netherite ingot (pattern ` Q ` / `SQS` / `ENE`). 10 damage, **×2 to undead, ×4 to mobs you choose** (each can have its own multiplier in Configured). Worn on the forearm in first person.
- **Parry.** Wear the active wheel, reach stage I against the attacker, and hold right-click in parry mode. Face the attacker. Each successful parry costs two durability. The arm moves to meet a shot. An arrow must touch the actual blade before it can return.
- **Returning arrows.** Stage I aims at the shooter. Stage II compensates for drag and gravity, III leads moving targets, and IV and V briefly correct the returning arrow's course. Hold **Left Alt** while parrying to aim at the point under your crosshair instead. You can rebind the key in Controls.
- **Warden sonic boom.** Stage I against the Warden stops a frontal boom and its knockback. Stages II, III and IV send back a pulse with 5, 10 and 20 base damage. At active stage V it deals 40 and can hit several enemies in a line. Left Alt also directs the pulse.
- **Melee familiarity.** While wearing the wheel, the sword's damage against a mob scales with your progress against its species. The multipliers from stage 0 through IV are ×0.85, ×1.00, ×1.10, ×1.25, and ×1.40.
- **Warden Echo.** Defeat the Warden with the sword after stage V, select Echo in **J → Sword**, then press **R** to arm it. It sends 50% and 25% of the next charged strike's damage to up to two nearby enemies.
- **World Slash.** Stage V against any boss unlocks it. Use Shift + right-click to switch modes. Hold right-click to preview the horizontal 64 × 20 block plane, aim up or down to change its height, then release to fire. The slash deals up to **300 HP (150 hearts)** to eligible enemies through armour, resistance, absorption and walls. It pierces Jujutsu Craft's Infinity, costs 3 durability, and takes 45 seconds to recharge. During that time you can immediately switch to parrying, even with the same sword. Block cutting is off by default.

[Projectile Parry (4K 60 FPS)](https://youtu.be/vLXHUhtVYeE) · [World Slash (4K 60 FPS)](https://youtu.be/q-kOFotPIr4)

### Adapt Boost

**F8** opens the built-in performance settings. With the profile active, **F9** runs an A/B measurement and **F10** toggles the controller. The game opens its usual Video Settings screen, including OptiFine's controls when installed. Adapt Boost includes a FerriteCore-based memory port, direct glyph lookup, sign text culling, sampler-name and vertex-element caches, entity data lock elision, particle light sharing, primitive-array quad sorting, same-value XP orb merging, a frame cap while the window is unfocused, distant-mob culling and version-gated fixes for hotspots in Alex's Mobs, Twilight Forest, BrandonsCore and Mahou Tsukai. Every feature has a JVM opt-out (`-Dpashaboost.disable*`). The mixin plugin stands down next to mods that replace the same thing (Embeddium, Sodium-based mods, ModernFix, Clumps, FerriteCore, Lithium, Oculus…). Adapt Boost runs on the client.

### 39 non-combat adaptations

All in the «Environment» category, each with its own switch in the menu and in Configured; a refusal by the game (a bed, an anvil, a bow without arrows…) starts or speeds up the stage.

**Seven world mechanics**

| Adaptation | Starts when | Stage IV |
| --- | --- | --- |
| World border | you reach the border | walk up to 64 blocks past it (personal) |
| Notification noise | repeated safe notifications | exact repeats are grouped |
| Inventory pressure | 33 of 36 slots full | **unlimited stacks** in your own inventory (up to 1 000 000 000 per slot) |
| Memory pressure | 10 s of high heap load | render distance drops by 2 chunks at a time (not below 6) while memory is short and returns after 30 calm seconds; garbage collection is never forced |
| Low server TPS | 10 s of slow ticks | the wheel's own saves and packets are batched |

**Eight events outside the world:** log errors (identical errors are trimmed at stage IV, fatal ones never), renamed world, config editing (old → new values), system clock change (timers ignore it), crash memory (30 s of protection after rejoining a crashed world), idle/AFK (mobs lose you after a minute idle), inventory in combat (halved damage, then 20 s of safety after opening), network loss. **Near misses:** miss a mob by less than two blocks and, at stage IV, arrows, bolts and supported gun bullets are guided to a target within 64 blocks (native damage and collisions stay).

**23 everyday adaptations** (4.29): daytime sleep (sleep by day, fast-forward to evening, sneak-click for morning), sleeping near monsters, insomnia (phantoms later, then never), bed in a foreign dimension (no explosion, then a personal spawn point), sticky blocks (cobweb, powder snow, berries, soul sand, honey), waiting in a portal (down to one tick), mining in mid-air or under water, trampled farmland, waiting at the furnace (×1.25 … ×3 within 8 blocks), water in the Nether (3 s … forever), broken tool (warning, then restored to 25 %, 50 %, fully), «Too expensive!» (limit 50, 60, none), empty quiver (counts arrows, then shoots without arrows for durability), item cooldown (−15 … −50 %), enderman gaze, creeper-wrecked buildings (25 … 100 % of blocks survive), piglin gold, villager trading (demand surcharge gone, restock once a minute), surrounded (melee hits splash to mobs targeting you), murky water, sight through lava, unseen foes (invisible mobs outlined), laptop battery (FPS and render distance lowered while on battery, restored safely even after a crash).

**Two travel adaptations** (4.30): Torrent (riptide out of water, 75 % power on land) and Shattered Eye (distance to the stronghold, then an unbreakable Eye of Ender that returns to your hand).

Details of every one: [UTILITY-MECHANICS.md](UTILITY-MECHANICS.md) (RU).

### Wheel looks

Ctrl+K or the «Look» button: **Golden Wheel** (default), **Clockwork Gear**, **Ice Crown**, **Armillary Sphere** (every ring turns), **Event Horizon**, **Ouroboros**, **Storm Ring**, **Malevolent Shrine** (blades flash around you in waves and cut the scenery and nearby mobs; purely visual, can be switched off) and **Infinite Void** (its name and description are unreadable noise until a 20 s «adapt to the text» stage; an information stream rises over mobs within 10 blocks, star dust falls into the core). The screen shows a live preview on your own character. A look is purely visual, stored in the client config, and other players with the mod see it. Looks are box models in `src/main/resources/wheel_skins/*.json`, drawn through one rig; checked with 17 shader packs.

### Advancements, commands, integration

- **8 advancements** in their own tab: Adaptation Wheel, Wheel Above Your Head, First Turn, Won't Work Again (stage IV), Adaptation to Existence, The Wheel's Records (menu), Sword of Extermination, World Slash. Earlier progress is credited silently at login.
- **`/adaptation`:** `on`, `off`, `status`, `reset`, `list [page]`, `info <adaptation>`, `why <adaptation>`, `enable|disable <adaptation>` for yourself; operators also get `learn <players> <0-4> <adaptation>`, `forget`, `on|off|reset <players>`, `status <player>`, `list <player>`. Tab completion asks the server.
- Open **J → Settings** or **Mods → Adaptation Wheel → Config** for the built-in editor. The world owner and server operators can change world rules. Other players can view them and edit their own client settings. Configured remains optional.
- **Languages:** English and Russian (about 2,400 strings each).

### Mod compatibility

Any mod's damage types, mobs and effects are picked up through Forge events and registries. On top of that: Jujutsu Craft v51 (techniques, Infinity), Try 2 Survive (diseases), Ice and Fire, Advent of Ascension 3, Twilight Forest, First Aid (body-model health), Alex's Caves, Tough As Nails (thirst), SanityDim, Mekanism (radiation), NuclearCraft, Dragon Survival, Mana and Artifice, Blood Magic and Simply Swords (voluntary HP costs stay native), Supplementaries and Curios (quivers), Sophisticated Backpacks (anvil tab), MrCrayfish's Guns and Scorched Guns (guided bullets). An `AutonomousHealthGuard` covers mods that write health directly instead of dealing damage. Releases are checked in a real client with a 24-mod test pack and with the author's 87-mod pack (with OptiFine HD U I6_pre6); each `VALIDATION-<version>.md` says what was run for that version.

Datapack and mod authors can set an exact category for an opaque damage type without Java:

```json
// data/adaptationwheel/tags/damage_type/adaptation/light.json
{ "replace": false, "values": ["examplemod:opaque_attack"] }
```

Tag names: `fire`, `physical`, `magic`, `effect`, `hunger`, `cold`, `darkness`, `environment`, `projectile`, `explosion`, `light`, `electric`, `poison`, `suffocation`.

## Installation

**Requirements:** Minecraft Java **1.20.1**, **Forge 47.4.0 or newer**, **Java 17**.

1. Download **one** jar from [Releases](https://github.com/pashapasha94237-stack/adaptation-wheel/releases/latest):

   | File | What it is |
   | --- | --- |
   | `adaptation-wheel-1.20.1-4.52.19-trained-online.jar` | **Main download.** 506 prepared knowledge hints and an optional external API advisor, disabled until configured. |
   | `adaptation-wheel-1.20.1-4.52.19-trained.jar` | The same prepared knowledge, without the external advisor. |
   | `adaptation-wheel-1.20.1-4.52.19-untrained-online.jar` | Built-in rules and learning without the extra prepared base; optional external advisor. |
   | `adaptation-wheel-1.20.1-4.52.19-untrained.jar` | Built-in rules and learning without the extra prepared base or external advisor. |

2. Put it into `mods`. Remove any older wheel jar: every variant shares the mod ID `adaptationwheel`.
3. Do **not** install a second copy of Adapt Boost; it is inside. Configured is optional. Distant Horizons is not needed; it can be installed separately and runs on its own (once Adapt Boost is active, its optional lightmap optimisation for Distant Horizons applies too).
4. **Servers:** the same jar on the server and on every client; versions must match.
5. **OptiFine:** works with 1.20.1 HD U I6_pre6.
6. **Updating from 4.48.x:** saved «Landscape memory» progress is dropped when you join a world. Terrain that Distant Horizons already recorded (`DistantHorizons.sqlite` files) stays on disk; delete it by hand if you do not need it.

SHA-256 checksums of every release file are in the accompanying `SHA256SUMS.txt`. Validation details are in `VALIDATION-4.52.19.md`.

## Configuration

| File | What it holds |
| --- | --- |
| `saves/<world>/serverconfig/adaptationwheel-server.toml` | stage times per category and per mob, `sourceOverrides` rules, protection per stage, healing, existence stage, sword, analyzer |
| `…/adaptationwheel-utility-server.toml` | switches and numbers of the non-combat adaptations, aim settings |
| `…/adaptationwheel-learning-server.toml` | learning mode, definitions per second |
| `config/adaptationwheel-utility-client.toml` | memory threshold |
| `config/adaptationwheel-appearance-client.toml` | wheel look, Shrine cuts, Void effects |
| `config/pashaboost-client.toml`, `config/pashaboost-common.toml` | Adapt Boost (also the F8 screen) |
| `config/adaptationwheel-advisor-common.toml` | `-online` variants only: optional gateway and local service toggles, timeout and request budget |

Source-specific times: `sourceOverrides = ["mob:examplemod:creature=5,10,15,20,25"]` (five stage times in seconds, `0` inherits the category). On a server the administrator's settings apply to everyone.

## Building from source

Requires JDK 17; the Gradle wrapper is included (ForgeGradle 6, Forge 1.20.1-47.4.0).

```powershell
.\gradlew.bat --offline build                 # one jar in build/libs, unit tests included
.\gradlew.bat --offline build -PpretrainedKnowledge=false    # untrained variant
.\gradlew.bat --offline build -PneuralOnline=true            # online variant
```

The build embeds `embedded/adapt-boost-1.20.1-forge-1.8.7.jar` byte for byte. Its sources are in `embedded-src/`. Combine the two Gradle properties above to select one of the four variants. Forge shows the same version for all four JARs. The file suffix identifies which variant is installed.

GameTests run separately and without the embedded jars:

```powershell
Remove-Item build\resources\main\META-INF\jarjar\*.jar -ErrorAction SilentlyContinue
.\gradlew.bat --offline runGameTestServer
.\gradlew.bat --offline build        # a jar built in the same invocation as the GameTest server lacks the embedded mods
```

The author builds offline with a local JDK in `.tools/` and a Gradle cache in `.gradle-user-home` (`build-mod.ps1`); a normal online Gradle build works the same way.

## Tests and QA

- **Unit tests** of the pure core (`src/test`, task `coreTest`, part of `check`): state machine, analyzer rules, layouts over every GUI size, skin rig, summary raster, void text and more.
- **Forge GameTests** (`src/gametest`) cover server players, damage, effects, commands, advancements, utility adaptations, sword abilities, World Slash and network packets.
- **Real-client probe runs** (`compat-tests/`, a Forge test mod that scripts the client, takes screenshots and checks the synced state) with and without OptiFine and in multi-mod packs. The other mods' jars are local inputs and are not part of the repository.
- Every release has a `VALIDATION-<version>.md` with what was run and what was not.

## Project layout

```
src/main/java/ru/pasha/adaptationwheel/
  core/       pure logic, no Minecraft classes (unit-tested)
  server/     events, analyzer, adaptations, commands, compatibility
  client/     menu, HUD, looks, world effects
  net/        packets and synced state
  item/       the wheel and the sword
src/main/resources/
  coremods/   load-time patches (JavaScript coremods)
  compat/     compatibility tables
  wheel_skins/ box models of the nine looks
  knowledge/  prepared knowledge base (trained build)
  data/, assets/  tags, advancements, recipes, textures, sounds, lang
src/test, src/gametest   unit tests and GameTests
embedded/, embedded-src/ bundled Adapt Boost with its sources
compat-tests/            real-client QA harness and audits
forge-1.16.5/            the old 4.0.0 port for Minecraft 1.16.5 (basic wheel only)
docs/                    screenshots and publishing texts
CHANGELOG.md, VALIDATION-*.md, *-ANALYZER.md, UTILITY-MECHANICS.md   history and design notes (RU)
```

## Known limitations

- Forge 1.20.1 only; no Fabric or NeoForge build. The 1.16.5 folder is an old minimal port.
- The analyzer is a rule system with heuristics: a mod that bypasses Forge damage and effect events and writes its own private state may need a dedicated bridge. Positive effects declared HARMFUL by their author are treated as harmful.
- Adapt Boost is client-side; measured gains depend on the scene and the pack.
- The online advisor is experimental and off by default.
- Documentation beyond this README is in Russian.

## Licence and credits

- The wheel's own code, data, models and texts: **MIT** ([LICENSE](LICENSE)).
- **Adapt Boost** uses MIT, with two ModernFix-derived classes under LGPL-3.0-or-later and FerriteCore-derived code under MIT. Ideas credited to particle_core, Clumps, Dynamic FPS, ImmediatelyFast, Embeddium, Sodium, Lithium and MoreCulling.
- Full notices, hashes and source pins: [THIRD-PARTY.md](THIRD-PARTY.md).
- The looks «Malevolent Shrine» and «Infinite Void» are original models whose names reference *Jujutsu Kaisen*; see [third-party notices](THIRD-PARTY.md) for asset and license details. Minecraft is a trademark of Mojang/Microsoft; this is an unofficial mod.

**Author:** Pasha.

Bugs and ideas: [GitHub issues](https://github.com/pashapasha94237-stack/adaptation-wheel/issues). Russian is welcome.


## Wheel looks from CurseForge

| | | |
| --- | --- | --- |
| ![Remodeled Golden Wheel in Minecraft 1.20.1](docs/screenshots/wheel-looks/classic.png)<br>Golden Wheel (4.52.4) | ![Clockwork Gear](docs/screenshots/wheel-looks/clockwork.png)<br>Clockwork Gear | ![Ice Crown](docs/screenshots/wheel-looks/ice_crown.png)<br>Ice Crown |
| ![Armillary Sphere](docs/screenshots/wheel-looks/armillary.png)<br>Armillary Sphere | ![Event Horizon](docs/screenshots/wheel-looks/event_horizon.png)<br>Event Horizon | ![Ouroboros](docs/screenshots/wheel-looks/ouroboros.png)<br>Ouroboros |
| ![Storm Ring](docs/screenshots/wheel-looks/storm_ring.png)<br>Storm Ring | ![Malevolent Shrine](docs/screenshots/wheel-looks/malevolent_shrine.png)<br>Malevolent Shrine | ![Infinite Void](docs/screenshots/wheel-looks/infinite_void.png)<br>Infinite Void |
