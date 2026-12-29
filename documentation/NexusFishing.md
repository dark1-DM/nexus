# NexusFishing

Catch tables with rarity, size and weight, bait, hotspots, records, a collection log and timed tournaments.

## What it does
- `fish.yml` holds the catches (rarity, length and weight ranges, biome and season limits, optional Loot table or mob for special catches) and the baits.
- A caught vanilla fish is replaced with a roll from the table. With `catch.take-over-fish-only` vanilla treasure and junk stay as they are.
- Bait goes in the off hand and is used up once per catch. Luck of the Sea and the luck attribute shift the odds.
- A NexusWorld region listed under `hotspots` adds luck and a rare boost.
- Personal best, server records and a collection log per player (`/fishing log`, `/fishing records`). Collection milestones pay once (`collection.milestones`).
- Tournaments (`/fishing start <count|weight|biggest|points> [minutes]`) are stored in the database and survive a restart. Prizes are written as rows when the tournament ends and are paid when the winner is online or joins; a row is claimed with one update, so it pays once.
- `/fishing sell` takes the fish out of the inventory first and then pays through NexusEconomy. If the payment fails the items are put back.

## Commands
`/fishing` (log, records, bait, sell, tournament, start, stop, give, reload). Alias `/fish`.

## Permissions
`nexusfishing.use` (default true), `nexusfishing.admin` (op).

`nexusfishing.admin` includes these, which can also be given one by one (all op): `.tournament` (Start and stop fishing tournaments), `.give` (Give fishing items), `.reload` (reload).

## Not built
Rod upgrades through NexusForge, selling through the Shop price service (Fishing has its own sell command), visual effects on the bobber.
