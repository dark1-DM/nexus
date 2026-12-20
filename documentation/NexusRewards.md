# NexusRewards

Daily rewards with streaks, streak bonuses and milestones, weekly and monthly rewards, playtime rewards and rank
(permission) rewards, all claimed from menus, with a claim history and protection against AFK farming and alt
accounts.

Requires **NexusCore** (it tracks playtime). Money rewards need an economy through Vault.

## For players

- `/rewards` (or `/daily`) opens the daily calendar: one slot per day of the cycle. Claimed days are green, today's
  reward glows (click to claim), later days show what you get if you keep your streak.
- Buttons open **Weekly rewards** (once per calendar week), **Monthly rewards** (once per calendar month),
  **History** (every reward you claimed, newest first), **Playtime rewards** (for total time played, some can be claimed again every N minutes) and
  **Rank rewards** (bonuses for players with a permission, once per cooldown).
- On join, players with something to claim get a clickable reminder.

## Daily checklist

`/rewards` opens the checklist: the daily reward, the weekly rewards you can claim and entries other plugins add (finished
daily and weekly quests from NexusQuests, your vote of the day from NexusVotes, the stored job salary from NexusJobs).
The chest button claims everything that is ready; `/rewards claimall` does the same without the menu, and the book opens
the daily calendar (`/rewards menu`).

Claiming at least `checklist.streak-bonus.min-claimed` entries (default 2) on consecutive days builds a checklist streak.
From the second day the money of the claimed entries (not the daily reward, which has its own bonus) is raised by
`percent-per-day` for every streak day after the first, up to `max-percent` (defaults 5 % and 50 %). Missing a day resets
the streak. `checklist.default-menu: false` makes `/rewards` open the calendar again.

Other plugins add entries by registering a `dev.nexus.core.checklist.ChecklistProvider` service (NexusCore API 11).

## Daily rewards and streaks

- `daily.reset: calendar` gives a new reward every calendar day (midnight in `daily.timezone`); `rolling` gives
  one 24 hours after the last claim.
- Claiming on consecutive days raises the streak. Missing a day resets it to day 1 (`reset-streak-on-miss`). In
  rolling mode the streak continues if you claim within 48 hours of the last claim.
- `daily.cycle: true` starts again at day 1 after the last day; the streak counter keeps growing.
- **Streak bonus**: the day's money is raised by `streak-bonus.percent-per-day` for every streak day after the
  first, up to `max-percent` (defaults 5 % and 50 %: +5 % on day 2, +25 % on day 6, +50 % from day 11).
- `streak-milestones` give extra rewards when the streak reaches a number (for example 7 and 30 days).

## Weekly and monthly rewards

Weeks start at midnight on `week-starts` (default Monday) and months on the 1st, both in `daily.timezone`. Each
entry under `weekly:` / `monthly:` can be claimed once per week / month; `permission:` limits it to a rank. The menu
shows how long until the next one.

## Anti-exploit

- **AFK time doesn't count**: playtime rewards use *active* playtime. A player who doesn't move, look around, chat,
  run commands or click for `anti-exploit.afk-after-minutes` (default 5) stops earning until they do something
  again. `count-afk-playtime: true` counts all online time instead. Existing players start with their NexusCore
  playtime so nobody loses progress on update.
- **Alt accounts**: `max-daily-claims-per-ip` limits daily claims per IP address per day (0 = off; bypass
  `nexusrewards.bypass.ip-limit`). Addresses are never stored, only a SHA-256 hash.
- **New accounts**: `min-playtime-minutes` makes players play a while before they can claim anything.
- Claims are checked and marked as claimed on the main thread in the same step that gives the reward, so clicking
  quickly or using two menus can't claim twice. The claim is then saved to the database in the background, so it
  also holds after a rejoin or restart.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/rewards` | `nexusrewards.use` | Daily checklist |
| `/rewards today` | `nexusrewards.use` | Daily checklist (aliases `checklist`, `todo`) |
| `/rewards claimall` | `nexusrewards.use` | Claim everything that is ready (alias `all`) |
| `/rewards menu` | `nexusrewards.use` | Daily calendar |
| `/rewards claim` | `nexusrewards.daily` | Claim today's reward |
| `/rewards weekly` / `monthly` / `playtime` / `rank` | `nexusrewards.use` | Weekly / monthly / playtime / rank rewards menu |
| `/rewards history [player]` | `nexusrewards.use` (`nexusrewards.admin.others` for others) | Claim history menu |
| `/rewards streak [player]` | `nexusrewards.use` (`nexusrewards.admin.others` for others) | Streak, best, total, next reward |
| `/rewards reset <player>` | `nexusrewards.admin.reset` | Delete all reward data of a player |
| `/rewards setstreak <player> <days>` | `nexusrewards.admin.reset` | Set an online player's streak (the next claim continues it) |
| `/rewards reload` | `nexusrewards.admin.reload` | Reload |

Name and aliases (`daily`, `reward`) are set in `config.yml`.

## Permissions

| Node | Default | |
|---|---|---|
| `nexusrewards.use` | everyone | Menus |
| `nexusrewards.daily` | everyone | Claim daily rewards |
| any `permission:` in rewards.yml | – | Required for that playtime or rank reward (e.g. `nexusrewards.rank.vip`) |
| `nexusrewards.bypass.ip-limit` | op | Not limited by `max-daily-claims-per-ip` |
| `nexusrewards.admin` | op | others, reset, reload |

## rewards.yml

```yaml
daily:
  reset: calendar          # or rolling
  timezone: server         # or e.g. Europe/Amsterdam
  reset-streak-on-miss: true
  cycle: true
  streak-bonus: { percent-per-day: 5, max-percent: 50 }   # 0 = off
  days:
    1: { name: "<#4F8CFF>Day 1", icon: BREAD, lore: ["<gray>16 bread"], rewards: { items: [ { material: BREAD, amount: 16 } ], money: 100 } }
    # ... 2 to 7
streak-milestones:
  7: { name: "<#FFB86B>One week streak", rewards: { items: [ { material: DIAMOND, amount: 5 } ] } }
playtime:
  first-hour: { name: "First hour", icon: CLOCK, minutes: 60, rewards: { money: 250 } }
  every-two-hours: { name: "Every 2 hours", icon: EMERALD, minutes: 120, repeat: true, rewards: { money: 200 } }
week-starts: MONDAY
weekly:
  weekly-supplies: { name: "Weekly supplies", icon: BARREL, rewards: { items: [ { material: COOKED_BEEF, amount: 32 } ], money: 750 } }
  vip-weekly: { name: "VIP weekly", icon: EMERALD_BLOCK, permission: nexusrewards.rank.vip, rewards: { ... } }
monthly:
  monthly-chest: { name: "Monthly chest", icon: ENDER_CHEST, rewards: { items: [ { material: DIAMOND_BLOCK } ], money: 5000 } }
rank-rewards:
  vip: { name: "VIP daily", icon: GOLD_BLOCK, permission: nexusrewards.rank.vip, cooldown-seconds: 86400, rewards: { money: 500 } }
```

`config.yml`: `rewards.when-inventory-full` (`refuse` or `drop`), `notify.on-join`, `menu.show-locked-rewards`,
`anti-exploit` (`count-afk-playtime`, `afk-after-minutes`, `save-playtime-every-minutes`,
`max-daily-claims-per-ip`, `min-playtime-minutes`), `history.size`.

## Storage

Tables `nexus_reward_streaks` (streak, best, total, last claim, active playtime), `nexus_reward_claims` (playtime,
rank, weekly and monthly claims), `nexus_reward_history` (every claim) and `nexus_reward_ip_claims` (hashed
addresses, kept for the current day only). All reads and writes run off the main thread.

## Placeholders

`%nexus_rewards_streak%`, `best_streak`, `total`, `daily_ready`, `next_daily`, `claimable`, `playtime` (active),
`next_weekly`, `next_monthly`.

## Upgrading from 1.0 (Phase 2 and earlier)

Streaks, claims and playtime are kept (migration 2 adds a column and two tables). `rewards.yml` is your content
and is **never** changed on update, so add `streak-bonus`, `week-starts`, `weekly:` and `monthly:` yourself (copy
them from the default file in the JAR). Missing `config.yml` and `menus.yml` keys are added automatically, but the
existing `rewards` menu layout is kept: add the letters for the Weekly (`W`), Monthly (`M`) and History (`H`)
buttons to it, or delete `menus.yml` for a fresh one. **Behaviour change:** playtime rewards now ignore AFK time;
set `anti-exploit.count-afk-playtime: true` to keep the old behaviour.
