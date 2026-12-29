# NexusBosses

Bosses with phases, telegraphed abilities, a damage ranking that resists leeching, and rewards that are paid out exactly once.

## What it does
- A boss is a NexusMobs mob plus a list of phases in `bosses.yml`. The boss and its adds are registered with NexusMobs, so caps, damage tracking and chasing come from there. `mobs.yml` wins if it defines the same id.
- A phase starts when the boss drops to a health percentage or after a number of seconds (whichever comes first, and never backwards). It can heal the boss, make it immune for a few seconds and bring its own abilities.
- Abilities: `slam`, `lightning`, `summon`, `charge`, `pull`, `hazard`, `heal-pulse`. Each one warns first (particles and a sound) and lands after `windup` ticks, so players can move.
- The fight has a leash (the boss walks back and heals when pulled too far), an evade timer (nobody in the arena: full health, ranking forgotten), a regeneration rule against hit-and-hide play and an enrage timer.
- Ranking: damage, time in the arena and the age of the last hit. A player needs `min-damage`, `min-share`, `min-presence-seconds` and a hit inside `active-window-seconds` to count. Refused players are listed with the reason. Party members who were present share the reward of their party (`party-share`).
- Rewards are NexusLoot tables per rank (`tiers`) and a `participation` table. They are written as rows when the boss dies. A player who is online gets the reward at once, everyone else when they join. The row is claimed with one guarded update before the items are handed out, so a reward is never given twice.
- World bosses have a stored state (`ALIVE` or `WAITING`, with the time of the next spawn). The damage ledger of a living world boss is saved every `fight.save-ledger-seconds`. After a restart the boss entity found in the world is adopted with its ledger; an entity that the database no longer points to (the boss died after the chunk was saved) is removed. A boss that vanished from a loaded chunk comes back after `respawn.lost-respawn-seconds`.
- Instance bosses (used by NexusDungeons) get a key `<id>@<run>`, never respawn and are not saved.
- Announcements go to chat, to NexusNotifications (category `bosses`) and to a NexusDiscord channel when those plugins are installed. A NexusEvents event can spawn a boss.

## Commands
`/boss` (menu), `/boss list`, `/boss info <id>`, `/boss rank [id]`, `/boss spawn <id>`, `/boss schedule <id> <minutes>`, `/boss setspawn <id>`, `/boss kill <key>`, `/boss reload`. Alias `/bosses`.

## Permissions
`nexusbosses.use` (default true), `nexusbosses.spawn` (op), `nexusbosses.admin` (op).

`nexusbosses.admin` includes these, which can also be given one by one (all op): `.kill` (Remove a running boss), `.bypass` (Take part in boss fights while in creative), `.reload` (reload).

## API
`BossService`: `spawn(id, location)`, `spawn(id, location, instanceKey, healthScale, damageScale)`, `fight(key)`, `schedule(id, minutes)`, `cancel(key, respawnMinutes)`. Events: `BossSpawnedEvent`, `BossKilledEvent` (fired once, at the moment of death, with the final ranking). Placeholders: `%nexus_bosses_alive%`, `%nexus_bosses_alive_<id>%`.

## Not built
Hit boxes for separate body parts, boss-specific arenas with their own regions, NexusSkills experience per rank, a web view of the rankings.
