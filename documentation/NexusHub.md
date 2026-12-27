# NexusHub

The menu players open first. It lists every Nexus plugin that is installed and that the player may use, grouped by
category, and every plugin has a short guide that says what it does and how to start. Requires **NexusCore** and
**NexusMenus**. It does not depend on any other Nexus plugin: it only looks at what is running.

## Installing

Put `NexusHub-2.0.0.jar` in `plugins/` next to the Nexus plugins and restart. NexusHub creates `config.yml`,
`messages.yml`, `menus.yml` and `catalog.yml` in `plugins/NexusHub/`. It stores nothing in the database.

## For players

- `/menu` (aliases `/nexusmenu`, `/main`) opens the **main menu**: one button per category that has something the
  player can use, a **Getting started** page and an **All plugins** list with search.
- Click a plugin to open its **guide page**: what it does, how to use it, good to know, and what it requires. The
  page has an **Open** button that runs the plugin's own command, and a **Commands** button that lists that plugin's
  commands in chat.
- Java players can right-click or shift-click a plugin in the list to open it straight away. Bedrock players always get
  the guide page, which has the single-tap Open button. `menu.click-action: open` turns this around.
- `/guide` opens the Getting started page. `/guide <plugin>` opens a plugin's guide, `/guide chat <plugin>` prints it
  in chat and `/guide list` lists the guides. `/menu list` prints the plugins the player can use.
- A plugin shows only if it is running and the player has its permission (usually `nexus<plugin>.use`). A guide the
  player can't see gives the same "no guide called" answer as one that doesn't exist.

## Menu item

A clock in the last hotbar slot opens the server menu with a right click or tap. It only goes into an empty slot,
cannot be dropped, moved, sold or lost on death, and `/menu item` hides or shows it per player. Set it up under
`menu-item` in config.yml (`enabled`, `slot` 1-9, `material`).

## Menu NPC

With **NexusNPC** installed, an admin stands where the NPC should be and runs `/menu npc`. NexusHub then runs
NexusNPC's own commands as that admin, so NexusNPC's permissions apply:

```
/nexusnpc create menu player
/nexusnpc name menu <gradient:#7F5AF0:#4F8CFF>Server guide
/nexusnpc look menu true
/nexusnpc addaction menu [player] menu
```

The NPC then opens the main menu for whoever clicks it. Run it once per id: running it again on an existing NPC adds a second click action. The command and id come from `npc.command` and `npc.id` in
`config.yml`, the name from `npc.name` in `messages.yml`. The same works by hand for any NPC plugin that can run a
player command: make a click run `menu`.

## The catalog

`catalog.yml` is the list of plugins. It has 73 entries for the Nexus plugins up to Stage 10 plus NexusNPC, Holograms,
Portals, Leaderboards and Scoreboard. The file is copied once and never merged back, so you can edit or delete entries
and your changes stay. When a new plugin is released, add an entry like this:

```yaml
entries:
  farming:
    plugin: NexusFarming        # must be running for the entry to show
    category: life              # one of the keys under categories:
    icon: WHEAT
    name: Farming
    summary: Crops that grow in real time.
    command: farming            # run by the Open button, no slash
    permission: nexusfarming.use  # empty = everybody
    what: [One line per paragraph, wrapped automatically.]
    how: [Step one., Step two.]
    tips: [Anything good to know.]
    needs: [NexusEconomy]       # optional, shown as "Requires"
```

An entry with a mistake (unknown category, bad icon, odd command) is skipped with a warning in the log; the rest still
loads. Texts in guides are plain text, so `<name>` in a command stays visible.

Staff plugins (admin, moderation, permissions, plugin manager, regions, NPCs and so on) are in the **Staff tools**
category and carry an admin permission, so players never see them.

## Config

| Key | Default | |
|---|---|---|
| `menu.click-action` | `details` | `details` or `open`, see above. |
| `menu.show-missing` | `false` | List catalog plugins that are not installed, greyed out. |
| `menu-item.enabled` | `true` | Give players the server menu item. |
| `menu-item.slot` | `9` | Hotbar slot, 1 to 9. |
| `menu-item.material` | `CLOCK` | What the item looks like. |
| `first-join.hint` | `true` | Tell new players about `/menu`. |
| `first-join.open-menu` | `false` | Also open the menu for them. |
| `first-join.delay-ticks` | `60` | Wait after the profile loaded. |
| `npc.command`, `npc.id` | `nexusnpc`, `menu` | Used by `/menu npc`. |
| `commands.menu`, `commands.guide` | | Name, aliases, enabled. |

`/menu reload` (or `/nexus reload hub`) reloads everything, including the catalog.

## Placeholders

`%nexus_hub_available%`: how many plugins the player can use.

## Permissions

| Permission | Default | |
|---|---|---|
| `nexushub.player` | everyone | Parent of the two below. |
| `nexushub.use` | everyone | `/menu`. |
| `nexushub.guide` | everyone | `/guide` and the guide pages. |
| `nexushub.admin` | op | Parent of the admin nodes. |
| `nexushub.admin.reload` | op | `/menu reload`. |
| `nexushub.admin.npc` | op | `/menu npc`. |

## Conflicts

NexusSpawn already has the aliases `hub` and `lobby` for `/spawn`, so NexusHub does not use `/hub`. If another plugin
owns `/menu` on your server, change `commands.menu.name` in `config.yml`.

## Not built

- A web panel. The in-game menu is the player view; the admin tools stay in NexusAdmin and NexusPluginManager.
- Guide text per language. The guide texts are in `catalog.yml` only.
