# NexusAlchemy

Cauldron brewing with multi-dose flasks, quality, barrel aging and sickness.

## What it does
- A cauldron or barrel is a station block placed from a tagged item (`/alchemy give <player> station cauldron|barrel`). Stations are stored in the database, limited by `limits.stations-per-player`.
- Right click with an ingredient adds one item; the cauldron refuses items that appear in no recipe. When the contents match a recipe exactly, the brew starts. Sneak-click with an empty hand empties the cauldron.
- Ingredient references in `recipes.yml`: `material:SUGAR`, `alchemy:moonpetal`, `farming:strawberry`, `fishing:pike`. Crop quality from NexusFarming lifts the potion.
- A finished brew holds a number of flasks. Right click with a glass bottle takes one. The count in the database goes down before the flask is given.
- Flasks have several doses. Effects can go past the vanilla limits up to `effects.max-amplifier`. A drink adds sickness points (`sickness.limit`, one point wears off every `sickness.decay-seconds`); a drink past the limit is refused. With NexusCombat a tagged player cannot drink.
- A barrel ages flasks whose potion has an `aging` entry and adds quality ranks. Sneak-click takes a flask out early.
- Hoppers, pistons and explosions leave stations alone. Sickness points are kept in memory only.

## Commands
`/alchemy` (recipes, guide, sickness, stats, give, discover, reload). Alias `/brew`.

## Permissions
`nexusalchemy.use` (default true), `nexusalchemy.admin` (op).

`nexusalchemy.admin` includes these, which can also be given one by one (all op): `.give` (Give alchemy items), `.players` (Force recipe discoveries), `.bypass` (Ignore station limits), `.reload` (reload).

## Not built
Splash and lingering flasks, brewing stands, persisted sickness.
