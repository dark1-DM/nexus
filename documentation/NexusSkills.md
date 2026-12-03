# NexusSkills

Nine skills (Mining, Farming, Combat, Fishing, Excavation, Foraging, Woodcutting, Archery, Defense) that level up from
what players already do, with passive bonuses, level rewards, menus and leaderboards.

Requires **NexusCore** and **NexusMenus**.

## How it works

- XP comes from NexusCore progress events (`sources` in `skills.yml`): `BLOCK_BREAK`, `BLOCK_PLACE`, `HARVEST`,
  `MOB_KILL`, `PLAYER_KILL`, `CRAFT`, `FISH`, `SMELT`, `ENCHANT`, `BREED`, `TAME`, `CONSUME`, `DAMAGE_DEALT`,
  `DAMAGE_TAKEN`, `PROJECTILE_HIT`. Events are counted once, after protection plugins decided (cancelled actions never
  pay). Player-placed blocks don't count unless `count-placed: true` (NexusCore remembers placed blocks).
- Levels use `xp-formula` (default `100 + 25 * (level - 1) ^ 1.5`, safe expressions only), up to `max-level`.
- **Bonuses** (per skill): `double-drops`, `melee-damage`, `bow-damage`, `damage-reduction` (total capped by
  `bonuses.max-damage-reduction`), `max-health`.
- **Rewards** at a level or every N levels, in the shared Nexus reward format.
- XP boosts: `xp.multiplier`, plus `nexusskills.boost.<N>` permissions or the LuckPerms meta `nexusskills-boost`.
- Gains show in the action bar or a boss bar (`display.xp-gain`). Level-ups can be broadcast every N levels.
- Leaderboards per skill and for the power level (sum of all levels), read from the database every
  `leaderboards.refresh-seconds`.

## AuraSkills

With AuraSkills installed (`auraskills.mode: auto`), AuraSkills owns skills: NexusSkills pays no XP, rewards or
bonuses, so nothing is given twice. NexusSkills' menus and placeholders then show AuraSkills levels (each skill's
`aura-skill`), and AuraSkills keeps `/skills` (NexusSkills stays reachable as `/nskills`). `mode: off` ignores
AuraSkills. Nothing is imported or replaced.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/skills [skill]` | `nexusskills.use` | Skills menu, or one skill's levels and rewards |
| `/skills info [player]` / `stats [player]` | `nexusskills.use` (`nexusskills.stats.others` for others) | Levels in chat |
| `/skills top [skill\|power]` | `nexusskills.use` | Leaderboard |
| `/skills server` | `nexusskills.admin.stats` | Server totals |
| `/skills xp <give\|take> <player> <skill> <amount>` | `nexusskills.admin.xp` | Change XP |
| `/skills setlevel <player> <skill> <level>` | `nexusskills.admin.xp` | Set a level |
| `/skills reset <player> [skill]` | `nexusskills.admin.reset` | Reset |
| `/skills reload` | `nexusskills.admin.reload` | Reload |

Aliases `skill` and `nskills`.

## Placeholders

`%nexus_skills_<skill>_level%`, `_xp`, `_needed`, `_progress`, `_rank`, `_max`; `%nexus_skills_power_level%`,
`%nexus_skills_power_rank%`.

## Storage

`nexus_skill_levels` (level and XP per player and skill, indexed for leaderboards). Migrations namespace `skills`.
Changes are written off the main thread every `storage.save-every-seconds`, on quit and on shutdown.
