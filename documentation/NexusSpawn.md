# NexusSpawn

Spawn points, world-specific spawns, a first-join spawn, new-player onboarding, join and quit messages, respawning
at spawn, void rescue, spawn protection and an EssentialsSpawn import.

Requires **NexusCore**. Works with **NexusCombat** (combat-tagged players can't `/spawn`, and blocked PvP at spawn never
tags anyone) and **NexusClaims** (claims and spawn protection are independent; don't claim inside spawn).

## Spawn points

- `/setspawn` sets the **main** spawn where you stand. `/setspawn <name> [priority] [permission]` adds more.
- `/spawn` sends a player to the usable spawn with the **highest priority**. A spawn with a permission is only usable
  by players who have it, so `/setspawn vip 10 nexusspawn.spawn.vip` gives VIPs their own spawn.
- `/spawn <name>` goes to a specific spawn the player may use. `/spawns` opens a menu of them.
- `/setspawn first-join` sets where brand-new players appear (falls back to the normal spawn).
- With no spawn set, `/spawn` uses the main world's spawn.
- `/spawn` uses NexusCore's teleport warm-up (cancelled by moving or damage) unless `teleport.delay-seconds` says
  otherwise; `teleport.cooldown-seconds` adds a cooldown.

## World-specific spawns

A world can have its own spawn, used by `/spawn`, respawning and void rescue for players in that world:

```
/setspawn nether                       (standing in the nether)
/spawns world world_nether nether      (or in config.yml: world-spawns.worlds: { world_nether: nether })
```

A spawn linked to a world is only used in that world, so it never replaces the main spawn elsewhere, even with a
higher priority. `/spawns worlds` lists the links, `/spawns world <world> none` removes one. With
`world-spawns.same-world: true`, worlds without a link use the best spawn that is located in the same world (if
there is one) before falling back to the normal spawn.

## New-player onboarding

After the first-join teleport, brand-new players get the steps under `onboarding.steps` in config.yml, one after
another. Each step waits `delay-seconds`, then sends a message key from messages.yml (which may hold `[title]`,
`[actionbar]` and `[sound]` lines) and runs `commands` (console, `{player}`, `{uuid}`) and `player-commands`
(run as the player, e.g. `kit starter`). The default tour: welcome title, spawn, homes, warps, money, "you're all
set". Leaving the server stops it. `nexusspawn.bypass.onboarding` skips it, `onboarding.enabled: false` turns it
off, `/spawns onboarding <player> [stop]` replays or stops it.

## Importing from EssentialsSpawn

`/spawns import essentials` reads `plugins/Essentials/spawn.yml`: the `default` group spawn becomes the main spawn,
every other group spawn becomes a spawn named after the group with permission `group.<name>` (LuckPerms gives
group members that permission) and priority 10, and Essentials' newbie spawn (`newbies.spawnpoint` in Essentials'
config.yml) becomes the first-join spawn. Existing spawns are kept unless you add `overwrite`. Spawns in worlds that
aren't loaded are reported and skipped. Essentials' files are only read.

## Joining, dying and falling

- **First join**: teleported to the first-join spawn, a server-wide welcome (`join.first-join`, with `<unique>` = how
  many players have ever joined), and a private welcome title and message (`welcome.first-join`).
- **Every join/quit**: the vanilla messages are replaced by `join.join` / `join.quit` (set one to `""` to hide it).
  Players with `nexusspawn.silent` join and leave silently. `join.teleport-to-spawn: true` sends everyone to spawn.
- **Respawn**: after death players respawn at their spawn, unless they have a bed or anchor (`respawn.ignore-beds`).
- **Void rescue**: falling `void-rescue.depth` blocks below the world brings the player back to spawn.

## Spawn protection

A square of `protection.radius` blocks around the main spawn (all heights) with these flags:

| Flag | Effect |
|---|---|
| `build` | no breaking, placing or emptying buckets (bypass: `nexusspawn.bypass.protection`) |
| `pvp` | players can't hurt each other (also with arrows); NexusCombat doesn't tag |
| `damage` | players take no damage, except from the void |
| `hunger` | food doesn't go down |
| `hostile-mobs` | no natural hostile mob spawning |
| `explosions` | explosions don't break blocks |

## Commands

| Command | Permission | Description |
|---|---|---|
| `/spawn` | `nexusspawn.use` | Go to your spawn |
| `/spawn <name>` | `nexusspawn.use` + the spawn's permission | Go to a named spawn |
| `/spawn list` / `/spawns` | `nexusspawn.use` | Spawns menu (chat list from console) |
| `/spawn send <player> [spawn]` | `nexusspawn.admin.send` | Send someone to spawn instantly |
| `/setspawn [name] [priority] [permission\|-]` | `nexusspawn.admin.set` | Set a spawn where you stand |
| `/delspawn <name>` | `nexusspawn.admin.set` | Delete a spawn |
| `/spawns world <world> <spawn\|none>` | `nexusspawn.admin.set` | Give a world its own spawn |
| `/spawns worlds` | `nexusspawn.admin.set` | List world spawns |
| `/spawns onboarding <player> [stop]` | `nexusspawn.admin.onboarding` | Replay or stop a player's onboarding |
| `/spawns import essentials [overwrite]` | `nexusspawn.admin.import` | Copy EssentialsSpawn spawns |
| `/spawns reload` | `nexusspawn.admin.reload` | Reload |

Aliases: `/hub`, `/lobby`, `/removespawn`. All names and aliases are set in `config.yml`.

Other permissions: `nexusspawn.bypass.onboarding` (default false) skips the onboarding; `nexusspawn.admin` (op)
includes set, send, reload, onboarding and import.

## Web map (BlueMap)

With BlueMap installed, spawns appear as markers in a "Spawns" marker set on every map of their world, and the
map follows changes within NexusCore's `maps.refresh-seconds` (30). Settings are in the `bluemap` section of
`config.yml`: `enabled`, `label`, `default-hidden`, `main-label` (name shown for the main spawn).

## Placeholders

| Placeholder | Value |
|---|---|
| `%nexus_spawn_name%` | the player's spawn |
| `%nexus_spawn_world%` / `%nexus_spawn_coordinates%` | where it is |
| `%nexus_spawn_in_protection%` | `yes` / `no` |
| `%nexus_spawn_unique_players%` | players who have ever joined |

## For developers

```java
NexusSpawn spawn = (NexusSpawn) Bukkit.getPluginManager().getPlugin("NexusSpawn");
Location to = spawn.spawns().target(player);         // where /spawn would send them (world spawn first)
Spawn s = spawn.spawns().chosen(player);             // that spawn, or null for the world's own spawn point
spawn.onboarding().start(player);                    // run the onboarding steps
spawn.spawns().teleport(player, null, true);         // with warm-up and cooldown
spawn.protection().inside(location);
```
