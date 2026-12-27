# Nexus design language and UX rules

Every Nexus plugin follows these rules so the whole collection feels like one product. NexusCore enforces
most of them through its shared menu, command and sound systems.

## Visual identity

| Role | Value |
|---|---|
| Background | Charcoal/navy panes: `BLACK_STAINED_GLASS_PANE` (preset `filler`), `GRAY_STAINED_GLASS_PANE` (`border`) |
| Accents | Purple `#7F5AF0` (`accent-purple` pane), blue `#4F8CFF` (`accent-blue` pane) |
| Brand gradient | `<gradient:#7F5AF0:#4F8CFF>` – titles and headers |
| Success | `#5CE1A0` |
| Danger / error | `#FF5C7A` |
| Body text | `<gray>`, values `<white>`, hints `<dark_gray>` |
| Prefix | `NEXUS »` in the brand gradient |

Titles follow `NEXUS › <gray>Section`. Lore is short: what the item is, the key values, one blank line, then a
coloured call to action ("Click to teleport"). Fillers have no tooltip. Corners use the accent panes.

## Menus

- Every menu is a YAML template (title, layout, items) using the presets in NexusMenus' `menus.yml`.
- Every submenu has a **back** button (`preset: back`); every menu has a **close** button.
- Lists use pagination (`previous-page` / `next-page` presets) and show an `empty-item` when there is nothing.
- Destructive or costly actions (delete, buy above a threshold, reset) open the shared **confirmation menu**.
- Menus that need a permission declare it (`permission:`) and refuse to open without it.
- Menus refresh in place when their data changes (`menu.refresh()` / `NexusMenus.service().refreshMenus(...)`).
- No item can be taken out of or put into a menu (NexusCore cancels every click/drag involving a menu).
- Every button does something real; there are no placeholder buttons.

## Bedrock players (Geyser + Floodgate)

- Only chest-style inventories (1–6 rows). No anvils, signs, books or other Java-only screens for input;
  text input uses chat prompts (`chatInput()`), which work on every platform.
- Every action works with a single tap (left click). Right-click and shift-click may add shortcuts but are never
  the only way to do something.
- Information is in item names and lore, never only in item tooltips that Bedrock hides (e.g. attribute lines).
- Item models / custom model data are optional decoration; menus remain understandable with vanilla materials.

## Sounds

Plugins play named sounds from NexusCore's `config.yml` (`menu-open`, `click`, `success`, `error`, `confirm`,
`purchase`, `reward-claim`, `teleport-*`) so server owners tune them once. Messages can add a sound with a
`[sound] success` line. A result message that starts `<prefix>` in the success or danger colour and names no sound
plays `message-success` or `message-error`. Animations (crates, quest effects) are scheduled tasks with configurable length and can
be turned off.

## Commands

- One main command per plugin (name and aliases configurable in that plugin's `config.yml` → `commands`).
- Running the main command without arguments opens the plugin's main menu for players, help for the console.
- Every sub-command has a permission, usage text, description, argument validation and tab completion.
- Admin sub-commands live under the same command and need `<plugin>.admin.*` style permissions.
- Every permission is listed in `documentation/PERMISSIONS.md`.
