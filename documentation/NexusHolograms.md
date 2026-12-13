# NexusHolograms

Floating text and item holograms built from display entities, with several lines, colours and gradients, placeholders,
per-player visibility and an editor.

Requires **NexusCore** and **NexusMenus**. Optional: **PlaceholderAPI**; **DecentHolograms** for importing.

## Commands

`/holo` (aliases `hologram`, `holograms`):

```
/holo create <name> [text]       a hologram where you stand
/holo addline <name> <text>      /holo setline <name> <line> <text>
/holo insertline <name> <line> <text>     /holo removeline <name> <line>
/holo additem <name> <material|head:player>     a floating item line
/holo move <name>  /holo teleport <name>  /holo near [radius]  /holo info <name>
/holo permission <name> <permission|none>      who can see it
/holo interval <name> <ticks>     /holo scale <name> <size>
/holo personal <name> <true|false>   /holo hide|show <name> <player>
/holo enable|disable <name>   /holo delete <name>   /holo edit <name>   /holo list
/holo import decentholograms   /holo reload
```

Text uses MiniMessage, `&` codes and hex colours. `%placeholder%` text is expanded for each viewer (`%nexus_...%` works
without PlaceholderAPI). Limits: 30 lines, 400 characters per line, 1000 holograms.

## How it works

Each line is one text or item display entity. They are not saved by the server; the plugin stores holograms in
`holo_holograms`, `holo_lines` and `holo_hidden`, spawns them when their chunk loads and removes them when it unloads. At start-up
and on reload it removes strays it tagged itself. The text refreshes every `interval` ticks, rounded up to `update.resolution-ticks`.

A hologram with `personal true` gets its own copy per viewer, which is what makes viewer-specific placeholders show the right value.
`hide`/`show` keep a player from seeing a hologram at all.

## Using it from other plugins

NexusLeaderboards builds its ranking holograms through the `HologramService` the plugin registers with the ServicesManager.

## DecentHolograms

`/holo import decentholograms` reads DecentHolograms' hologram files (text and item lines, location). It is an import only; the two
plugins are not meant to run the same holograms side by side.

## Permissions

`nexusholograms.admin` (op) with children `.create .edit .delete .teleport .import .reload`.

## Checked on a live server

Paper 26.3 with Mineflayer bots: text lines with gradients and placeholders and an item line spawn and render; hide/show for one player works;
a permission removes the hologram for players without it and gives it back when cleared, in shared and in personal mode (personal mode ignored
the permission and the hidden list until this was found live, now fixed); ranking holograms from NexusLeaderboards fill in names and values.

## Not verified yet

Line spacing as it looks to a human (it was only read from entity positions), update intervals under load, Bedrock rendering of display
entities, and the DecentHolograms import with a real DecentHolograms install.
