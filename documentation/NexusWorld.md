# NexusWorld

Admin regions for the server's own areas: spawn, arenas, markets, mines. Players protect their own land with
NexusClaims; NexusWorld is for areas staff define. Where a region sets a flag it wins over claims and other Nexus
rules. Requires **NexusCore** and **NexusMenus** (API 8 or newer). WorldEdit, FastAsyncWorldEdit and WorldGuard are
optional (selections and a region import).

## Installing

Put `NexusWorld-<version>.jar` in `plugins/` next to NexusCore and NexusMenus and restart. It creates
`plugins/NexusWorld/config.yml`, `messages.yml` and `menus.yml`.

**Storage:** regions are stored **per server** in `plugins/NexusWorld/regions/<world>.yml`, not in the shared database.
On a network every server has its own regions (see the multi-server notes in the architecture plan).

## Using it

| Command | Permission | What it does |
|---|---|---|
| `/region` (`menu`, `gui`) | `nexusworld.command.use` | Opens the region menu (aliases `/nregion`, `/nrg`). |
| `/region wand`, `pos1`, `pos2`, `point`, `clear` | `nexusworld.wand` | Select an area with the wand (left click corner 1, right click corner 2, sneak + right click adds a polygon point) or a WorldEdit selection. |
| `/region define`, `redefine`, `global` | `nexusworld.command.define` | Create a region from the selection, replace its shape, or make a world-wide region. |
| `/region remove` | `nexusworld.command.remove` | Delete a region. |
| `/region info`, `list` | `nexusworld.command.info`, `.list` | Show or list regions. |
| `/region flag`, `flags`, `priority`, `parent`, `greeting`, `farewell`, `commands` | `nexusworld.command.flag` | Set flags, priority, parent, greeting and farewell texts, blocked commands. |
| `/region members`, owners | `nexusworld.command.members` | Manage members and owners. |
| `/region tp` | `nexusworld.command.tp` | Teleport into a region. |
| `/region import` | `nexusworld.command.import` | Import WorldGuard regions. |
| reload | `nexusworld.admin.reload` | Reload the module. |
| (bypass) | `nexusworld.bypass` | Ignore region protection. |

`nexusworld.admin` grants all of the above.

## Flags

`build`, `break`, `interact`, `containers`, `pvp`, `damage`, `hunger`, `mob-spawning`, `hostile-mobs`, `explosions`,
`fire`, `entry`, `exit`, `fly`. Members and owners are exempt from the member-type flags. A higher `priority` wins over
a lower one; a child region inherits from its `parent`.

## Settings (`config.yml`)

`wand.material`, `defaults` (priority, flags for new regions), `greetings.display` (actionbar, chat or title),
`fly.manage`, `blocked-commands.members-exempt`, `protection.build-items` (items that need the build flag),
`deny-message-cooldown-ms`, `migration` (one-time move of NexusCombat safe zones and NexusSpawn protection into
regions, with the priorities `combat-priority` and `spawn-priority`) and `commands.region` (name and aliases).

## Other plugins

NexusCombat and NexusSpawn move their zones into regions on first start. NexusClaims refuses to overlap regions
(with WorldGuard it also refuses WorldGuard regions). Other plugins use the Core region API (`regions()`).

## Status

Unit tests: 5 (thin; more are planned). Real server: Stage 5 live suite 24/24. Not tested: Bedrock, more than one
server, regions with polygons over 100 points.
