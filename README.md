# ValkyriaRoam

Server-side freecam for Valkyria Factions, with a native Paper mannequin representing the player's body.

## Downloads

| Server target | Java | Final JAR name | Download |
| --- | --- | --- | --- |
| **Paper 1.21.11–26.3** | Java 21 baseline; Paper 26.3 requires Java 25 | `ValkyriaRoam_1.21.11-26.3.jar` | [Download modern JAR](https://github.com/FiveSOCE/Valkyria-Roam/releases/download/valkyria-modern-1.21.11-26.3/ValkyriaRoam_1.21.11-26.3.jar) |

## Features

- Spectator camera with a stationary player-skinned mannequin, armour, held items and username.
- Attacks against the body return the player to their origin and replay the damage through the player damage pipeline.
- Inventory stays with the real player; proxy equipment cannot be taken or dropped.
- Movement radius, command and interaction restrictions, combat-state checks, recovery journal and chunk tickets.
- No Citizens, ProtocolLib or ValkyriaFP dependency.

## Configuration and permissions

Roam is disabled by default. Set `enabled: true` to activate it. ValkyriaCombatTag must supply a valid combat-state service; roaming fails closed if unavailable.

| Command | Permission | Purpose |
| --- | --- | --- |
| /roam | valkyriaroam.use | Toggle roaming |
| /roamadmin reload | valkyriaroam.admin | Reload settings and end active sessions |
| /roamadmin exit <player> | valkyriaroam.admin | Return a player to their body |

Default distance 25 blocks, maximum 300, cooldown 30 seconds. Grant `valkyriaroam.distance.<distance>` for 25, 50, 75, 100, 125, 150, 200, 250 or 300 blocks. Highest granted distance wins, capped by configuration.

Back up the data directory and preserve recovery.yml when upgrading. Scoreboard integrations: isRoaming(UUID), roamDistance(UUID), roamLimit(UUID).

**Build status:** Source `741880a` passed [CI run 47956410916](https://github.com/FiveSOCE/Valkyria-Roam/actions/runs/47956410916); published asset SHA-256: `b37943f62a295e3d99392ecf9acbea9b5700d4b7e6e987d695b4d2da1feb97fe`.
