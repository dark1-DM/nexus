# NexusMenus

NexusMenus is the shared menu framework of Nexus. It was split out of NexusCore in Phase 1 so the GUI code, theme and
Bedrock support can be updated on their own. It provides:

- the menu engine every Nexus plugin uses (YAML layouts, presets, pagination, back navigation, confirm menus, icon
  picker, per-menu permissions, open/click sounds, anti-spam, live refresh);
- the Nexus theme in `menus.yml` (dark panes, purple `#7F5AF0` and blue `#4F8CFF` accents);
- the `/nexus` admin panel and its modules page;
- **GUI Studio** (`/nexus gui`): an in-game editor for the title, size and buttons of any menu, stored apart from the
  plugin's own files (`GUI-STUDIO.md`);
- an optional **Bedrock form view**: Bedrock players (Floodgate) can get native forms instead of chest menus.

Install it next to NexusCore. Every Nexus plugin that has menus lists it as a dependency.

## Requirements

| | |
|---|---|
| Depends on | NexusCore |
| Optional | floodgate (only for Bedrock forms) |

## Commands and permissions

| Command / permission | Description |
|---|---|
| `/nexus` and `/nexus menu` (`nexus.command.menu`) | Opens the admin panel. |
| `/nexus menu modules` (`nexus.command.menu` + `nexus.command.modules`) | Opens the modules page directly. |
| `/nexus gui` (`nexus.menus.studio`, default op) | GUI Studio: edit any plugin menu in game. See `GUI-STUDIO.md`. |
| `/nexus config [plugin]` (`nexus.menus.config`, default op) | Configuration Studio: change plugin settings in game, with validation, backups and undo. See `CONFIG-STUDIO.md`. |
| `/nexus control` (`nexus.menus.config`, default op) | Control Center: settings, presets with preview and rollback, and GUI Studio in one menu. See `CONFIG-STUDIO.md`. |
| `nexus.menus.bedrock-chest` (default false) | A Bedrock player with this permission always gets chest menus. |

## Chest menus and Bedrock

Every Nexus menu is a normal chest inventory and every action works with a single tap (left click). Nexus never
requires right-click, shift-click or dragging, so Bedrock players on Geyser can use every menu as it is. One listener
blocks every way of moving items into or out of a menu (clicks, shift-clicks, number keys, double-click collect, drags).

### Native forms (optional)

With `bedrock.forms: true` and Floodgate installed, Bedrock players get forms instead:

- **List menus** (homes, warps, shop, kits…) become a button list. Every item with a click action is a button, in slot
  order, labelled with its name and first lore line. Items without an action are shown as text above the buttons.
- **Buttons with a second action** (right or shift click in the chest menu) open a small form first that asks which
  is meant. A menu declares these with `MenuItem.clicks`; the texts are under `bedrock.click-buttons`.
- **Confirm menus** become a yes/no dialog.
- **Chat prompts** ("type the new name in chat") become a text-field form. An empty answer cancels.
- Pressing a button runs exactly the same action as a chest click, so permissions, prices, cooldowns and confirmations
  are unchanged. If the action opened another menu, that menu's form is shown; if it only refreshed the menu (paging,
  toggles), the refreshed form is shown again.

Menus listed in `bedrock.chest-only` (by id, the class name without "Menu", lower case: `homes`, `warps`, `crate`…)
and players with `nexus.menus.bedrock-chest` keep chest menus. Without Floodgate the option does nothing and is logged
once.

**Status:** tested live in Phase 6 with a scripted Bedrock client through Geyser 2.12.1 and Floodgate 2.2.5
(`testing/bedrock/b1.js`): chest menus with taps only, and the form view (buttons, refreshed forms after toggles,
yes/no dialogs, text fields for chat prompts, closing a form). Form text uses the 16 Bedrock colours: Nexus's hex
colours are rounded to the nearest one, because Bedrock would show a Java hex code as the wrong colour. This has not
been tried on a phone or console by a person; the scripted client speaks the same protocol (Bedrock 1.26.60).

## Configuration

`plugins/NexusMenus/config.yml`:

```yaml
click-cooldown-ms: 150        # minimum time between two clicks in any Nexus menu

bedrock:
  forms: false                # native forms for Bedrock players (needs Floodgate)
  chest-only: []              # menu ids that always stay chest menus, e.g. ["crate"]
  confirm-button: "Confirm"
  cancel-button: "Cancel"
  input-title: "Nexus"        # title of text-input forms
```

`plugins/NexusMenus/messages.yml` has the "can't open that menu" message, the confirm questions of the admin panel and
the loading text.

## menus.yml: theme, presets and shared menus

`menus.yml` (formerly NexusCore's `gui.yml`) defines the Nexus look: item **presets** (`filler`, `border`, `accent-purple`, `accent-blue`, `back`,
`close`, `previous-page`, `next-page`, `confirm`, `cancel`), the default open/click/error sounds, on/off status
texts, and the shared menus (`confirm`, `admin`, `modules`). Change a preset once and every Nexus menu that uses
it changes.

Every Nexus plugin's menus are described the same way:

```yaml
title: "<gradient:#7F5AF0:#4F8CFF>Your Homes</gradient>"
permission: ""            # optional: needed to open the menu
open-sound: "menu-open"   # optional: sound name or raw key, "" for none
layout:                   # 1-6 rows of 9 characters; '.' = slots the plugin fills
  - "a#######b"
  - "#.......#"
  - "#.......#"
  - "<##B#C##>"
items:
  '#': { preset: filler }
  'a': { preset: accent-purple }
  'b': { preset: accent-blue }
  '<': { preset: previous-page, unavailable: { preset: filler } }
  '>': { preset: next-page, unavailable: { preset: filler } }
  'B': { preset: back }
  'C': { preset: close, name: "<red>Leave" }     # override any preset key
  create:                                       # named items use slot / slots instead of a layout character
    slot: 40
    material: LIME_DYE
    name: "<#5CE1A0>New home"
    action: create-home
```

Item keys: `preset`, `material`, `amount`, `name`, `lore`, `glow`, `custom-model-data`, `item-model`,
`tooltip-style`, `hide-tooltip`, `skull-texture`, `skull-owner`, `hide-attributes`, `slot`, `slots`,
`action` (`close`, `back`, `previous-page`, `next-page`, `refresh`, `command:<command>` or a plugin action),
`show-when-unavailable` and `unavailable` (item shown when a back/page button has nowhere to go).
Page buttons can use `<page>` and `<pages>`.


## Upgrading from the single NexusCore JAR

- Install `NexusMenus-1.0.0.jar` next to the new NexusCore. Feature plugins won't enable without it.
- On first start, if `plugins/NexusCore/gui.yml` exists and `plugins/NexusMenus/menus.yml` doesn't, NexusMenus copies
  your gui.yml to menus.yml (same keys), so a customised theme is kept. Options added since are merged in as usual.
  The old gui.yml is left in place and no longer read.
- `gui.click-cooldown-ms` from NexusCore's config.yml is now `click-cooldown-ms` in NexusMenus' config.yml.
