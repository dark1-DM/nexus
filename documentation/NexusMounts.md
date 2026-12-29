# NexusMounts

Summonable horses with upgrades and a dash, plus locks for vanilla horses.

## What it does
- A garage of owned mounts (kinds in `mounts.yml`: horse, white horse, donkey, camel, skeleton horse). Calling one spawns a saddled, tamed horse and puts you on it; getting off sends it home.
- Speed, jump and health upgrade up to level 5. Each level costs money (`upgrades.cost` times the level reached) and needs NexusEconomy.
- Dash: press F (swap hands) while riding. It costs stamina, which comes back every second and shows on the action bar.
- Players, falls and the like cannot hurt a summoned mount. A hostile mob that would kill it sends it home for `downed.seconds`.
- With NexusCombat, a tagged player is put on the ground and cannot call a mount.
- `/mount lock` on a horse you tamed locks it: others cannot ride, open or hurt it unless you trust them (`/mount trust <player>`). Trust works for all your locked horses. Locks are loaded into memory at start.
- Region flag `mounts-ride` set to deny keeps mounts out of a region.
- Leftover mount entities from a crash are removed when their chunk loads and at startup.

## Commands
`/mount` (garage, call, away, dash, rename, lock, unlock, trust, untrust, give, reload).

## Permissions
`nexusmounts.use` (default true), `nexusmounts.admin` (op; also lets staff use any locked horse), `nexusmounts.limit.<n>`.

`nexusmounts.admin` includes these, which can also be given one by one (all op): `.give` (Give mounts), `.others` (Use and handle other players' mounts), `.reload` (reload).

## Not built
Mount vouchers as items, mounts other than horse-like mobs.
