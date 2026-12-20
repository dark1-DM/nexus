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
`/structure list | info | browse | pos1 | pos2 | record | delete | place | preview | nearby | poi | undo | regen | status | reload`. `preview` outlines the footprint with particles.

## Permissions
`nexusstructures.use` (default true), `.place`, `.record`, `.admin` (op).

## Files
`config.yml`, `loot.yml`, `messages.yml`, `menus.yml`. Four sample templates are written on first start: ruined_watchtower, wanderer_camp, old_shrine, crypt_room.

## Not verified
See the Stage 7 report: placement in a real world, rotation and mirror against vanilla structures, natural generation on new chunks and the regen schedule are only covered by the live run where it says so.
