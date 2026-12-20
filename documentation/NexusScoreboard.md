# NexusScoreboard

A sidebar and tab list header and footer for every player, with layouts chosen by world and permission, animations and placeholders.

Requires **NexusCore** and **NexusMenus**. Optional: **PlaceholderAPI**, **LuckPerms** (the `<rank>` token), **NexusLeaderboards** and
**NexusEconomy** (their placeholders, used in the default layout).

**TAB overlap**: if the TAB plugin is installed the server prints a warning on start. Two plugins writing the sidebar fight each other;
turn off `sidebar.enabled` or `tab.enabled` here, or the matching feature in TAB.

## Layouts

`layouts.yml` holds the layouts. The one with the highest `priority` whose `worlds` list (empty = all) and `permission` (empty = none)
fit the player is used; if none fits, `default-layout` from config.yml; if that is missing the player gets nothing.

```yaml
layouts:
  nether:
    priority: 10
    worlds: [world_nether]
    title: "<red><bold>NETHER"
    lines: ["<gray>Online <white><online>"]
```

- `title`: one text, or a list of frames cycled every `title-interval` ticks.
- `lines`: up to `max-lines` (15) lines. Blank lines are fine.
- `header` and `footer`: lists, one line each, for the tab list.
- Tokens: `<player> <online> <max> <world> <ping> <rank> <playtime>`. Any `%placeholder%` works, `%nexus_...%` without PlaceholderAPI.
- `{anim:name}` inserts the current frame of an animation from the `animations:` block (`interval` ticks per frame, `frames` list).

A line whose `%nexus_...%` placeholder has no answer (for example the balance line without NexusEconomy) is left out; `skip-unresolved-lines: false` shows the raw text instead.

Boards are checked every `update-ticks` (5 to 100); animation speed cannot be finer than that. Only lines that changed are resent.
`disabled-worlds` turns the plugin off in those worlds.

## Players

`/sb` (aliases `board`, `nexusboard`) opens a menu with two switches; `/sb toggle [sidebar|tab]` does the same by command. The choice is saved
in `sb_prefs` and survives restarts. `/sb layouts` and `/sb which <player>` (admin) show the layouts and which one a player gets;
`/sb reload` reloads config.yml, layouts.yml and messages.yml. A broken layouts.yml is reported and the old layouts stay.

The command is not called `/scoreboard` because that name belongs to the vanilla command.

## Permissions

`nexusscoreboard.use` (true), `nexusscoreboard.admin` (op) with `.admin.reload .layouts .others`. Layout permissions are whatever nodes you write in layouts.yml.

## Checked on a live server

Paper 26.3 with a Mineflayer bot: the sidebar shows the lines with filled-in tokens and Leaderboards numbers, the tab header and footer animate
and update, `/sb` and its menu switch the sidebar off and on, and the switch survives a server restart.

## Not verified yet

How it looks on a real screen (only the packets were read), per-world and per-permission layouts on a live server (unit-tested only), the TAB
warning with TAB installed, and Bedrock clients.
