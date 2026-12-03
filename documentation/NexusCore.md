# NexusCore

NexusCore is the foundation of Nexus. On its own it adds the `/nexus` commands, player profile tracking,
the admin log and integration detection; everything else is shared infrastructure that the other Nexus plugins use.
See [DESIGN.md](DESIGN.md) for the design language every Nexus plugin follows.

## Features

- **Shared API** – `Nexus.api()` (also registered with Bukkit's ServicesManager).
- **Database** – one HikariCP connection pool for all Nexus plugins. SQLite by default, MySQL/MariaDB optional.
  Tables use a configurable prefix (`nexus_`). Versioned schema migrations run in transactions.
  All queries run on a dedicated thread pool, never on the main thread.
- **Configuration** – every Nexus YAML file is created from built-in defaults, and new options added in updates
  are merged into existing files without touching your values. A YAML typo falls back to defaults and is logged
  instead of breaking the server.
- **Messages** – MiniMessage (`<red>`, `<gradient:#7F5AF0:#4F8CFF>`), hex (`&#7F5AF0`) and legacy (`&a`) in the
  same string. Placeholders as `<name>` or `{name}`; player-supplied text is never interpreted as formatting.
  PlaceholderAPI placeholders work in every message. Prefix a line with `[actionbar]` or `[title] Title | Subtitle`.
  Set a message to `""` to turn it off.
- **Player data** – first join, last seen, total playtime and Java/Bedrock platform for every player, loaded before
  the player finishes joining and saved on quit and on an autosave timer. A namespaced key/value store lets other
  Nexus plugins keep small per-player values.
- **Permissions** – rename any node, numeric limits (`prefix.N`, `prefix.unlimited`, LuckPerms meta).
- **Economy** – Vault wrapper that is safe with no economy installed, validates amounts, and refunds failed transfers.
- **Placeholders** – one PlaceholderAPI expansion `%nexus_<module>_<value>%` for every Nexus plugin.
- **Teleports** – warm-up with countdown, cancel on move/damage, unsafe-destination check, bypass permission,
  sounds, and a hook that lets plugins such as NexusCombat block teleports.
- **Menus** – the GUI framework, theme (`menus.yml`) and the `/nexus` admin panel moved to the separate
  **NexusMenus** plugin in Phase 1. See [NexusMenus.md](NexusMenus.md). Every Nexus plugin with menus needs both JARs.
- **Command framework** – sub-commands with permissions, usage and descriptions from messages, argument
  validation (numbers, ranges, online players), player-only checks, help and tab completion. Command names and
  aliases are set in each plugin's config.
- **Sounds** – named sounds (`menu-open`, `click`, `success`, `error`, `confirm`, `purchase`, `reward-claim`,
  `teleport-*`) configured once in `config.yml` and used by every plugin and by `[sound]` message lines.
- **Chat input** – "type the new name in chat" prompts with cancel words and timeouts.
- **Cooldowns** – in memory, or persistent across restarts (`nexus_cooldowns`, loaded before join).
- **Integrations** – 31 known plugins are detected at startup with their version (see [INTEGRATIONS.md](INTEGRATIONS.md)).
  Each one is `auto`, `true` (warn when missing) or `false` in `integrations.yml`, with a minimum version per plugin.
- **Languages** – `language: de` loads optional `lang/messages_de.yml` files next to any plugin's messages.yml (only the
  keys you translate); `per-player-language: true` uses each player's client language when a translation exists.
- **Admin log** – admin actions from every Nexus plugin are stored in `nexus_admin_log` (and printed to the console);
  `/nexus log` shows them. Secrets are masked before anything is logged.
- **Progress events** – one listener turns block breaks, kills, crafting, fishing, smelting, enchanting, breeding,
  taming, eating and damage into a shared `NexusProgressEvent` that Skills, Jobs and Quests use. Blocks placed by
  players are remembered in the chunk so re-breaking them earns nothing.
- **Versions** – checks Java 25 and the Minecraft version at startup, an API version other plugins can require, and an
  optional (off by default) update check that only logs.
- **Secret masking** – passwords, tokens, webhook URLs and URL credentials are replaced with `****` in every Nexus log
  line and exception message.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/nexus` | `nexus.command.menu` | Opens the admin panel (needs NexusMenus). Without the permission, without NexusMenus, or from the console, shows help. Aliases: `/nexuscore`, `/ncore` (configurable). |
| `/nexus help` | `nexus.command.help` | Command list. |
| `/nexus menu [modules]` | `nexus.command.menu` | Opens the admin panel or its modules page (added by NexusMenus). |
| `/nexus info` | `nexus.command.info` | Version, Java/Minecraft/API versions, storage type, economy, modules and active integrations. |
| `/nexus modules [list]` | `nexus.command.modules` | Installed Nexus plugins (GUI for players, chat list with `list` or from the console). |
| `/nexus reload [module\|all]` | `nexus.command.reload` | Reload NexusCore and all modules, or one module. |
| `/nexus player <name>` | `nexus.command.player` | First join, last seen, playtime and platform of any player who has joined. |
| `/nexus debug [plugin] [on\|off]` | `nexus.command.debug` | Toggle debug logging for everything or for one Nexus plugin. |
| `/nexus integrations [all]` | `nexus.command.integrations` | Detected plugins, versions and state (active, disabled, outdated). `all` also lists missing ones. Alias `hooks`. |
| `/nexus log [player] [count]` | `nexus.command.log` | Recent admin actions, optionally for one player. Alias `audit`. |

## Admin panel

`/nexus` opens a GUI with the NexusCore status (version, storage, economy, modules, players), integration status,
a **Modules** submenu (click a module to reload it after confirming), **Reload everything** (with confirmation) and
a **Debug logging** toggle. Every button checks the matching permission. The panel belongs to NexusMenus; its layout is in
`plugins/NexusMenus/menus.yml` → `menus.admin` and `menus.modules`.

## Placeholders

Requires PlaceholderAPI. Other Nexus plugins add their own under the same `%nexus_…%` identifier.

| Placeholder | Value |
|---|---|
| `%nexus_core_name%` | Player name |
| `%nexus_core_playtime%` | Total playtime in seconds |
| `%nexus_core_playtime_formatted%` | e.g. `2d 4h 13m` |
| `%nexus_core_first_join%` | First join date (`formats.date`) |
| `%nexus_core_bedrock%` | `true` for Bedrock (Floodgate) players |
| `%nexus_core_balance%` / `%nexus_core_balance_formatted%` | Vault balance |
| `%nexus_core_modules%` | Number of Nexus plugins loaded |

## Configuration

`plugins/NexusCore/config.yml` (defaults shown):

```yaml
debug: false

language: "en"
per-player-language: false

versions:
  supported-minecraft: ["26.3"]
  update-check:
    enabled: false            # only logs when a newer version exists; never downloads anything
    url: ""                   # https only
    interval-hours: 12

progress:
  track-placed-blocks: true
  max-tracked-per-chunk: 4096
  disabled-types: []          # e.g. [DAMAGE_DEALT, CONSUME]

admin-log:
  console: true

database:
  type: sqlite                # sqlite | mysql (also MariaDB). Needs a restart to change.
  table-prefix: "nexus_"
  sqlite:
    file: "data/nexus.db"
  mysql:
    host: "localhost"
    port: 3306
    database: "nexus"
    username: "root"
    password: ""
    parameters: "useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"
  pool:
    maximum-pool-size: 10
    connection-timeout-ms: 10000
    max-lifetime-ms: 1800000

player-data:
  autosave-interval-seconds: 300

economy:
  use-provider-format: true
  format: "#,##0.00"
  currency-symbol: "$"

teleport:
  default-delay-seconds: 3
  cancel-on-move: true
  cancel-on-damage: true
  check-safe-destination: true
  bypass-delay-permission: "nexus.teleport.bypass-delay"

sounds:                       # "sound.key|volume|pitch"; "" silences one; enabled: false silences all
  enabled: true
  menu-open: "block.chest.open|0.4|1.4"
  click: "ui.button.click|0.4|1.0"
  success: "entity.experience_orb.pickup|0.6|1.2"
  error: "block.note_block.bass|0.7|0.6"
  confirm: "block.note_block.pling|0.6|1.6"
  purchase: "entity.villager.yes|0.6|1.0"
  reward-claim: "entity.player.levelup|0.6|1.4"
  teleport-countdown: "block.note_block.hat|0.6|1.4"
  teleport-success: "entity.enderman.teleport|0.8|1.0"
  teleport-cancelled: "block.note_block.bass|0.8|0.6"

commands:                     # name/aliases need a restart to change
  nexus:
    enabled: true
    name: "nexus"
    aliases: ["nexuscore", "ncore"]

command-conflicts:            # another plugin (e.g. EssentialsX) already uses /kit, /sell, /home...
  take-over: true             # Nexus gets the plain name; theirs stays as /essentials:kit
  leave-to-others: []         # e.g. ["warp"] keeps EssentialsX's /warp; Nexus's is then /nexuswarps:warp

chat-input:
  cancel-words: ["cancel", "stop"]
  timeout-seconds: 30

formats:
  date: "yyyy-MM-dd"
  date-time: "yyyy-MM-dd HH:mm"

permission-overrides: {}
```

Older config files that still have an `integrations:` section with `false` values keep working: those hooks stay off.
The `gui:` section moved to NexusMenus' config.yml.

### integrations.yml

Lists all 31 known plugins (see [INTEGRATIONS.md](INTEGRATIONS.md)), each `auto` by default:

```yaml
integrations:
  Vault: auto             # also matches VaultUnlocked
  LuckPerms: true         # warn at startup if it is missing
  DiscordSRV: false       # never hook it
  WorldGuard:
    mode: auto
    min-version: "7.0.9"
```

### Translations

Create `plugins/<Plugin>/lang/messages_<code>.yml` with only the keys you want to translate, for example
`plugins/NexusHomes/lang/messages_de.yml`, and set `language: "de"`. Missing keys fall back to messages.yml.

### Running next to EssentialsX

EssentialsX also registers `/kit`, `/home`, `/sethome`, `/delhome`, `/warp`, `/setwarp`, `/delwarp`, `/sell` and
`/worth`. With `command-conflicts.take-over: true` (the default) the Nexus command wins once the server has loaded and
the console logs one line per name it took, for example
`/kit now runs NexusKits instead of Essentials (theirs is still /essentials:kit)`. Vanilla commands are never replaced.
EssentialsX's economy works with Nexus through Vault.

### MySQL example

```yaml
database:
  type: mysql
  table-prefix: "smp_"
  mysql:
    host: "db.example.net"
    port: 3306
    database: "minecraft"
    username: "nexus"
    password: "change-me"
```

### Messages

`plugins/NexusCore/messages.yml` holds the shared texts (no permission, teleport countdown, chat prompts,
time units, command usage/help format, `/nexus` output). Add a `[sound] <name>` line to any message to play a
sound with it. Examples:

```yaml
prefix: "<gradient:#7F5AF0:#4F8CFF><bold>NEXUS</bold></gradient> <dark_gray>»</dark_gray> "
teleport:
  countdown: "[actionbar] <gray>Teleporting in <#4F8CFF><seconds>s</#4F8CFF>..."
  cancelled-move: "<prefix><red>Teleport cancelled because you moved."
general:
  on-cooldown: "&cPlease wait &f{time}&c."     # legacy codes work too
```

## Storage

Tables created by NexusCore (with the default prefix):

| Table | Purpose |
|---|---|
| `nexus_schema_versions` | Migration version per plugin |
| `nexus_players` | uuid, name, first join, last seen, playtime, Bedrock flag |
| `nexus_player_data` | Namespaced per-player key/value data for Nexus plugins |
| `nexus_cooldowns` | Persistent cooldowns (expired rows are purged) |
| `nexus_admin_log` | Admin actions: time, plugin, actor, action, target, details (masked) |

Placed-block tracking for progress events is stored in each chunk's data, not the database.

### Config files with mistakes

If a Nexus YAML file has a syntax error, the console shows one line with the file, line and column, for example
`Invalid YAML in config.yml (line 122, column 1: ...)`. At start-up the plugin then uses its built-in defaults; on a
reload it keeps the settings it already had, so a typo never resets a running server. `/nexus reload` names the
broken files (`Reloaded NexusWarps, but these files have errors and kept their previous settings: config.yml (...)`).

### Web map markers

With BlueMap installed, Warps, Spawn and Claims put markers on the web map (each has a `bluemap` section in its own
config). `maps.refresh-seconds` (30) is how often the markers follow changes; only changed marker sets are rewritten.

## Performance notes

- No database access on the main thread during play; player profiles load during the async pre-login phase. Shared
  data (warps, claims, accounts, auction listings, shop stock) is read once while each plugin enables, before players
  can join.
- Measured with 40 players on the test server (`testing/ingame/p1.js`): 20 TPS, about 30 ms per tick on 4 shared
  cores, no database or network call in 284 samples of the main thread, and Nexus code in about 1% of them (the rest
  was the server's own chunk and entity ticking).
- Movement checks for teleport warm-ups return immediately when nobody is warming up.
- Progress types in `progress.disabled-types` are skipped before any event is created; placed-block lookups are one chunk-data read.
- SQLite runs in WAL mode with a single writer connection to avoid lock errors.
