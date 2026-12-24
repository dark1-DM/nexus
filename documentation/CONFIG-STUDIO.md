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

## Control Center and presets

`/nexus control` is the one entry point: **Settings** (the editor above), **Presets**, **Roll back last preset** and
**Menu layouts** (GUI Studio). It needs the same permission, `nexus.menus.config`.

A preset is a named group of setting values. Three ship with NexusMenus:

| Preset | Idea |
|---|---|
| Casual | roomy limits, free and quick teleports, cheap land with a full refund, no upkeep |
| Standard | the values Nexus ships with, to go back to the recommended setup |
| Hardcore | tight limits, teleports that cost money and time, expensive land with upkeep |

Picking a preset shows a preview first: every setting it lists, the value now and the value it would set. Settings the
owner changed from the default are marked. Nothing is written until a button is confirmed:

- **Apply, keep my values** changes only settings that still have their default value. Values the owner set stay.
- **Apply and replace my values** (shown only when there are such values) replaces them too and says how many.
- Settings of plugins that are not installed, and values the setting does not allow, are listed as skipped and never
  written.

Every value goes through the same checks, backups and reloads as a single edit. What a preset replaced is remembered in
`plugins/NexusMenus/preset-history.yml` (last 10 applications, setting names and old values only). **Roll back last
preset** puts those values back, including ones the owner had set. If a write fails halfway, the changes made so far stay
recorded and can be rolled back.

Owners can add presets as files in `plugins/NexusMenus/presets/<name>.yml`; a file with a shipped name replaces that
preset. Names use a-z, 0-9, `-` and `_`.

```yaml
name: "Friendly survival"
description: "Shown under the name in the menu."
settings:
  - { plugin: NexusHomes, key: homes.default-limit, value: 4 }
  - { plugin: NexusClaims, key: upkeep.enabled, value: false }
```

Files with YAML errors, without a name or without settings are skipped with a console warning. A unit test checks every
shipped preset against the shipped definitions and the plugins' `config.yml`, and that Standard equals the defaults.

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
- Presets only set values of settings that have a definition, so they cover the same four plugins. No per-world or
  per-role values, import or export of presets, comparison, or category reset. Backups can be undone one by one but are
  not browsable. Rollback undoes the last preset only, newest first.
- Settings are changed for this server only. Nothing is synchronised to other servers of a network.
- Tested with MockBukkit only: no live Paper server and no Bedrock client. The Bedrock form fallback of NexusMenus covers
  the menus in theory; it was not tried with these.

Undo replaces the whole file, including edits made by hand since the last change here. What it replaces is kept as
`config-backups/<Plugin>/<file>.undone.<time>.yml` (newest 20).
