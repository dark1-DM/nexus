# NexusNPC

Clickable NPCs: player-shaped NPCs with a skin, or any mob, standing still and running actions when someone clicks them.

Requires **NexusCore** and **NexusMenus**. Optional: **Citizens** (import and click bridge), **PlaceholderAPI**.

## Making an NPC

```
/nexusnpc create guide            a player NPC where you stand
/nexusnpc create trader villager  a villager (any living entity type)
/nexusnpc name guide <gradient:#7F5AF0:#4F8CFF>Guide</gradient>
/nexusnpc skin guide Notch        skin of a player (or "none")
/nexusnpc edit guide              the editor menu
```

Player NPCs use Paper's Mannequin entity; mob NPCs are normal entities with AI turned off. Both are not saved by the
server itself: the plugin stores NPCs in its own tables (`npc_npcs`, `npc_actions`) and respawns them when their chunk
loads. Entities that vanish for any reason are respawned within a second.

`/nexusnpc` is the command (aliases `nnpc`, `npcs`); the name and aliases can be changed in config.yml.
Other subcommands: `delete list info type move tp tphere permission look animate enable disable equip addaction delaction
clearactions bind selectcitizens import reload`. `/nexusnpc help` shows the usage of each.

## Actions

An NPC has a list of actions, each written as `[type@click] argument`. The `@click` part is optional and limits the action
to a kind of click: `left`, `right`, `shift` or `any` (default).

| Type | Argument |
|---|---|
| `console` | a command run by the console; `{player}` is the clicker |
| `player` | a command run as the clicker |
| `menu` | a name from `menu-commands` in config.yml, or a dialog from dialogs.yml |
| `teleport` | `world x y z [yaw pitch]`; goes through NexusCore's teleport service without a warm-up |
| `message` | text with MiniMessage and placeholders |
| `sound` | a Bukkit sound name |
| `wait` | ticks to pause before the next action |

Example: `/nexusnpc addaction guide [message@right] <gray>Welcome, <player>!` and
`/nexusnpc addaction guide [menu] shop`.

`[menu]` opens a dialog if dialogs.yml has one by that name (small menus built from the same action lines); otherwise it runs
the matching command from `menu-commands` as the player, which is how the other Nexus plugins open their menus.

Other settings: a permission needed to use the NPC (`permission`), looking at nearby players (`look`), a repeating
animation (`animate`), copied equipment (`equip`), and `click-cooldown-ms` against double clicks.

## Citizens

`/nexusnpc import citizens` reads Citizens' `saves.yml` and creates matching NPCs (name, type, location, skin name where
there is one). `/nexusnpc bind <id> <citizensId>` or `selectcitizens` makes a Citizens NPC run this NPC's actions when it is
clicked. NexusNPC does not run Citizens' own NPCs; it only imports and bridges clicks.

## Permissions

| Permission | Default | Use |
|---|---|---|
| `nexusnpc.admin` | op | list and info; includes all below |
| `nexusnpc.admin.create` | op | create NPCs |
| `nexusnpc.admin.edit` | op | change NPCs and use the editor |
| `nexusnpc.admin.delete` | op | delete NPCs |
| `nexusnpc.admin.actions` | op | add actions (console actions run with full power, give this out carefully) |
| `nexusnpc.admin.import` | op | Citizens import |
| `nexusnpc.admin.reload` | op | reload |

An NPC's own `permission` is a separate node you choose.

## Checked on a live server

Paper 26.3 with a Mineflayer bot (through ViaVersion, since the bot library does not know 26.3): a player NPC and a villager NPC spawn,
the gradient name shows on the Mannequin, right and left clicks run the message, console and menu actions (the dialog opens), and the
`[type@click]` filter works.

## Not verified yet

Skin loading (the test server had no access to Mojang's services), the look-at rotation towards a moving player, animations, Bedrock
rendering, a real Citizens install and the editor menus (covered by unit tests only).
