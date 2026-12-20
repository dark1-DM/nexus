# NexusAdmin

The `/nexus admin` dashboard: players and their statistics, every Nexus plugin's admin tools, plugin and integration
status, database status, reloads, debug tools and the admin log, in one menu.

Requires **NexusCore** and **NexusMenus**. Every other Nexus plugin is optional: buttons of plugins that are not
installed show "not installed".

## Opening it

| Command | Permission |
|---|---|
| `/nexus admin [section]` | `nexusadmin.use` |
| `/nexus admin player <name>` | `nexusadmin.players` |
| `/nadmin [section]` (alias `/nexusadmin`) | `nexusadmin.use` |
| `/nadmin player <name>` | `nexusadmin.players` |
| `/nadmin debug` | `nexusadmin.debug` |
| `/nadmin reload` | `nexusadmin.reload` |

Sections: `economy warps crates quests origins jobs claims rewards debug players`.

`/nexus menu` (NexusMenus) stays as the small panel it was; `/nexus admin` is the full dashboard.

## What is in it

- **Players**: online players (world, ping, health, gamemode) and a search for offline players. A player's page shows
  first join, playtime, balance, origin, jobs, skill power, quests, claims, homes, streak, cosmetics and Discord link
  (all configurable), with: teleport to, bring here, inventory, ender chest, heal, kick (with reason), economy account,
  set origin, set job level, reset quests, reset rewards, list claims.
- **Economy, Warps, Crates, Quests, Origins, Jobs, Claims, Rewards**: statistics and that plugin's admin tools
  (editors, server totals, give money or keys, reset players, reload...). The economy section also gives and takes
  coins and opens the coin store editor and the purchase log when NexusStore is installed.
- **Coin store** and **Roles** (bottom row): open the NexusStore editor and the NexusPermissions roles panel.
- **Plugins**: every Nexus plugin, running or disabled, with version; click to reload one.
- **Integrations**: every integration with its state (active, disabled in config, too old, missing), version and mode.
- **Database**: type, response time, admin log size and the schema version of every plugin.
- **Admin log**: who did what, newest first; right-click to filter by player.
- **Reload everything** and **Debug tools**: TPS, MSPT, memory, chunks, entities, debug logging, and a debug report
  file (versions, plugins, integrations, database, statistics; passwords, tokens and webhook URLs masked).

## Permissions and logging

Every button is checked against a permission when it is drawn and again when it is clicked (see
[PERMISSIONS.md](PERMISSIONS.md#nexusadmin)). Buttons that run another plugin's command (give money, delete a warp)
run it **as the admin**, so that plugin's own permission applies on top and it writes its own admin log entry.

Written to the admin log: teleport, bring, inventory and ender chest views and edits, heal, kick, every command a
button runs, module reloads, reload everything, debug logging on/off and debug reports. With NexusDiscord these also
reach the staff channel.

Without `nexusadmin.player.inventory.edit` (or `.enderchest.edit`) the inventory opens as a read-only copy.

## Customising

Everything is in `menus.yml`, in the same format as every Nexus menu, plus:

```yaml
'G':
  material: LIME_DYE
  name: "<#5CE1A0>Give money"
  requires: NexusEconomy          # shows 'not-installed' when the plugin is missing
  permission: some.permission     # hidden (or 'locked') without it
  prompts: [player, amount]       # asked in chat first (messages.yml prompt.*)
  confirm: true
  action: "run:eco give {1} {2}"  # run as the admin; {target} = the player whose page is open
```

Other actions: `open:<menu>` and the built-ins `players search plugins integrations database log log:<action prefix>
reload-all toggle-debug debug-report refresh-stats teleport bring inventory enderchest heal kick`. Answers to prompts
must be one word (letters, numbers, `- _ . *`), so nothing can be added to a command. A menu with `requires:` only
opens when that plugin runs.

Any Nexus placeholder can be shown as `<ph_name>`; on a player's page it is that player's value.

## Placeholders

The dashboard statistics are also placeholders, refreshed every `stats.refresh-seconds`: `%nexus_admin_<name>%` with
`online max_players players_total tps mspt memory_used memory_max uptime worlds chunks entities version modules
plugins integrations integrations_active db_type db_ping log_entries economy_provider economy_total warps
server_warps crates quests quests_<type> origins jobs claims claim_chunks server_claims auctions kits`.
Database values are measured asynchronously; nothing in the dashboard blocks the server thread.
