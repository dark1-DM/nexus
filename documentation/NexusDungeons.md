# NexusDungeons

Dungeons that are put together from NexusStructures rooms for every run, played in a NexusInstances world, with a boss from NexusBosses at the end.

## What it does
- A dungeon in `dungeons.yml` names an entrance room, a pool of rooms, a boss room and a boss. Each run gets a seed. A planner picks rooms from the pool, joins them at their connectors (any rotation), refuses layouts that overlap and seals doorways that lead nowhere. The same seed always gives the same layout.
- Rooms are placed one after the other by NexusStructures inside a fresh instance world. Doors between rooms are `door` blocks (iron bars by default) that open when the room is done.
- Room goals (`room-settings` per template): `none`, `clear` (defeat every mob), `key` (defeat the glowing keeper), `timer` (hold out, with waves), `switches` (press every switch, optionally within a time). A room wakes when a player steps into it. A room with `chest.table` shows a chest when cleared; every player can take one roll from it per run.
- Lobby: `/dungeon create <id> [difficulty]` opens a ready check for the party (a solo player starts at once). Everyone answers with the menu or `/dungeon ready`. The leader can cancel.
- Difficulties scale enemy health, damage and count, lives and the room count. Extra players add to enemy count and boss health (`runs.scale-per-extra-player`).
- Lives: lethal damage inside the instance costs a life and puts the player back at the checkpoint of the current room, with a short protection. At zero lives the player is fallen (spectator). A living member can stand them up with a Revive Shard (`/dungeon revive <player>`). A run ends as failed when everyone is down, when time runs out or when nobody is left.
- Disconnects: a member who drops out may return within `rejoin-seconds`. After that they are removed from the run and from the instance's allowed list.
- Keys: a dungeon can cost keys (`keys`). Keys are counters in the database. They are taken together with the creation of the run in one transaction (nobody pays if anyone lacks a key). If the run cannot start or is interrupted, the keys are returned by one guarded update, so they come back exactly once. A run that was played and failed does not refund.
- Lockouts: `daily` or `weekly` (UTC, weeks start on Monday), counted per player when a run is completed. Records keep the best time, clear count and first clear per dungeon, difficulty and player.
- Completion is one transaction: run state, lockout, records and one reward claim per member. Rewards are NexusLoot tables handed out through the claim rows (online players at once, others on join). Chest rolls use the same claim table.
- Restart safety: at startup every unfinished run of this server is aborted and its keys returned. NexusInstances removes the orphaned world folders. After the run ends, the structure placements of the instance world are forgotten (`StructureService.forgetWorld`) and the instance is closed.
- Sample dungeon `crypt` with rooms generated on first start when missing (`dungeon_entrance`, `dungeon_chamber`, `dungeon_hall`, `dungeon_boss`). `/dungeon check <id>` lists what is missing in a definition.

## Setup note
The dungeon needs an instance template. A new NexusInstances gets a `dungeon` template (void world, no natural mobs). On a server that already has a `templates.yml`, copy it from the NexusInstances default or point `instance:` at one of your own.

## Commands
Players: `/dungeon` (menu), `create`, `ready`, `unready`, `cancel`, `leave`, `revive`, `info`, `records`, `keys`. Admins: `key give|take <player> <dungeon> <n>`, `shard <player> [n]`, `runs`, `goto <room>`, `abort <run>`, `check <id>`, `reload`. Aliases `/dungeons`, `/dg`.

## Permissions
`nexusdungeons.use` and `nexusdungeons.create` (default true), `nexusdungeons.admin` (op), `nexusdungeons.enter.<id>` (default true, registered for every dungeon; set it to false to restrict one).

`nexusdungeons.admin` includes these, which can also be given one by one (all op): `.give` (Give dungeon keys and shards), `.runs` (List, visit and abort dungeon runs), `.check` (Check a dungeon definition), `.reload` (reload).

## API
`DungeonService`: `create(player, dungeon, difficulty)`, `keys`, `grantKeys`, `runOf(player)`, `revive`, `abortRun`. Events: `DungeonStartedEvent`, `DungeonRoomClearedEvent`, `DungeonEndedEvent` (state `COMPLETED`, `FAILED` or `ABORTED`). Progress ids: `dungeon.clear`, `dungeon.clear.<id>`, `dungeon.clear.<id>.<difficulty>`. Placeholders: `%nexus_dungeons_runs%`, `%nexus_dungeons_in_run%`, `%nexus_dungeons_keys_<id>%`.

## Not built
Several servers sharing one run (a run lives on the server that created it; lockouts, keys and records are shared through the database), a room editor, trap rooms and puzzle types beyond the five goals, weekly rotating modifiers, spectating a run from outside.
