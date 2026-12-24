# Configuration Studio

`/nexus config` opens an in-game editor for the settings of Nexus plugins. It changes the value in the plugin's own
`config.yml`, checks it first, keeps a backup, and reloads the plugin. Nothing is stored anywhere else: the file stays the
single source of truth and can still be edited by hand.

This is the first slice. It covers a handful of settings of four plugins and the framework to add more. See "Not built yet"
at the end.

Permission: `nexus.menus.config` (default: op). The console and anyone with the permission can change settings; the audit
log records every change (`config.set`, `config.undo`, `config.redo`).

## Using it

- `/nexus config` lists the plugins that have editable settings. `/nexus config <plugin>` opens one directly.
- Every setting is one item. The item shows what it does, what it affects, the value now, the default, the allowed values,
  an example and when the change takes effect.
- **Left click** changes it: a switch flips, a choice goes to the next option, a number or text asks in chat.
  **Right click** puts the plugin's default back.
- Refused values (wrong type, outside the range, not one of the choices) change nothing and say why.
- The search button filters by name, key, category and description.
- **Undo** and **Redo** act on the whole file, not one setting. Undo restores the file as it was before your last change;
  redo takes back an undo. A new change clears redo. Redo is kept in memory only and is lost on restart; undo survives
  because it reads the backups.

Settings available now (the menu always shows the real list):

| Plugin | Settings |
|---|---|
| NexusHomes | home limit, teleport fee, cooldown, warm-up, cancel on move, menu click action |
| NexusWarps | player warps on/off, warp limit, creation fee, highest visit price, default visit fee, cooldown, warm-up |
| NexusClaims | chunk limit, claim limit, price per chunk, refund, claim block price, upkeep on/off, upkeep per chunk and day, free chunks, grace days |
| NexusRewards | checklist menu, streak minimum, bonus per day and cap, join notice, minimum playtime, daily claims per address |

## What happens when you change a value

1. The value is checked against the setting's definition.
2. The file on disk is read. If it has YAML errors nothing is written and you are told to fix it by hand first.
3. Only the one line is changed in the text. Comments, quoting, list style and blank lines stay exactly as they were. If
   the line can't be edited that way (the key is missing from the file, for example) the file is written again by the YAML
   library, which keeps comments but may reformat other lines.
4. The result is parsed again and compared: the new value must be there and no other setting may have changed. If not,
   nothing is written.
5. The previous file is copied to `plugins/NexusMenus/config-backups/<Plugin>/`. The newest 20 are kept.
6. The new file is written to a temporary file and moved over the real one, then the plugin's file is reloaded. If the plugin
   can't load it, the previous file is put back.
7. For settings marked `reload` the plugin's module is reloaded; `live` settings need nothing more; `restart` settings tell
   you a restart is needed. The shipped definitions all use `reload`.

## Adding settings to a plugin

A plugin lists its settings in a `settings.yml` in its own jar, or the definitions are bundled in NexusMenus under
`settings/<Plugin>.yml` (the four above). A plugin's own file wins.

```yaml
file: config.yml                  # optional
settings:
  - key: homes.default-limit      # the YAML path; a list is used because a key with dots would be read as a path
    name: Home limit
    category: Limits
    type: whole                   # switch, whole, decimal, text or choice
    min: 0                        # numbers
    max: 1000
    options: [options, teleport]  # choice only
    max-length: 64                # text only (default 64)
    example: 5
    description: How many homes a player can set without a permission.
    effect: What changes in the game.
    apply: reload                 # live, reload or restart (default reload)
```

A definition is skipped, with a warning in the console, when: the key is not in the plugin's bundled `config.yml`, the
default does not have the declared type or lies outside the range, a name or description is missing, a choice lacks the
default among its options, the key is defined twice, or the key looks like a credential (password, secret, token, api key).
A unit test checks every shipped definition against the real `config.yml` of its plugin, so a renamed key fails the build.

## Limits of this slice

- Only plain values: switches, numbers, text and a fixed choice. Lists, maps, materials, sounds and permissions need their
  own pickers and are not editable yet.
- Definitions have no declared dependencies or conflicts between settings. The `effect` text carries that information.
- No presets, per-world or per-role values, import or export, comparison, or category reset. Backups can be undone one by
  one but are not browsable.
- Settings are changed for this server only. Nothing is synchronised to other servers of a network.
- Tested with MockBukkit only: no live Paper server and no Bedrock client. The Bedrock form fallback of NexusMenus covers
  the menus in theory; it was not tried with these.

Undo replaces the whole file, including edits made by hand since the last change here. What it replaces is kept as
`config-backups/<Plugin>/<file>.undone.<time>.yml` (newest 20).
