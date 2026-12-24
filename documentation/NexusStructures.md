# NexusStructures

Structure templates, a placement engine that can be undone, natural ruins and camps, and points of interest.

## What it does
- Templates are saved in a small binary format (`.nxs`, gzip, palette plus run-length cells) with a `.yml` file next to it for the metadata. Chest contents, signs with commands and other tile entities are not stored. Containers get their contents from loot tables when the structure is placed.
- Placement runs in slices (`placement.blocks-per-tick`). Before a slice changes any block, the old blocks are written to the database. If the server stops in the middle, the next start rolls the unfinished placement back.
- Rotation (0/90/180/270) and mirroring are applied to the block data too, so stairs, doors and logs face the right way.
- Placement is refused on claims (NexusClaims), over regions (any region provider), over other placements and over tile entities, unless the placer has `nexusstructures.admin`.
- Points of interest inside a template (chest, spawner, altar, connectors) are indexed so other plugins can ask what is near.
- Natural generation: new chunks can get a template, decided from the world seed and the chunk, so the same seed gives the same layout.
- Regeneration puts a structure back after a delay and does not write a journal.

## Commands
`/structure list | info | browse | pos1 | pos2 | record | delete | place | preview | generate | generators | nearby | poi | undo | regen | status | reload`. `preview` outlines the footprint with particles. The generator commands are described below.

## Permissions
`nexusstructures.use` (default true), `.place`, `.record`, `.generate` (op), `.admin` (op, includes the others).

## Files
`config.yml`, `loot.yml`, `messages.yml`, `menus.yml`. Four sample templates are written on first start: ruined_watchtower, wanderer_camp, old_shrine, crypt_room.

## Building generators
A generator builds a structure from a few settings instead of from a recorded area. The result is a normal template, so it is placed by the same sliced, journalled engine: rotation, mirroring, claim and region checks, `/structure undo` and regeneration all work on it.

| Generator | Settings | What it makes |
|---|---|---|
| `house` | `width` 7-21, `depth` 5-21, `floors` 1-4, `roof` gable/flat, `palette` | Door on the north side, windows, a lantern per floor, an inside staircase, roof |
| `tower` | `size` 5-15, `height` 8-64, `palette` | A floor about every six blocks, one ladder to the roof, window slits, battlement |
| `wall` | `length` 6-96, `height` 3-12, `gate` none/gate, `palette` | Walkway with merlons, pilasters, a ladder at both ends, optional 3-wide gate (needs length 10 and height 5) |

Palettes: oak, spruce, birch, stone, brick, sandstone, deepslate, cherry.

Open the menu with `/structure generate` (or the Building generators tile in the admin panel): left click on a setting raises it or goes to the next choice, right click lowers it, shift jumps five steps. The menu shows the size and block count, outlines the footprint, saves the template, or builds it centred on you.

On the command line: `/structure generate house width=11 floors=2 palette=stone 90 save id=north-house`. After the type come `setting=value` pairs, `id=<template id>`, a turn (`0`, `90`, `180`, `270`, `random`), a mirror (`x`, `z`, `both`) and one of `save` (only make the template), `preview` (outline the footprint) or `force` (admins only). `/structure generators` lists the settings. Bad values are refused with the allowed range.

How it behaves:
- The blocks are computed and the file written off the main thread; placing goes through the normal slices (`blocks-per-tick`), so a 96-block wall does not freeze the server.
- Every design is saved as `gen_<type>_<8 hex>` derived from its settings. Asking for the same design again reuses the file; `id=` gives it your own name instead. Delete generated templates with `/structure delete <id>`.
- Interiors are filled with air, so a house on a hill clears its rooms. Nothing is placed outside the footprint: no terrain is levelled and no foundation skirt is built.
- Limits (config `generators`): `max-volume` (default 40000 blocks) and `cooldown-seconds` (default 20) apply to players with `nexusstructures.generate`; admins skip the cooldown and may go up to the global `max-volume`. `enabled: false` switches the feature off.
- Other plugins add generators: implement `BuildingGenerator` (pure: settings in, `Template` out) and call `getServicesManager().load(GeneratorService.class).registry().register(...)`.

## Not verified
See the Stage 7 report: placement in a real world, rotation and mirror against vanilla structures, natural generation on new chunks and the regen schedule are only covered by the live run where it says so.

Generators: covered by unit and MockBukkit tests (sizes at every limit, deterministic output, input checks, a walkability model of the house stairs, tower ladders and wall gate, placement and undo, command, menu, limits). Not run on a real server: the ladder, lantern and glass pane block states (MockBukkit does not know them), how the buildings look and whether the ladders and stairs feel right to walk, and Bedrock menus.
