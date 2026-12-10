# NexusPermissions

Groups, tracks, per-player permissions and meta, with optional synchronisation between servers that share one MySQL or
MariaDB database. Provides Vault permission and chat meta, PlaceholderAPI values and Core meta. Requires **NexusCore**
and **NexusMenus**. Vault and PlaceholderAPI are optional.

## Installing

Put `NexusPermissions-<version>.jar` in `plugins/` and restart. Data is stored in the shared Nexus database
(tables `nexus_perm_groups`, `perm_nodes`, `perm_users`, `perm_tracks`, `perm_changes`, with the Core prefix).

## Settings (`config.yml`)

- `server-name`: this server's name (lowercase letters, digits, `-`, `_`); it must differ on every server sharing a
  database. Nodes can be limited to one server: `/perms user Steve permission set fly.use server=lobby`.
- `default-group`: everyone is in it; it is created on first start and cannot be deleted.
- `network.sync`: `auto` (sync when the database is MySQL), `on`, `off`; `network.interval-ticks` (default 20, minimum 5).
  With MySQL, changes made on one server reach the others in about a second. With SQLite, data stays on this server.
- `login.deny-on-error`: refuse the login when permissions cannot be loaded (recommended on networks).
- `commands.perms`: name and aliases (`/perms`, `/nperms`, `/np`).

## Commands

| Subcommand | Permission |
|---|---|
| `info`, `groups`, `tracks`, `group <g> info`, `user <p> info\|check`, `check` | `nexusperms.command.view` |
| `creategroup`, `deletegroup`, `group ...` edits | `nexusperms.command.group` |
| `user ...` edits | `nexusperms.command.user` |
| `createtrack`, `deletetrack`, `track ...` | `nexusperms.command.track` |
| `promote`, `demote` | `nexusperms.command.promote` |
| `editor` (`gui`, `menu`) | `nexusperms.command.editor` |
| `sync` | `nexusperms.command.sync` |
| `export`, `import` (LuckPerms export or own export) | `nexusperms.command.export`, `.import` |
| `reload` | `nexusperms.command.reload` |

`nexusperms.admin` grants all of the above; `nexusperms.command.use` allows `/perms` at all.

## Status

Tests: 28. Real servers: Stage 4 live suite 33/33 on two servers. This is the only Nexus plugin with a recorded
two-server result. Not tested: Bedrock, more than two servers, a database outage during login.
