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

| Role | What it adds over a normal player |
|---|---|
| owner | every `<plugin>.admin`, plus everything the roles below have |
| admin | the admin dashboard, moderation, the store, and the admin node of the gameplay and world plugins; no `/eco`, bank, permissions or plugin management |
| moderator | moderation, social spy, player teleport and inventory viewing, kicking, graves, anti-exploit alerts |
| helper | staff chat, moderation history and reports, warnings |
| vip | chat colors, the VIP kit and daily reward, 6 homes, 3 warps, 5 claims, 128 chunks, 10 auction listings, 5 mounts, 8 pets |
| member | nothing; player features are on by default |

The limits assume the shipped defaults in each plugin's `config.yml`; raise them if you raised those. An existing
`roles.yml` is never overwritten: delete it (or rename it) and run `/perms reload` to get these templates. Roles that
were already created keep their permissions.

Every change is written to the same tables as `/perms`, synced to other servers and recorded in the admin log
(`perms.role...`). The panel needs `nexusperms.command.roles`; creating and deleting needs `nexusperms.command.group`,
changing members `nexusperms.command.user`. Role icons are stored as the group's `meta.icon` node.

## Escalation guard

Whoever holds `nexusperms.command.roles`, `nexusperms.command.group` or `nexusperms.command.user` can change what
players are allowed to do. Without a check that includes giving themselves every permission. With
`roles.escalation-guard: true` (the default) the roles panel, `/roles`, `/perms` and the `/perms` editor apply the same rules
to everyone who is not an operator, does not hold `nexusperms.admin` and is not the console:

- A permission can only be **allowed** if the editor has it themselves, on a group or on a player, permanent or temporary.
  The command or menu says so and changes nothing.
- `*` and every `nexusperms.*` node can only be allowed by operators and holders of `nexusperms.admin`.
- A template is created only if every permission in it passes. Otherwise nothing is created and the refused permissions
  are listed.
- A group can only be given to a player (`parent add`, `addtemp`, `set`, a track promotion) or inherited by another group
  if every permission it allows passes. Inherited permissions and permissions limited to a single world count.
- Denying a permission is never limited, it only takes something away. Taking a denial away (the third click of the
  picker, `permission unset` on a denial, or the right-click removal in the editor) is checked like allowing it, because a
  parent role may allow the permission and the denial was what stopped it.
- A **weight** decides which group wins when two disagree, so a group can only be created with, or moved to, a weight up
  to that of the editor's own strongest group, and a group that is already heavier can't be moved at all.
- `/perms import` replaces groups and users wholesale and is limited to operators and `nexusperms.admin` holders.

The command and the editor use the same checks, so they give the same answers. Not covered: removing a parent group or
deleting a group (which can lift denials set there), and prefixes, suffixes and meta values, which grant nothing.
Operators and `nexusperms.admin` holders are not limited at all. Set `roles.escalation-guard: false` to switch the guard off.

Servers that gave `nexusperms.command.roles` to non-administrators will see refusals after updating: either give those
people `nexusperms.admin`, give them the permissions they should be allowed to hand out, or turn the guard off.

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

Tests: 46 (18 of them for the roles panel). Real servers: Stage 4 live suite 33/33 on two servers. This is the only Nexus plugin with a recorded
two-server result. Not tested: Bedrock, more than two servers, a database outage during login.
