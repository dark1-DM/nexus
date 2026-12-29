# NexusCooking

Cooking stations, recipes, dish quality, feasts and food buffs.

## What it does
- Three stations, each a vanilla block (`stations` in `config.yml`): pot (cauldron), grill (campfire), cutting board (stonecutter). They are placed from tagged items (`/cooking give <player> station pot|grill|board`).
- Ingredients go in one at a time; an exact recipe match starts cooking. Recipes may need a tool in the off hand when the last ingredient goes in (it loses one durability).
- A normal recipe hands out all its portions on one click. A feast recipe gives one portion per click to whoever clicks, until the pot is empty. The count in the database is lowered before the dish is given, so portions are not paid twice, also across a crash.
- Ingredient references are the same as in NexusAlchemy (`material:`, `farming:`, `fishing:`). Farming and Fishing quality raise the dish quality.
- Eating a dish applies its buffs. At most `buffs.cap` different dish buffs run together and meals closer than `buffs.cooldown-seconds` give no buff (the food is still eaten; the player is told).
- Cookbooks teach recipes on a right click in the air and are used up only when they taught something new. Hidden recipes show as a question mark until found.
- A row in the database that outlives its block is replaced when a new station is placed there.

## Commands
`/cooking` (recipes, guide, buffs, stats, give, discover, reload). Alias `/cook`.

## Permissions
`nexuscooking.use` (default true), `nexuscooking.admin` (op).

`nexuscooking.admin` includes these, which can also be given one by one (all op): `.give` (Give cooking items), `.players` (Force recipe discoveries), `.bypass` (Ignore station limits), `.reload` (reload).

## Not built
Fire spread from grills, spoiled food, a shop price list for dishes.
