# NexusWorlds

Persistent worlds: create, load, unload, teleport to, tune, back up, regenerate and delete the extra worlds of a server. Requires NexusCore (API 10) and NexusMenus. Command: `/worlds` (aliases `/nworlds`, `/nxw`). Run it without arguments for the menu.

## What it is, and what it is not

| Plugin | Owns |
|---|---|
| NexusWorlds | Permanent worlds that an admin makes and keeps (a resource world, a creative world, a nether copy). |
| NexusInstances | Temporary worlds copied from a template for dungeons and minigames. Deleted when they close. |
| NexusWorld | Protected regions with flags inside a world. It does not create worlds. |
| NexusSpawn | Where players appear (spawn points, first join, respawn). NexusWorlds only moves the vanilla spawn point of a world. |
| NexusNetwork | Several servers. NexusWorlds is per server: its table is keyed by `server-id`, so servers that share a database keep separate lists. |

Only worlds created with NexusWorlds are managed. The worlds from `server.properties` and worlds made by other plugins show up in the list and can be teleported to, but they are never unloaded, regenerated or deleted from here, whatever their name is.

## Creating a world

```
/worlds create <name> [type=normal|flat|amplified|large_biomes] [env=normal|nether|end] [seed=<number|text|random>] [difficulty=peaceful|easy|normal|hard] [structures=true|false]
```

Names are lowercase letters, digits, `-` and `_`, 2 to 32 characters (capitals are lowered). Names that start with a prefix from `names.reserved-prefixes` are refused; the default list holds `nxi_`, the prefix NexusInstances deletes at start-up. A name is also refused when a world or a folder with it already exists, or when `limits.max-worlds` is reached.

Creating a world takes the main thread for a moment (the server does the generating). Make big batches outside peak hours. The seed the server picks for a `random` world is stored, so regenerating or reloading starts from a known value.

The same options are available in the menu: `/worlds` then the lime *New world* button. Type, dimension, difficulty and structures are cycled with clicks. Only the name and the seed are typed in chat.

## Looking after a world

| Command | Permission | What it does |
|---|---|---|
| `/worlds` | `nexusworlds.use` | Menu with every world. |
| `/worlds list`, `info <world>` | `nexusworlds.use` | Worlds and their details. |
| `/worlds tp <world> [player]` | `nexusworlds.teleport` (`.others` for another player) | Goes to the spawn of any loaded world. |
| `/worlds setspawn` | `nexusworlds.manage` | Sets the spawn of the world you stand in. |
| `/worlds difficulty <world> <d>`, `pvp <world> on/off`, `autoload <world> on/off` | `nexusworlds.manage` | Change settings. They are saved and applied again on every start. |
| `/worlds load <world>`, `unload <world>` | `nexusworlds.manage` | Unload sends the players inside to the fallback spawn and saves the world. |
| `/worlds backups <world>` | `nexusworlds.manage` | Lists backup files. |
| `/worlds regenerate <world> [seed]`, `delete <world>`, then `/worlds confirm <world>` | `nexusworlds.regenerate`, `nexusworlds.delete` | See below. |
| `/worlds reload` | `nexusworlds.reload` | Reloads config, messages and menus. |

`nexusworlds.admin` holds all of them. Players get `nexusworlds.use` only.

## Delete and regenerate

Both are two steps, and both save a backup before anything is removed.

1. `/worlds delete <world>` (or `regenerate`) only arms the action. It expires after `confirm.seconds` and belongs to the person who typed it.
2. `/worlds confirm <world>` runs it. The permission is checked again at this point.

In the menu the same safety is a yes/no screen followed by typing the world name in chat. A wrong name changes nothing.

What happens after confirming:

1. Free disk space is checked (`backups.min-free-mb` and at least the size of the world).
2. Players inside are teleported to the fallback spawn, and the world is unloaded with a save.
3. The folder is zipped to `plugins/NexusWorlds/backups/<world>-<yyyyMMdd-HHmmss>.zip` on a background thread. The zip is written under a temporary name, read back in full (which checks every entry), and only then renamed.
4. Only if that worked is the world folder deleted. The delete is limited to a folder with a plain world name that sits directly in the worlds folder and is not a link.
5. Delete removes the database row. Regenerate creates the world again from the new seed (random when none is given) and keeps the settings.

If step 1 or 3 fails, nothing is deleted and the world is loaded again. Older backups beyond `backups.keep-per-world` are removed after a good new one.

**There is no restore command yet.** To restore, stop the server (or unload the world), unzip the backup over the world folder, and load the world.

## Configuration

`config.yml` has `limits.max-worlds`, `names.reserved-prefixes`, `defaults.*` (difficulty, structures, pvp and autoload for new worlds), `startup.load-interval-ticks`, `teleport.*`, `backups.*`, `confirm.seconds`, `return.fallback-world` and the command name and aliases. Menus are in `menus.yml` and can be changed with the GUI Studio; texts are in `messages.yml`.

Worlds marked autoload are loaded one at a time after start-up, `startup.load-interval-ticks` apart, so a long list does not hold up the server booting.

## Permissions

`nexusworlds.use` (default), `.teleport`, `.teleport.others`, `.create`, `.manage`, `.regenerate`, `.delete`, `.reload` (all op), `nexusworlds.admin`.

## API

Service `WorldManager` (Bukkit services manager): `views()`, `managed(name)`, `create(spec, actor)`, `load`, `unload`, `delete`, `regenerate`, `teleport`, `setDifficulty`, `setPvp`, `setAutoload`, `setSpawn`. `delete`, `regenerate` and `unload` return futures that complete on the main thread. The capability `worlds` is provided, and the Nexus admin dashboard gets a Worlds tile.

## Table

`managed_worlds` (server, name, environment, kind, seed, difficulty, structures, pvp, autoload, created_at, created_by).

## Tested and not tested

Tested with unit and MockBukkit tests (`mvn -pl NexusWorlds test`): argument parsing, name rules, confirmation timing and ownership, zip backups and their verification, guarded folder deletion, create/load/unload/delete/regenerate on worlds with real folders, a failed backup leaving the world alone, settings saved across a restart, commands and permissions, and the menus including the typed-name confirmation.

See the pull request for what was run on a real Paper server, and what was not.

## Not in this version

- Restoring a backup, listing backups in the menu, importing an existing world folder.
- Per-world teleport permissions (`nexusworlds.teleport.<world>`), world borders, game rules and time, cloning a world.
- A spawn-area generator. It would build on the generators in NexusStructures once those are on `main`.
- Sharing the world list between servers through NexusNetwork.
