# NexusMobs

Custom mobs. Requires NexusCore (API 10), NexusMenus and NexusLoot. Command: `/mobs` (aliases `/nmobs`, `/custommobs`).

## mobs.yml
Per mob: `type`, `display`, `health`, `damage`, `speed`, `armor`, `follow-range`, `knockback-resistance`, `scale`, `equipment` (never dropped), `glowing`, `name-visible`, `silent`, `baby`, `loot-table` (a NexusLoot table), `xp`, `vanilla-drops`, `on-hit` (`effect:seconds:level`), `aggro-range`, `chase`, `max-alive`, `despawn-minutes`, and a `spawn` rule (worlds, biomes, time, chance, y range, max light, max nearby, distances). Bad entries are skipped and listed in the console and after `/mobs reload`.

## Behaviour
- Caps: `limits.max-alive` server wide, `limits.max-per-chunk`, and `max-alive` per mob.
- Damage ledger: every player's damage is recorded (capped at the mob's remaining health). On death, players with at least `rewards.min-damage-share` of the damage and within `rewards.range` blocks share the loot through the table's distribution mode; the killer is the fallback. A `mobs.kill.<id>` custom progress event is fired for quests and skills. Kills are logged in `mobs_kills` (purged after `kills.retention-days`).
- Natural spawning: one attempt per rule and player every `natural.interval-seconds`. Spawners: `/mobs spawner add <mob> [radius] [max] [cooldown]` stores a spawner that works while a player is within 24 blocks.
- `chase` and `aggro-range` use the pathfinder and target API only (no custom goals), limited to `chase.max-active` mobs per check.
- MythicMobs: a read-only reflection bridge (`MythicBridge.typeOf(entity)`). NexusMobs never spawns, changes or removes Mythic mobs.

## Permissions
`nexusmobs.use` (default), `.spawn`, `.kill`, `.spawners`, `.reload` (op), `nexusmobs.admin`.

## API and events
Service `MobService` (`spawn`, `remove`, `tracked`, `alive`), `MobSpawnedEvent`, `MobKilledEvent`. Tables `mobs_spawners`, `mobs_kills`.
