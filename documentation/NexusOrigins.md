# NexusOrigins

Players pick an origin (Human, Elf, Dwarf, Vampire, Werewolf, Angel, Demon, Orc, Shadowborn, Aquatic in the examples).
Each origin changes attributes, gives potion effects under conditions, has passive rules, active abilities, its own
levels and rewards, and recipes only it can craft.

Requires **NexusCore** and **NexusMenus**. Switching costs need an economy (Vault or NexusEconomy).

## How it works

- **Selection**: players without an origin get the selection menu on join (`selection.open-on-join`). With
  `selection.force: true` closing it opens it again, so everyone picks one. The first pick is free.
- **Switching** (`nexusorigins.switch`): costs `switching.cost`, then waits `switching.cooldown-seconds`. Levels are kept
  per origin (`keep-progress`), so switching back restores them.
- **Attributes** are transient modifiers (never saved into player files), applied on join, pick, switch, level-up and
  world change, and removed when the origin is removed or in `disabled-worlds`.
- **Effects** follow a condition (`ALWAYS`, `DAY`, `NIGHT`, `IN_WATER`, `ON_LAND`, `IN_RAIN`, `SUNLIGHT`, `UNDERGROUND`,
  `OVERWORLD`, `NETHER`, `END`, `SNEAKING`, `LOW_HEALTH`) and can need a level.
- **Passives**: `DAMAGE_DEALT`, `DAMAGE_TAKEN` (per cause, 0 = immune), `LIFESTEAL`, `BURN_IN_SUNLIGHT`,
  `WATER_DAMAGE`, `HUNGER`, `FORBIDDEN_FOOD`, `EXPERIENCE`.
- **Abilities**: used with sneak + swap hands (F) (`abilities.trigger`; works on Bedrock too), `/origin ability <id>`
  or the origin menu. Types are shared with NexusItems (NexusCore `AbilityAction`): `DASH`, `LEAP`, `HEAL`, `EFFECTS`,
  `FIREBALL`, `BLINK`, `SHOCKWAVE`, `LIGHTNING`, `TARGET_EFFECTS`, `COMMAND`, `MYTHIC_SKILL` (needs MythicMobs).
  Each has a cooldown and an unlock level.
- **Origin XP** comes from `xp-sources` (the same progress events as NexusSkills and NexusJobs: block breaks, kills,
  crafting...). Rewards at a level (`"10"`) or every N levels (`every-5`).
- **Recipes** in `recipes.yml` can only be crafted by the origins that list them.

All settings are in `config.yml`, origins in `origins.yml` (its header lists every key), recipes in `recipes.yml`.
`/origin editor` changes origins in-game: name, icon, permission, impact, max level, attributes, ability cooldowns and
unlock levels, on/off and delete; every change is saved to `origins.yml` at once and applied to online players.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/origin` | `nexusorigins.use` | Your origin menu (or the selection when you have none) |
| `/origin select` | `nexusorigins.use` | Selection menu |
| `/origin choose <origin>` | `nexusorigins.use` (+ `nexusorigins.switch` to switch) | Pick or switch by name |
| `/origin ability [ability]` | `nexusorigins.use` | Use an ability |
| `/origin info [player]` / `stats [player]` | `nexusorigins.use` (`nexusorigins.stats.others` for others) | Origin, level, XP |
| `/origin server` | `nexusorigins.admin.stats` | How many players have each origin |
| `/origin set <player> <origin>` | `nexusorigins.admin.set` | Set someone's origin (free, no cooldown) |
| `/origin reset <player>` | `nexusorigins.admin.reset` | Remove someone's origin (they pick again) |
| `/origin setlevel <player> <level>` / `xp <player> <amount>` | `nexusorigins.admin.level` | Levels and XP |
| `/origin editor [origin]` | `nexusorigins.admin.edit` | In-game editor |
| `/origin reload` | `nexusorigins.admin.reload` | Reload |

Aliases `origins` and `norigin` (config.yml `commands.origin`).

## Placeholders

`%nexus_origins_name%`, `_id`, `_level`, `_xp`, `_needed`, `_progress`, `_max_level`, `_switches`,
`_ability_<id>_cooldown` (seconds), `_members_<origin>` (online players with it).

## Storage

`nexus_origin_players` (current origin, switches, last switch) and `nexus_origin_progress` (level and XP per origin).
Migrations namespace `origins`. Writes happen off the main thread, in batches every `storage.save-every-seconds`.

## Notes

- Attribute names follow Minecraft 26.x (`scale`, `block_break_speed`, `step_height`...). A name that doesn't exist on
  the server is reported once at load and skipped.
- Other plugins can read a player's origin through the `OriginService` Bukkit service or the placeholders above
  (NexusItems uses `%nexus_origins_id%` for origin-only items).
