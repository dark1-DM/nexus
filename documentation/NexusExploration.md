# NexusExploration

A codex of things to discover, an atlas of places found, treasure maps and relics that exist once.

## What it does
- Discoveries (biomes, structures from NexusStructures, caves) are stored once per player. A discovery fires an event and, if a codex page is completed, pays the page reward.
- The codex has pages with progress bars. Undiscovered entries show as ???.
- Treasure maps are paper items that point to a structure. The compass tracks the target and the reward is paid on arrival.
- Relics are bound to a point of interest of a placed structure. The first player to take one gets it; the claim is a single conditional UPDATE, so two players cannot both win.
- Checks run every 2 seconds for players who moved at least 4 blocks, not on every move packet.

## Commands
`/explore` (codex, atlas, relics, stats, track, map, relic, grant, forget, reload). Aliases `/codex`, `/atlas`.

## Custom items
`exploration:treasure` and `exploration:relic:<id>` for loot tables, crates and shops.

## Permissions
`nexusexploration.use` (default true), `nexusexploration.admin` (op).

`nexusexploration.admin` includes these, which can also be given one by one (all op): `.players` (See and change other players' discoveries), `.world` (Make explorer maps and place relics), `.reload` (reload).

## Limits
If the server stops between the relic claim in the database and the item reaching the inventory, the relic is lost until an admin runs `/explore relic release <id>`.
