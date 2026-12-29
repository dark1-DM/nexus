# NexusMines

Mine areas that refill by timer or by how much was mined, with rich veins and pickaxe tiers.

## What it does
- An admin marks two corners with `/mine pos1` and `/mine pos2` and runs `/mine create <id> <table> [minutes] [percent]`. A mine keeps its own cuboid in the database; NexusWorld regions do not carry bounds.
- Block tables in `tables.yml` give the weights of the fill, rich veins laid over it and the pickaxe tier each block needs.
- A reset starts after `reset.warning-seconds`. Players inside are warned and moved out (to the mine exit if one was set). The refill runs in slices of `reset.blocks-per-tick` blocks.
- The `resetting` flag is stored. If the server stops in the middle of a refill, the reset is repeated at the next start.
- Tiers: wood and gold pickaxe 0, stone 1, iron 2, diamond 3, netherite 4. `nexusmines.tier.<n>` counts as a pickaxe of that tier. Admins ignore tiers.
- Placing blocks inside a mine is refused for everybody but admins (`protect.block-placing`), so ore cannot be placed and mined again. With `protect.define-regions` a NexusWorld region `mine_<id>` is defined where NexusWorld is installed.
- `/mine boost <1-5> <minutes>` multiplies ore drops for a while.

## Commands
`/mine` (list, info, tp, pos1, pos2, create, setexit, reset, delete, boost, tables, reload). Alias `/mines`.

## Permissions
`nexusmines.use` (default true), `nexusmines.admin` (op), `nexusmines.tier.1` to `.4` (default false).

`nexusmines.admin` includes these, which can also be given one by one (all op): `.setup` (Create mines and set their corners and exit), `.reset` (Reset mines and start boosts), `.delete` (Delete mines), `.bypass` (Mine any tier and place blocks in mines), `.reload` (reload).

## Not built
Double ore through NexusEvents (the `/mine boost` command does the job instead), tiers from NexusSkills levels, mines that follow NexusWorld region bounds.
