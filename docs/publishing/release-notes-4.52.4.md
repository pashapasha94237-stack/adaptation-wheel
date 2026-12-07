# Adaptation Wheel 4.52.4

Minecraft 1.20.1 · Forge · Java 17 · Client and server

Changes since 4.52.0-preview.15.4. Use 4.52.4 on both the client and the server (protocol 32).

## Sword of Extermination

- **Aim World Slash.** With the ability unlocked, press Shift + right-click with the sword in your main hand to switch modes. Then hold right-click to see the horizontal preview. Look up or down to move the cut vertically. Turn left or right to aim it. Release right-click to fire. The cut stays flat, deals 300 base damage, respects a defending wheel's protection, and skips allies and your own tamed animals. Cooldown is 45 seconds. Block cutting is off by default.
- **Damage grows with familiarity.** While wearing the wheel, the sword's damage multiplier against mobs starts at ×0.85 and reaches ×1.00, ×1.10, ×1.25, and ×1.40 across stages I–IV. Stage V still grants immunity. Finishing a boss with one hit requires a fully charged Sword of Extermination attack in the main hand and respects explicit boss invulnerability.
- **Warden Echo.** Unlock it by reaching stage V against the Warden and defeating it with the Sword. Select it in J → Sword and press R. The next fully charged hit that deals damage echoes to up to two targets within six blocks for half and a quarter of the attack's damage. The ability has a six-second cooldown.
- Parried projectiles lose their old homing target. Friendly and canceled projectile hits leave ownership and durability alone. A Loyalty trident returns to its original thrower after parrying.
- Older test saves with Underwater Lunge selected load with no ability selected. Warden Echo and the shared suffocation and drowning progress are preserved.

## Shared defenses

One earned stage now protects against related sources. Existing saves keep their highest stage when rows merge.

- Heat: lava, fire, burning and hot floors.
- Lack of air: suffocation in blocks, drowning and entity cramming.
- Falling objects: falling blocks, anvils and pointed dripstone.
- Impacts: falling and hitting an obstacle while flying with elytra.
- Spiky plants: cactus, sweet berry bushes and recognized modded plant damage.
- Retaliatory thorns: vanilla Thorns-type retaliation uses its own protection.
- Arrows and bolts: regular and spectral arrows, plus supported bolts such as Spartan Weaponry's armor-piercing bolt. Tridents and distinct modded attacks keep their own progress.
- Blast waves: normal explosions, exploding beds and respawn anchors in the wrong dimension.

Wither roses teach the Wither effect. Effect ticks from the rose no longer speed up progress against the Wither or its skulls. Direct boss and skull hits still teach the wheel, and existing boss stages are preserved.

## Fixes and compatibility

- Slime contact during damage immunity no longer accelerates adaptation. A repeat hit that deals damage still adds one +30% speed bonus.
- Keep-inventory recovery handles the crafting grid, full inventories, missing item data and gamerule changes after death. Canceled deaths preserve progress, and canceled void damage does not start adaptation.
- A disabled adaptation category pauses its stage without healing. Inventory totals handle very large stacks. Darkness sensing skips unnecessary light checks.
- World border recovery accounts for both edges at corners. Picking water back up in the Nether cancels its evaporation timer, and an old timer cannot remove replacement water. Distant furnaces stop receiving extra ticks when you move out of range.
- Datapack reloads refresh changed category evidence and preserve existing observations for unchanged data. Respawn preserves adaptation and learning state. Leaving a world clears pending analyzer replies.
- The wheel's HUD shows void protection, predicts progress from server updates, and lets you scroll through recent events. The appearance editor opens from Forge's title-screen settings. Wheel submenus close when the last wheel leaves your inventory. LAN settings update the host screen, preserve drafts on conflicts and merge independent changes.
- Updated to **Adapt Boost 1.8.5**. Includes the modded particle filter, more reliable FPS measurement with a battery cap, and compatibility guards for shader, model and particle changes when alternative renderers are present. World loading and activation at FPS stage IV passed in individual checks with Rubidium 0.7.1, Embeddium 0.3.31 and Xenon 0.3.31 on 4.52.3 with the same bundled Boost. Rubidium 0.7.1 and Flywheel 1.0.5 still have their own loader dependency conflict.

## Choose one JAR

| File variant | Starting knowledge | Optional online advisor |
| --- | --- | --- |
| **Trained + Online (main)** | Included | Available |
| Trained | Included | Unavailable |
| Untrained + Online | Learned during play | Available |
| Untrained | Learned during play | Unavailable |

Install a single variant. Trained and Untrained both learn during play. The advisor in the Online builds is optional.

**Verification.** All four builds passed the core tests. Both Online builds passed the transport tests. Forge passed 253 of 253 GameTests. The final Trained + Online build was also checked in-game on Forge with and without OptiFine.
