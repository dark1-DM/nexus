# NexusJobs

Jobs that pay money and job XP for actions: Miner, Farmer, Hunter, Fisherman, Builder, Woodcutter, Explorer and
Blacksmith in the examples. Levels raise income, unlock perks and give rewards; salaries, daily limits and an
in-game editor are included.

Requires **NexusCore** and **NexusMenus**. Payments need an economy (Vault or NexusEconomy).

## How it works

- Players join up to `jobs.max-jobs` jobs (`nexusjobs.max.<n>` permissions or the LuckPerms meta `nexusjobs-max`).
- Each job's `actions` (in `jobs.yml`) list a progress type, targets, `money` and `xp`. Types are the NexusCore
  progress events (`BLOCK_BREAK`, `HARVEST`, `MOB_KILL`, `FISH`, `CRAFT`, `SMELT`, `ENCHANT`, `BREED`, `BLOCK_PLACE`...)
  plus `EXPLORE` (first `explore.paid-players-per-chunk` players in a chunk; targets are world names).
- Income grows with `income-bonus-per-level` (percent per level). Multipliers: `payments.money-multiplier`,
  `xp-multiplier`, `nexusjobs.boost.<N>`, spawner mobs pay `spawner-mob-multiplier`.
- **Anti-farming**: player-placed blocks don't pay when broken; placing at the same spot pays once per
  `block-place-cooldown-seconds`; daily money/XP limits (`limits.money`, formulas with `level`).
- **Money is batched**: earnings are collected and deposited every `payments.batch-ticks` (and on quit/shutdown), so
  the economy plugin gets few, larger deposits.
- **Salary** every `salary.interval-minutes` per job, optionally only for players active in that interval. With
  `salary.delivery: claim` (default) the salary is stored until the player claims it with `/jobs salary` or in the daily
  checklist (`/rewards`); `salary.stored-max-intervals` (96) limits how much can wait. `instant` pays it out every
  interval.
- **Pay rates** in the default `jobs.yml` are balanced against the shop prices: a job pays at most a third of what the
  same item sells for. `tools/economy-sim` checks this (see its README).
- **Perks**: potion effects from a job level. **Rewards** at a level or every N levels.
- Switching rules: `join-cooldown-seconds`, `leave-cooldown-seconds`, `reset-progress-on-leave`.
- `/jobs editor` edits jobs in-game (name, icon, permission, max level, income bonus, salary, actions, on/off, delete).

## Jobs Reborn

With Jobs Reborn installed (`jobsreborn.mode: auto`), NexusJobs pauses (no payments, salaries, perks or joins) so no
action pays twice; Jobs Reborn keeps `/jobs` and NexusJobs is reachable as `/njobs`. To move over:
`/njobs import jobsreborn` shows what would be imported (SQLite `plugins/Jobs/jobs.sqlite.db` or the MySQL tables
with prefix `jobs_`), `... confirm` imports levels and XP (`job-map` renames jobs). Existing NexusJobs levels are never
overwritten. Then remove Jobs Reborn and restart. `mode: force` runs both.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/jobs [job]` | `nexusjobs.use` | Job browser, or one job's details |
| `/jobs join <job>` / `leave <job>` / `leaveall` | `nexusjobs.use` (+ the job's own permission; `nexusjobs.bypass.cooldown` skips cooldowns) | Join and leave |
| `/jobs salary` | `nexusjobs.use` | Claim the stored salary |
| `/jobs info [player]` / `stats [player]` | `nexusjobs.use` (`nexusjobs.stats.others` for others) | Jobs, levels, today's earnings |
| `/jobs top [job\|earned]` | `nexusjobs.use` | Leaderboards |
| `/jobs server` | `nexusjobs.admin.stats` | Members per job |
| `/jobs xp <give\|take> <player> <job> <amount>` / `setlevel ...` | `nexusjobs.admin.xp` | Change progress |
| `/jobs hire <player> <job>` / `fire <player> <job>` | `nexusjobs.admin.manage` | Join/leave for someone (no cooldowns) |
| `/jobs reset <player> [job]` | `nexusjobs.admin.reset` | Reset |
| `/jobs editor [job]` | `nexusjobs.admin.edit` | In-game editor |
| `/jobs import jobsreborn [confirm]` | `nexusjobs.admin.import` | Import from Jobs Reborn |
| `/jobs reload` | `nexusjobs.admin.reload` | Reload |

Aliases `job` and `njobs`.

## Placeholders

`%nexus_jobs_count%`, `_max`, `_list`, `_money_today`, `_xp_today`, `_money_limit`, `_xp_limit`, `_earned_rank`,
`%nexus_jobs_<job>_level%`, `_xp`, `_needed`, `_progress`, `_rank`, `%nexus_jobs_top_<job|earned>_<n>%`.

## Storage

`nexus_job_progress` (level, XP, earned, joined per player and job), `nexus_job_daily` (today's earnings),
`nexus_job_explore` (paid players per chunk). Migrations namespace `jobs`; all writes off the main thread.
