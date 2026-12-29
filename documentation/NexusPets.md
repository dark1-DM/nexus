# NexusPets

Pets that follow, defend and level up. The database holds the pets; the mob is only there while the pet is out.

## What it does
- One pet out per player. The mob has its goals removed and a marker in its data; a 10-tick step walks it to the owner and, in defend mode, hits hostile mobs that target the owner.
- Pets never target players. Players, fire, falls and explosions cannot hurt them. If a hostile mob would kill one, it goes home and needs `downed.seconds` before it can come back.
- Experience comes from progress events (kills, fishing, harvest) with a per-minute cap, and from feeding. Level cost is `base * level^growth`.
- Happiness drops over time. Below `sulk-below` the pet gives no buffs and does not fight; feeding fixes it.
- Each species has passives (a potion effect or an attribute change, growing with level) and one active ability: heal, shield, strike or boost.
- Evolution at a level for money. Names are checked and cannot contain markup. Eggs (`pets:<species>`) hatch into a pet when right-clicked.
- Stable size: `stable.base`, bought slots (cost grows each time) and `nexuspets.limit.<n>`.
- Leftover pet entities from a crash are removed when their chunk loads and at startup.

## Commands
`/pets` opens the stable. Subcommands: call, home, mode, ability, info, rename, evolve, release, give, egg, level, reload.

## Region flag
`pets-summon` set to deny keeps pets out of a region. Needs a region provider.

## Permissions
`nexuspets.use` (default true), `nexuspets.admin` (op), `nexuspets.limit.<n>`.

`nexuspets.admin` includes these, which can also be given one by one (all op): `.give` (Give pets and eggs), `.players` (Set pets' levels), `.reload` (reload).

## Not built
Skins from NexusCosmetics (pets have their own looks in pets.yml).
