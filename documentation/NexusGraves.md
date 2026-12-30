# NexusGraves

A player who dies leaves a grave with their items and experience. The owner has a head start, then others may loot it, and what is left expires.

## What it does
- On death the drops and experience are written to the database first and only then removed from the world, so a crash between the two cannot lose them.
- Graves of player kills only appear with `pvp-graves: true`. The grave is placed at the death spot, or at the nearest free block within `search-radius`. A death in the void puts it on the world spawn. A label floats above it.
- For `owner-only-seconds` only the owner opens it. After that players with `nexusgraves.loot` can. With `killer-access: true` the killer may also open it during the owner window. Staff open any grave at any time.
- Taking items rewrites or deletes the row before the items are given. If the inventory is full the rest stays in the grave. Experience is given once.
- After `expire-seconds` the grave drops its items (`on-expire: drop`) or deletes them (`delete`). `max-graves` keeps the newest graves of a player and expires the oldest.
- Grave blocks are protected from breaking, placing over, explosions, pistons and entity changes. The label and block are restored when a chunk loads.
- `/grave track` points the compass at a grave. `/grave list` and a menu show the graves with age and place.

## Commands
`/grave` (menu), `/grave list`, `/grave track [id]`, `/grave open [id]`, `/grave view <player>`, `/grave remove <id>`, `/grave reload`. Alias `/graves`.

## Permissions
`nexusgraves.use` (default true), `nexusgraves.loot` (default true), `nexusgraves.admin` (op).

`nexusgraves.admin` includes these, which can also be given one by one (all op): `.view` (Look inside players' graves), `.remove` (Remove graves), `.others` (Open and reach other players' graves from anywhere), `.reload` (reload).

## API
`GraveService`, `GraveCreateEvent` (cancellable). Placeholder `%nexus_graves_count%`, capability `world.graves`.

## Not built
Claim or region checks before looting, soulbound item handling, a grave insurance price.
