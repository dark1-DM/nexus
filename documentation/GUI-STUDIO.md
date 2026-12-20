# GUI Studio

GUI Studio lets an administrator change how a Nexus menu looks from inside the game: its title, size and buttons. It is
part of NexusMenus and works for every menu that a plugin defines in its `menus.yml`, with no change to that plugin.

This page describes what exists today (the first slice) and what is planned. The plan is in `ROADMAP-3.0.md`.

## Using it

| Command | What it does |
|---|---|
| `/nexus gui` | Opens the list of plugins that have editable menus. |
| `/nexus gui <plugin> <menu>` | Opens the editor for one menu. `<menu>` is the path in menus.yml (`menus.homes`) or its last part (`homes`) when that is unique in the plugin. |
| `/nexus gui restore <plugin> <menu>` | Brings back the newest backup of a menu's customisation. |
| `/nexus gui export <plugin> <menu>` | Writes the saved customisation to `plugins/NexusMenus/exports/<Plugin>.<menu>.yml`. |
| `/nexus gui import <file>` | Reads a file from the `exports` folder (tab completes the names) into the menu it names. The previous version is backed up. |

Permission: `nexus.menus.studio` (default: op).

Workflow: plugin list, then menu list, then the editor. The editor draws the menu slot by slot. Click a slot to open the
button editor, where you can change the icon, name, lore, glow, custom model data, permission and action, or remove the
button. The bottom row has undo, redo, title, row count, backups (menus of up to five rows) or scroll (six rows), reset, save and close. The backups list shows earlier saved versions; picking one loads it into the draft, and it only takes effect when you save.

- Nothing is written until you press Save. Leaving the editor keeps unsaved work for the rest of the session; it is
  dropped when you log out.
- Players see a saved change the next time they open the menu.
- Slots drawn by the plugin itself (the list area of a paginated menu, for example) are marked and cannot be edited, and
  a row count that would cut such slots off is refused.
- Text accepts MiniMessage. Actions are `close`, `back`, `refresh`, `previous-page`, `next-page`, `command:<command>`
  or the action name a plugin defines for that button.

## Conditions and sounds

Every menu button (not only customised ones) accepts two options in `menus.yml`; the editor sets them for you:

- `sound: <name>`: played when the button is clicked, instead of the shared click sound. A NexusCore sound name
  (`success`) or a Minecraft sound key.
- `visible-if:` a list of up to five rules; the button is shown only when all pass. A button that fails shows its
  `locked` item if it has one, otherwise nothing. A rule that cannot be read fails, so a typo hides a button instead of
  showing it.
  - `permission:<node>` and `!permission:<node>`
  - `placeholder:<text> <op> <value>` with `==`, `!=`, `>=`, `<=`, `>`, `<`. The text may contain `%nexus_...%` or
    PlaceholderAPI placeholders. Numbers compare as numbers; other values compare as text (only `==` and `!=`).

## How it is stored

The plugin's own `menus.yml` is never touched. Customisations live in separate files:

```
plugins/NexusMenus/customizations/<Plugin>/<menu path>.yml
plugins/NexusMenus/backups/<Plugin>/<menu path>/<timestamp>.yml     (newest 10 kept)
```

```yaml
schema: 1
menu: menus.homes
title: "<gold>Your homes"
rows: 4
slots:
  13:
    material: DIAMOND
    name: "<aqua>Spawn"
    lore: ["<gray>Go to spawn"]
    action: "command:spawn"
  20:
    remove: true
```

Because the layers are separate, a plugin update that changes its `menus.yml` does not overwrite a customisation, and
deleting the customisation file restores the plugin's own menu.

Safety rules in the store:

- Every file is validated when loaded. A file with an unknown key, a bad material, an out-of-range slot, a newer
  `schema` than NexusMenus knows, or broken YAML is reported in the console and in `/nexus gui`, and ignored. The menu
  then uses the plugin's own layout. The file stays where it is so it can be fixed.
- Saves write a temporary file and move it into place, so a crash cannot leave half a file. The previous file is copied
  to `backups/` first. The text is read back and validated before it replaces anything.
- Plugin and menu names are checked before they become file names (no separators, no `..`).
- File access runs off the main thread (saves, resets and restores).

## For plugin developers

A menu is found when it is a section of the plugin's `menus.yml` (loaded through `NexusAPI.configs()`) with a `layout`
or `layout-preset`, and the plugin builds it with `MenuTemplate.from(section)`. That is the case for every Nexus plugin,
so nothing has to be registered. A plugin that does not want a menu edited calls
`NexusMenus.get().studioRegistry().hide(pluginName, "menus.secret")`.

Rules that keep a menu editable:

- Fill dynamic slots with a layout character that has no entry under `items` (the usual `.`). Studio treats those as
  plugin content.
- Handle buttons by action name through the `handlers` map of `MenuTemplate.apply`. A button that an administrator
  re-creates keeps its action name and so keeps working.

Classes (package `dev.nexus.menus.studio`): `MenuCustomization` (immutable, validated model and the code that lays it
over a menu), `MenuCustomizationStore` (files, backups, restore), `MenuRegistry` (discovery), `StudioSession` (draft and
undo history), and the four menus.

`MenuTemplate.preview(section, customization)`, `staticItems()` and `contentSlots()` expose what the editor needs and are
usable by other tools, for example a future web panel.

## Not done yet

Drag and drop, animations, pagination settings, reusable components and templates, live preview
beyond the canvas, per-language titles, and an API for plugins to declare editable properties
beyond the layout. See `ROADMAP-3.0.md`.
