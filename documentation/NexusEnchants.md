# NexusEnchants

Custom enchantments with levels, conflicts, caps, books, anvil and table rules. Eight come with the plugin: Lifesteal, Venom, Thornmail, Smelter, Magnet, Scholar, Swift Step, Night Sight (`enchants.yml`, a content file).

## How they are stored
In the item's own data, not in the game's enchantment registry (the registry route was not tried). The lore lines are written at the top of the item with their count stored next to them, so the Forge, which writes at the bottom, cannot damage them. NexusItems copies this data when it rebuilds an item.

## Rules
- One enchantment per id, hard level cap, at most four custom enchantments per item, conflicts (Lifesteal and Venom, Smelter and Scholar).
- Books are single-use items (`/enchants give`). On an anvil a book is combined with a fitting item for a level cost of `base-cost + cost-per-level * level`. The grindstone strips them (can be turned off). Enchanting tables can add one with the configured chance.
- Stacks larger than one cannot be enchanted.
- `/enchants apply` is for operators and ignores the target and conflict rules (`nexusenchants.admin`).

## Commands
`/enchants` (browser), `list`, `info <id>`, `give <player> <id> [level]` (admin), `apply <id> [level]`, `remove <id>`, `reload`. Permissions: `nexusenchants.use` (default true), `nexusenchants.apply` and `nexusenchants.admin` (op).

## Integration
Custom item ids `enchants:<id>:<level>` for books, placeholder `%nexus_enchants_held_<id>%`.

## Limits
The anvil result slot could not be taken with the bot client used in testing (the same happens with a vanilla sword and book), so the anvil was verified up to the preview the player sees. The enchanting table was not tried live.

## Admin permissions

`nexusenchants.admin` includes these, which can also be given one by one (all op): `.give`, `.bypass`, `.reload`. `plugin.yml` says what each allows.
