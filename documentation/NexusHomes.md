# NexusHomes

Personal homes with a full GUI. Requires **NexusCore**.

## Installing

Put `NexusHomes-1.0.0.jar` in `plugins/` next to `NexusCore-1.0.0.jar` and restart. NexusHomes creates
`plugins/NexusHomes/config.yml`, `messages.yml` and `menus.yml`, and stores homes in the shared Nexus database
(table `nexus_homes`, SQLite or MySQL as configured in NexusCore).

## For players

- `/homes` opens the **Homes menu**: every home with its icon, world and coordinates, how many homes you have
  out of your limit, and a **Set a home here** button (you type the name in chat).
- Click a home to open its **options**: Teleport, Rename (chat), Change icon (icon picker), Move here
  (with confirmation) and Delete (with confirmation). Every menu has Back and Close buttons.
- Java players can right-click (or shift-click) a home in the list to teleport straight away. Bedrock players use the
  single-tap options menu, which has a Teleport button.
- Teleports use the NexusCore warm-up (don't move or take damage), a safety check and a cooldown.

## Buying more homes and teleport fees

- `/homes buy` (or the emerald button in the menu) buys one more home slot. The prices are the list `slots.prices`
  (default 2000, 5000, 10000, 20000, 40000, 80000): the first purchase costs the first price, the next one the second, and
  so on. Once the list is used up no more slots can be bought. Bought slots are added to the limit from permissions and
  stay with the player. They are paid through the money journal, so a crash can't take the money without giving the slot.
- `teleport.cost` (default 10) is charged after a successful `/home`. Nothing is taken when the teleport is cancelled.
  `nexushomes.bypass.cost` teleports for free.
- Both need an economy. Without one the prices are ignored and nothing is charged. Set the prices to `[]` and `0` to
  turn them off.

## Per-world rules

- `homes.world-limits` limits how many homes a player may have **in one world**, on top of the overall limit, e.g.
  `world_nether: 1`. Moving a home into that world counts too; moving a home within the world or overwriting one
  there doesn't. `nexushomes.bypass.world-limits` ignores it; staff editing someone else's homes aren't limited.
- `homes.disabled-worlds`: worlds where homes can't be set at all.
- `teleport.blocked-from-worlds`: players standing in these worlds can't use `/home` (an arena, an event world).
  `nexushomes.bypass.blocked-worlds` ignores it.

## Importing from EssentialsX

`/homes import essentials` copies every player's homes from `plugins/Essentials/userdata/<uuid>.yml` (online and
offline players; files are read and homes written off the main thread, Essentials files are never changed).
A home whose name the player already has in NexusHomes is kept and the Essentials one skipped;
`/homes import essentials overwrite` replaces it. Home limits don't apply to imported homes, so nobody loses a
home. Names that don't fit `homes.name-pattern` and homes in worlds that aren't loaded are counted and skipped.

## Commands

All names and aliases can be changed or disabled in `config.yml` under `commands`.

| Command | Aliases | Permission | What it does |
|---|---|---|---|
| `/homes` | `/nhomes` | `nexushomes.use` | Opens your homes menu (console: help). |
| `/homes menu` | `gui` | `nexushomes.use` | Opens your homes menu. |
| `/homes set [name]` | `create` | `nexushomes.command.set` | Sets a home where you stand (default name `home`). |
| `/homes delete <home>` | `del`, `remove` | `nexushomes.command.delete` | Deletes a home. |
| `/homes rename <home> <new>` | | `nexushomes.command.rename` | Renames a home. |
| `/homes buy` | | `nexushomes.command.buy` | Buys the next home slot. |
| `/homes tp <home>` | `teleport`, `go` | `nexushomes.command.tp` | Teleports to a home. |
| `/homes icon <home>` | | `nexushomes.command.icon` | Opens the icon picker for a home. |
| `/homes list [player]` | | `nexushomes.command.list` (+ `nexushomes.admin.others` for a player) | Lists homes in chat. Works from the console. |
| `/homes others <player>` | `of`, `view` | `nexushomes.admin.others` | Opens another player's homes menu (online or offline). Console: list. |
| `/homes import essentials [overwrite]` | | `nexushomes.admin.import` | Copies EssentialsX homes. |
| `/homes reload` | | `nexushomes.admin.reload` | Reloads config, messages and menus. |
| `/home [home]` | `/h` | `nexushomes.use` (+ `nexushomes.command.tp`) | Teleports to a home. Without a name: see `commands-behaviour.home-without-name`. |
| `/sethome [name]` | `/createhome` | `nexushomes.command.set` | Same as `/homes set`. |
| `/delhome <home>` | `/deletehome`, `/remhome` | `nexushomes.command.delete` | Same as `/homes delete`. |

`/homes help` lists the sub-commands the sender can use. Everything tab-completes (home names, players for admins).
`/nexus reload homes` also reloads NexusHomes.

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexushomes.player` | everyone | Parent of every player node below. |
| `nexushomes.use` | everyone | Use `/homes` and `/home`, open the menu. |
| `nexushomes.command.set` / `.delete` / `.rename` / `.tp` / `.icon` / `.list` | everyone | The matching actions on your own homes (commands and menu buttons). |
| `nexushomes.limit.<n>` | – | Allows `<n>` homes; the highest wins. |
| `nexushomes.limit.unlimited` | – | No home limit. |
| `nexushomes.admin` | op | Every node below. |
| `nexushomes.admin.others` | op | View, list and teleport to other players' homes. |
| `nexushomes.admin.manage` | op | Create, move, rename, re-icon and delete other players' homes from their menu (limits don't apply). |
| `nexushomes.admin.reload` | op | `/homes reload`. |
| `nexushomes.bypass.cooldown` | op | No teleport cooldown. |
| `nexushomes.bypass.delay` | op | No teleport warm-up. |
| `nexushomes.bypass.disabled-worlds` | op | Set homes in disabled worlds. |
| `nexushomes.bypass.world-limits` | op | Ignore `homes.world-limits`. |
| `nexushomes.bypass.blocked-worlds` | op | Use `/home` in `teleport.blocked-from-worlds`. |
| `nexushomes.admin.import` | op | `/homes import essentials`. |

With LuckPerms the limit can also be set as meta: `/lp group vip meta set nexushomes-limit 10`.

## Configuration (`config.yml`)

```yaml
homes:
  default-limit: 3              # homes without any nexushomes.limit.<n>
  default-name: "home"          # /sethome without a name
  name-pattern: "[A-Za-z0-9_-]{1,16}"
  blocked-names: ["help", "?"]
  allow-overwrite: true         # /sethome <existing> moves it instead of failing
  disabled-worlds: []
  default-icon: RED_BED
  world-limits: {}              # e.g. { world_nether: 1, world_the_end: 1 }

slots:
  prices: [2000, 5000, 10000, 20000, 40000, 80000]   # price of each extra home slot, in order ([] = not for sale)

teleport:
  cost: 10                      # charged after a successful /home (0 = free)
  delay-seconds: -1             # -1 = NexusCore's teleport.delay-seconds
  cooldown-seconds: 5
  cancel-on-move: true
  cancel-on-damage: true
  check-safe-destination: true
  blocked-from-worlds: []       # worlds where /home can't be used

menu:
  click-action: options         # or "teleport" (right-click then opens options)
  date-format: "yyyy-MM-dd"

commands-behaviour:
  home-without-name: menu       # menu | menu-always | default

commands:
  homes: { enabled: true, name: "homes", aliases: ["nhomes"] }
  home: { enabled: true, name: "home", aliases: ["h"] }
  sethome: { enabled: true, name: "sethome", aliases: ["createhome"] }
  delhome: { enabled: true, name: "delhome", aliases: ["deletehome", "remhome"] }
```

## Menus (`menus.yml`)

Three menus: `homes` (the list), `home-options` and `icon-picker`. They use NexusCore's menu format (see
[DESIGN.md](DESIGN.md)): a `layout` of characters, `items` per character (or by `slot`/`slots`), presets from
NexusMenus' `menus.yml`, and every item option (material, name, lore, glow, custom-model-data, item-model,
tooltip-style, hide-tooltip, skull). Plugin actions:

- `homes`: `set-home`. Entries use `home-item` (its material is replaced by the home's icon) and `empty-item`.
- `home-options`: `teleport`, `rename`, `change-icon`, `move-here`, `delete`. The `i` item shows the home's icon.
- `icon-picker`: the `icons` list sets which items players can pick.

Placeholders: `<player>`, `<count>`, `<limit>` in the list frame; `<home>`, `<world>`, `<x>`, `<y>`, `<z>`, `<created>`
on homes.

## Messages (`messages.yml`)

Every text the plugin sends is in `messages.yml` (MiniMessage, hex and legacy colours, `[actionbar]`, `[title]` and
`[sound]` lines, `""` to disable). Sections: `home.*` (success), `error.*`, `prompt.*`, `confirm.*`, `command.*` and
`commands.homes.*` (usage and help text).

## PlaceholderAPI

| Placeholder | Value |
|---|---|
| `%nexus_homes_count%` | Number of homes |
| `%nexus_homes_limit%` | Home limit (`∞` when unlimited) |
| `%nexus_homes_remaining%` | Homes the player can still set |
| `%nexus_homes_names%` | Comma-separated home names |
