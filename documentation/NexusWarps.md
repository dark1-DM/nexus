# NexusWarps

Server warps and player warps with a full GUI. Requires **NexusCore**.

## Installing

Put `NexusWarps-1.0.0.jar` in `plugins/` next to `NexusCore-1.0.0.jar` and restart. NexusWarps creates
`plugins/NexusWarps/config.yml`, `messages.yml` and `menus.yml`, and stores warps in the shared Nexus database
(table `nexus_warps`). For a creation cost, install Vault and an economy plugin.

## Warp types

- **Server warps** are created by admins. Anyone can use them, unless a permission is set for the warp
  (`/warps setperm <warp> <permission>`) or `server-warps.per-warp-permissions` is on
  (then each needs `nexuswarps.warp.<name>`).
- **Player warps** belong to a player, count towards their limit (`nexuswarps.limit.<n>`) and may cost money.
  They are **public** (listed for everyone) or **private** (only the owner and admins see them).

Warp names are unique and case-insensitive. Players never see warps they can't use, not even by name.
Each warp has a description, an icon and a visit counter (owners' own visits don't count by default).

## Prices and warp slots

- Creating a player warp costs `player-warps.create-cost` (default 1000). Without an economy nothing is charged.
- `/warps buy` (or the button in the menu) buys one more warp slot at the next price of `player-warps.slots.prices`
  (default 5000, 12000, 25000, 50000). Bought slots add to `player-warps.default-limit` and the permission limits.
- `teleport.cost` (default 15) is the fee for visiting a warp that has no price of its own.

## Categories and visit prices

- Every warp is in a **category** (`categories` in config.yml: General, Shops, Farms, Builds, Events by default).
  New warps go to `default-category`. Owners change it with `/warps category <warp> <category>` or the
  **Category** button in the warp's options; `staff-only` categories (Events) can only be given by admins. A category
  with a `permission` is hidden, with its warps, from players without it.
- The warps menu has a **Categories** button; a category opens the warps menu showing only that category.
  `/warps categories` opens it directly.
- **Visit prices:** an owner sets `/warps price <warp> <amount|free>` (or the **Visit price** button), up to
  `player-warps.max-visit-cost`. Visitors pay when the teleport succeeds (nothing is taken if it is cancelled) and
  the owner receives the money. Owners visit their own warps free. `teleport.cost` is a price for every warp without
  its own price. `nexuswarps.bypass.cost` visits for free. Needs an economy (NexusEconomy, or Vault and an economy).
- **Worlds you can't warp out of:** players standing in a world listed under `teleport.blocked-from-worlds`
  (an arena, the end fight) can't use warps there.

Categories live in config.yml, not in the database, so they are edited like any other setting and reloaded with
`/warps reload`. Each warp's category and price are stored with the warp (`nexus_warps.category`, `cost`; added by
database migration warps v2, existing warps keep working and start in the default category).

## Importing from EssentialsX

`/warps import essentials` copies `plugins/Essentials/warps/*.yml` as server warps (files are read off the main
thread and never changed). A warp whose name already exists is skipped; `/warps import essentials overwrite` moves
the existing warp to the Essentials location instead. When Essentials has `per-warp-permission: true`, each imported
warp keeps its `essentials.warps.<name>` permission, so players keep exactly the access they had. Warps in worlds
that aren't loaded, or with names that don't fit `warps.name-pattern`, are reported and skipped.

## For players

- `/warps` (or `/warp`) opens the **Warps menu**:
  - **Filter** button cycles All, Server, Player and My warps.
  - **Sort** button cycles Name, Most visited and Newest.
  - **Create a warp here** asks for a name in chat.
- Clicking a warp you can't edit teleports you. Clicking one of your own warps opens its **options**:
  Teleport, Rename, Description, Change icon, Visibility (public/private), Move here (confirm) and Delete (confirm).
  Admins also get Permission on server warps. Right-/shift-click any warp to teleport directly (Java).
- Teleports use the NexusCore warm-up, a safety check and a cooldown.

## Commands

| Command | Aliases | Permission | What it does |
|---|---|---|---|
| `/warps` | `/nwarps`, `/pwarps` | `nexuswarps.use` | Opens the warps menu (console: list). |
| `/warps menu [filter]` | `gui` | `nexuswarps.use` | Opens the menu with a filter: `all`, `server`, `player`, `mine`. |
| `/warps buy` | | `nexuswarps.command.buy` | Buys the next warp slot. |
| `/warps create <name>` | `set` | `nexuswarps.command.create` | Creates a player warp where you stand. |
| `/warps server <name>` | `setserver` | `nexuswarps.admin.server` | Creates a server warp where you stand. |
| `/warps delete <warp>` | `del`, `remove` | `nexuswarps.command.delete` | Deletes a warp you manage. Works from the console. |
| `/warps rename <warp> <new>` | | `nexuswarps.command.edit` | Renames a warp you manage. |
| `/warps desc <warp> <text\|clear>` | `description` | `nexuswarps.command.edit` | Sets or clears the description. |
| `/warps icon <warp>` | | `nexuswarps.command.edit` | Opens the icon picker. |
| `/warps public <warp>` / `private <warp>` | | `nexuswarps.command.edit` | Changes a player warp's visibility. |
| `/warps move <warp>` | `relocate` | `nexuswarps.command.edit` | Moves a warp to where you stand. |
| `/warps setperm <warp> <perm\|none>` | `permission` | `nexuswarps.admin.server` | Requires a permission for a server warp. |
| `/warps edit <warp>` | `manage` | `nexuswarps.use` | Opens a warp's options menu (if you manage it). |
| `/warps info <warp>` | | `nexuswarps.use` | Shows owner, description, location and visits. |
| `/warps list [filter]` | | `nexuswarps.use` | Lists warps in chat. Works from the console. |
| `/warps tp <warp>` | `go`, `teleport` | `nexuswarps.use` | Teleports to a warp. |
| `/warps category <warp> <category>` | | `nexuswarps.command.edit` | Moves a warp you manage to a category. |
| `/warps categories` | | `nexuswarps.use` | Opens the categories menu. |
| `/warps price <warp> <amount\|free>` | `setcost`, `cost` | `nexuswarps.command.edit` | Sets the price of one visit. |
| `/warps import essentials [overwrite]` | | `nexuswarps.admin.import` | Copies EssentialsX warps. |
| `/warps reload` | | `nexuswarps.admin.reload` | Reloads config, messages and menus. |
| `/warp [warp]` | `/w` | `nexuswarps.use` | Teleports to a warp, or opens the menu without a name. |
| `/setwarp <name>` | `/createwarp` | `nexuswarps.command.create` | Creates a warp (server warp for admins, see `setwarp-creates`). |
| `/delwarp <warp>` | `/deletewarp`, `/remwarp` | `nexuswarps.command.delete` | Deletes a warp. |

Names and aliases are set in `config.yml` under `commands`. `/warps help` lists what the sender can use.
Everything tab-completes with the warps the sender can use or manage. `/nexus reload warps` also reloads it.

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexuswarps.player` | everyone | Parent of `use`, `command.create`, `command.edit`, `command.delete`. |
| `nexuswarps.use` | everyone | Use warps you can see, open the menu. |
| `nexuswarps.command.create` | everyone | Create player warps. |
| `nexuswarps.command.edit` | everyone | Edit your own warps. |
| `nexuswarps.command.delete` | everyone | Delete your own warps. |
| `nexuswarps.limit.<n>` / `.unlimited` | – | Player warp limit (highest wins; LuckPerms meta `nexuswarps-limit` also works). |
| `nexuswarps.warp.<name>` | – | Use a server warp when `per-warp-permissions` is on. `nexuswarps.warp.*` (op) grants all. |
| `nexuswarps.admin` | op | Every node below. |
| `nexuswarps.admin.server` | op | Create/edit/delete server warps, set warp permissions, use all server warps. |
| `nexuswarps.admin.others` | op | See and use other players' private warps. |
| `nexuswarps.admin.manage` | op | Edit and delete other players' warps. |
| `nexuswarps.admin.reload` | op | `/warps reload`. |
| `nexuswarps.admin.import` | op | `/warps import essentials`. |
| `nexuswarps.bypass.cooldown` / `.delay` | op | Skip the cooldown or warm-up. |
| `nexuswarps.bypass.cost` | op | Create player warps and visit priced warps for free. |
| `nexuswarps.bypass.disabled-worlds` | op | Create player warps in disabled worlds and warp out of blocked worlds. |
| category `permission` (config.yml) | – | See and use a category's warps, when the category sets one. |

## Configuration (`config.yml`)

```yaml
warps:
  name-pattern: "[A-Za-z0-9_-]{1,16}"
  blocked-names: ["help", "?"]
  max-description-length: 64

server-warps:
  default-icon: NETHER_STAR
  per-warp-permissions: false

player-warps:
  enabled: true
  default-limit: 1
  public-by-default: true
  create-cost: 1000            # taken when a warp is created; ignored without an economy
  slots:
    prices: [5000, 12000, 25000, 50000]   # price of each extra warp slot, in order ([] = not for sale)
  count-own-visits: false
  disabled-worlds: []
  default-icon: ENDER_PEARL
  max-visit-cost: 1000         # highest price an owner may set (/warps price)

teleport:
  delay-seconds: -1            # -1 = NexusCore's default
  cooldown-seconds: 5
  cancel-on-move: true
  cancel-on-damage: true
  check-safe-destination: true
  cost: 0                      # price of warps without their own price
  blocked-from-worlds: []      # worlds players can't warp out of

default-category: general
categories:
  general: { name: "<#4F8CFF>General", icon: COMPASS, description: "Everything else" }
  shops:   { name: "<#5CE1A0>Shops", icon: EMERALD, description: "Player shops and markets" }
  farms:   { name: "<#FFB86B>Farms", icon: WHEAT, description: "Farms and resources" }
  builds:  { name: "<#7F5AF0>Builds", icon: BRICKS, description: "Bases and builds worth a visit" }
  events:  { name: "<#FF5C7A>Events", icon: FIREWORK_ROCKET, description: "Server events", staff-only: true }
  # optional per category: permission: "some.node"

menu:
  default-sort: name           # name | visits | newest

commands-behaviour:
  setwarp-creates: auto        # auto | player | server
  warp-menu-filter: all        # filter of the menu /warp opens

commands:
  warps: { enabled: true, name: "warps", aliases: ["nwarps", "pwarps"] }
  warp: { enabled: true, name: "warp", aliases: ["w"] }
  setwarp: { enabled: true, name: "setwarp", aliases: ["createwarp"] }
  delwarp: { enabled: true, name: "delwarp", aliases: ["deletewarp", "remwarp"] }
```

## Menus (`menus.yml`)

`warps` (the browser), `warp-options`, `categories` and `icon-picker`, in NexusMenus' menu format ([DESIGN.md](DESIGN.md)).
Plugin actions:

- `warps`: `cycle-filter`, `cycle-sort`, `create-warp`, `categories`. Entries use `server-warp-item` or `player-warp-item`
  (material replaced by the warp's icon) and `empty-item`. Frame placeholders: `<filter>`, `<next_filter>`, `<sort>`,
  `<next_sort>`, `<count>`, `<owned>`, `<limit>`.
- `warp-options`: `teleport`, `rename`, `set-description`, `change-icon`, `toggle-visibility`, `move-here`,
  `delete`, `set-permission`, `set-category`, `set-price`. `V` (visibility) is hidden on server warps and `K` (permission) on player warps,
  using `unavailable-item`.

- `categories`: `category-item` when browsing, `pick-item` when choosing a warp's category. Placeholders
  `<category>`, `<category_name>`, `<description>`, `<count>`, `<warp>`.

Warp placeholders: `<warp>`, `<owner>`, `<description>`, `<visits>`, `<world>`, `<x>`, `<y>`, `<z>`, `<type>`,
`<visibility>`, `<permission>`, `<click_hint>`, `<category>`, `<category_name>`, `<cost>`.

**Upgrading from 1.0.0 (Phase 1):** your existing menus.yml is kept, so the new **Categories** button (`K` in the
warps menu) and the **Category** / **Visit price** buttons (`G`, `$` in the options menu) only appear after you add
them to your layouts, or delete menus.yml to get the new default.

## Messages (`messages.yml`)

All texts, including labels for filters, sorts, warp types and visibility, are in `messages.yml`. Sections:
`warp.*`, `error.*`, `prompt.*`, `confirm.*`, `command.*`, `commands.warps.*` (usage and help).

## PlaceholderAPI

| Placeholder | Value |
|---|---|
| `%nexus_warps_total%` | Number of warps on the server |
| `%nexus_warps_server%` | Number of server warps |
| `%nexus_warps_owned%` | Player warps the player owns |
| `%nexus_warps_limit%` | The player's player-warp limit |
| `%nexus_warps_visits_<warp>%` | Visits of a warp |
## Web map (BlueMap)

With BlueMap installed, warps appear as markers in a "Warps" marker set on every map of their world, and the
map follows changes within NexusCore's `maps.refresh-seconds` (30). Settings are in the `bluemap` section of
`config.yml`: `enabled`, `label`, `default-hidden`, `player-warps` (also show public player warps), `permission-warps`, `owner-prefix`.

