# NexusFarming

Crops that grow on a real clock, with seasons, fertiliser, sprinklers and harvest quality.

## What it does
- Crops are defined in `crops.yml` (seed, produce, growth minutes, yield, seasons, light, water). A seed from `/farming give` places a tracked crop; plain vanilla seeds keep behaving like vanilla.
- Growth is stored as progress in the database and advanced from the clock, not from random ticks. Crops in unloaded chunks catch up when the chunk loads. The sweep runs every `growth.sweep-seconds` and spreads its work over ticks with a 2 ms budget per tick.
- Speed depends on season (NexusSeasons, optional), light, dry soil, sprinklers and fertiliser. Outside its seasons a crop grows at `growth.out-of-season`. A NexusWorld region whose id starts with `greenhouse.region-prefixes` ignores the season.
- Harvest: the row is deleted first, then the produce is made, so a crash cannot pay a crop twice. Quality tiers (normal, good, excellent, perfect) scale the yield. With `harvest.replant` a fresh crop starts again.
- Breaking an unripe crop drops its row and gives the seed back (`harvest.return-seed-when-unripe`).
- Vanilla growth, water flow, pistons, explosions, trampling and (by default) bone meal are blocked on tracked crops.
- Fertilisers are applied items; devices are placed blocks. A sprinkler adds growth speed in its radius, a scarecrow adds quality. Both are tagged items and each player has `limits.devices-per-player`.
- Other plugins read the produce through the item keys `nexusfarming:produce` and `nexusfarming:quality` (Alchemy and Cooking do).

## Commands
`/farming` (guide, crops, season, stats, look, give, sweep, reload). Aliases `/farm`, `/crops`.

## Permissions
`nexusfarming.use` (default true), `nexusfarming.admin` (op).

`nexusfarming.admin` includes these, which can also be given one by one (all op): `.give` (Give farming items), `.sweep` (Run the device cleanup), `.bypass` (Ignore device limits), `.reload` (reload).

## Not built
Animal husbandry, tree and bush farming, selling produce through the shop price service.
