# NexusLoot

Weighted loot tables with conditions, luck, pity, nested tables and group distribution. Requires NexusCore (API 10) and NexusMenus. Command: `/loot`.

Tables live in `tables.yml`: `rolls`, `bonus-per-luck`, `guaranteed`, `entries` (weight, luck-weight, count range, reward bundle or a nested table, conditions: world, biome, time, season, permission, party size, region), `pity` (entry id to rolls without it before it is forced) and `mode`: `personal`, `round-robin`, `damage-ranked`, `shared-pool` (menu where players take items) or `need-greed`.

Commands: `list`, `preview <table>`, `give <player> <table>`, `simulate <table> [n]`, `reload`. Other plugins use the `LootService` service: `roll`, `rollOnce(key, ...)` (exactly-once through the OnceGuard), `distribute`, `registerTable`.

Pity counters are stored in `loot_pity`; a sample of rolls goes to `loot_rolls` (`audit-sample`). Not built: the in-game table editor.
