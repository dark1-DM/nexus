# NexusPermissions

Groups, tracks, per-player permissions and meta, with optional synchronisation between servers that share one MySQL or
MariaDB database. Provides Vault permission and chat meta, PlaceholderAPI values and Core meta. Requires **NexusCore**
and **NexusMenus**. Vault and PlaceholderAPI are optional.

## Installing

Put `NexusPermissions-<version>.jar` in `plugins/` and restart. Data is stored in the shared Nexus database
(tables perm_groups, perm_nodes, perm_users, perm_tracks and perm_changes, with the Core table prefix).

## Settings (`config.yml`)

- `server-name`: this server's name (lowercase letters, digits, `-`, `_`); it must differ on every server sharing a
  database. Nodes can be limited to one server: `/perms user Steve permission set fly.use server=lobby`.
- `default-group`: everyone is in it; it is created on first start and cannot be deleted.
- `network.sync`: `auto` (sync when the database is MySQL), `on`, `off`; `network.interval-ticks` (default 20, minimum 5).
  With MySQL, changes made on one server reach the others in about a second. With SQLite, data stays on this server.
- `login.deny-on-error`: refuse the login when permissions cannot be loaded (recommended on networks).
- `commands.perms`, `commands.roles`: name and aliases (`/perms`, `/nperms`, `/np`; `/roles`, `/nroles`, `/ranks`).

## Roles panel

`/roles` (aliases `/nroles`, `/ranks`) opens an editor for groups that needs no permission nodes typed by hand.
Groups are called roles here. Everything is a button; the texts are in `menus.yml`.

- **Roles list:** every role strongest first, with weight, prefix, what it inherits, how many permissions it has and
  how many members are online. *New role* offers the templates from `roles.yml` or a blank role, then asks for a name.
  *Find a player* opens one player's own permissions.
- **A role:** *Permissions*, *Prefix*, *Prefix color*, *Inherits*, *Members*, *Weight*, *Display name*, *Icon* (the item
  in your hand) and *Delete role* (asks first, the default role cannot be deleted).
- **Permissions:** pick a plugin (the part before the first dot), then click a permission to cycle it
  allowed, denied, not set. *Everything of <plugin>* sets the wildcard `plugin.*`. Descriptions come from the plugins.
  A permission the role only gets through inheritance says so. The search button filters plugins and permissions.
- **Prefix color:** twelve colors and a custom hex color. The prefix text is kept and written again in the new color.
- **Inherits:** click a role to inherit it or to stop. Loops are refused.
- **Members:** online players with the role; click one to remove them (asks first). *Add an online player* picks from
  a list, *Add by name* also works for offline players who have joined before. Offline members are not listed.

Quick commands: `/roles create <name> [template]`, `/roles templates`, `/roles edit <role>`, `/roles give <player> <role>`,
`/roles remove <player> <role>`. The commands work from the console, except `edit`.

Templates (`roles.yml`) set the weight, chat prefix, icon and a list of permissions. The shipped ones are owner, admin,
moderator, helper, vip and member. A permission list entry `@admin` stands for every `<plugin>.admin` permission of the
installed Nexus plugins, `-node` denies one. Edit the file freely; `/perms reload` reads it again.

Every change is written to the same tables as `/perms`, synced to other servers and recorded in the admin log
(`perms.role...`). The panel needs `nexusperms.command.roles`; creating and deleting needs `nexusperms.command.group`,
changing members `nexusperms.command.user`. Role icons are stored as the group's `meta.icon` node.

## Commands


| Subcommand | Permission |
|---|---|
| `info`, `groups`, `tracks`, `group <g> info`, `user <p> info\|check`, `check` | `nexusperms.command.view` |
| `creategroup`, `deletegroup`, `group ...` edits | `nexusperms.command.group` |
| `user ...` edits | `nexusperms.command.user` |
| `createtrack`, `deletetrack`, `track ...` | `nexusperms.command.track` |
| `promote`, `demote` | `nexusperms.command.promote` |
| `editor` (`gui`, `menu`) | `nexusperms.command.editor` |
| `/roles ...` | `nexusperms.command.roles` |
| `sync` | `nexusperms.command.sync` |
| `export`, `import` (LuckPerms export or own export) | `nexusperms.command.export`, `.import` |
| `reload` | `nexusperms.command.reload` |

`nexusperms.admin` grants all of the above; `nexusperms.command.use` allows `/perms` at all.

## Status

Tests: 40 (12 of them for the roles panel). Real servers: Stage 4 live suite 33/33 on two servers. This is the only Nexus plugin with a recorded
two-server result. Not tested: Bedrock, more than two servers, a database outage during login.
