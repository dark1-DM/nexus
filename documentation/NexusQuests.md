# NexusQuests

Daily, weekly, story, repeatable and side quests with 16 objective types, Citizens NPC quest givers, quest chains,
prerequisites, cooldowns, quest levels, categories, notifications, menus with progress bars and an in-game editor.

Requires **NexusCore** and **NexusMenus**. Money rewards need an economy. Citizens, MythicMobs and item plugins are
optional.

## Quest types (`type:`)

| Type | How players get it |
|---|---|
| `daily` | `daily.count` random quests per day (weighted by `weight`; `0` = all), reset at midnight in `reset.timezone` |
| `weekly` | `weekly.count` random quests per week, reset on `reset.week-starts-on` |
| `story` | Done once. Usually a chain (`next`) and often given by an NPC |
| `repeatable` | Done again after `cooldown` seconds, up to `max-completions` times (0 = no limit) |
| `permanent` | Side quests, done once (shown as "Side quests") |

Older files with `category: daily|weekly|permanent` still load: without `type:`, `category` is read as the type.
With `type:` set, `category:` is a display group from `config.yml` `groups` (combat, mining...), shown in lore.

## Objectives

| Type | Counts | Targets |
|---|---|---|
| `KILL` | Mobs and players killed | entity types, `PLAYER`, `mythicmobs:<MobType>` |
| `MINE` | Natural blocks broken (not player-placed) | block materials |
| `BREAK` | Any block broken | block materials |
| `FARM` | Fully grown crops, melons, pumpkins, sugar cane... | block materials |
| `FISH` / `CRAFT` / `SMELT` | Items caught, crafted, smelted | item materials |
| `BREED` / `TAME` | Animals bred, tamed | entity types |
| `PLACE` | Blocks placed | block materials |
| `CONSUME` | Food and potions | item materials |
| `ENCHANT` | Items enchanted | item materials |
| `COLLECT` | Items in the inventory right now; `take: true` removes them on claim | materials, `nexus:` / `itemsadder:` / `mmoitems:` ids |
| `VISIT` | Reaching a place: `location: { world, x, y, z, radius }` or `{ world, from: [x,y,z], to: [x,y,z] }` | – |
| `NPC` | Right-clicking an NPC | NPC id or name |
| `COMPLETE` | Completing quests | quest ids (none = any quest) |

Targets accept wildcards (`*_ORE`) and groups (`@edible`); no targets means anything counts. Creative mode and
`tracking.disabled-worlds` don't count. Player-placed blocks are tracked by NexusCore (shared with Skills and Jobs).

## Quest keys

`name`, `icon`, `description`, `weight` (daily/weekly), `permission`, `requires` (quest ids that must be completed
first), `next` (quest that starts when this one is claimed; it requires this one), `min-level` (quest level),
`quest-xp`, `cooldown` and `max-completions` (repeatable), `npc` / `npcs` (Citizens id or name),
`accept` (must be started first; default true for NPC quests, never for daily/weekly), `turn-in-at-npc`
(default true for NPC quests), `rewards` (shared Nexus format: money, items incl. `item: nexus:<id>`, xp-levels, xp,
permissions, commands, messages, broadcast), `enabled: false`.

```yaml
quests:
  the-arrival:
    type: story
    category: exploration
    name: "<#FFB86B>The arrival"
    npc: "12"                 # Citizens NPC id 12 gives it and takes it back
    quest-xp: 50
    objectives:
      - { type: CRAFT, target: CRAFTING_TABLE, amount: 1 }
      - { type: COLLECT, targets: [BREAD, COOKED_BEEF], amount: 5, description: "Gather food" }
    rewards: { money: 200 }
    next: into-the-depths
  bounty-board:
    type: repeatable
    cooldown: 3600
    objectives:
      - { type: KILL, target: CREEPER, amount: 5 }
    rewards: { money: 250 }
```

19 example quests are included: 6 daily, 3 weekly, a 3-quest story chain, 2 repeatable and 5 side quests.

## Quest levels

Completing a quest gives its `quest-xp`. `levels.xp-formula` (default `100 * level`) and `levels.max-level` set the
levels. Quests with `min-level` unlock when the player gets there (they are told). `/quests level` shows progress.

## NPCs (Citizens)

Give a quest `npc: <id or name>` (or bind it with `/quests npc <quest>` while looking at the NPC). Right-clicking the
NPC opens its quest menu (`npcs.open-menu`): accept new quests, see progress, hand in completed ones
(`npcs.auto-turn-in` hands them in on click). NPC quests can't be accepted from `/quests` unless
`npcs.accept-anywhere: true`. Citizens is optional: without it, quests that name an NPC can only be started when
`accept-anywhere` is on, and `NPC` objectives only count for NPC plugins that mark their entities with the usual
`NPC` metadata (matched by name).

## Menus and notifications

`/quests` opens a hub with daily, weekly, story, repeatable and side quests, your quest level and completions. Lists
show available, locked (with the reason), in-progress, completed, turn-in, claimed and cooldown states with progress
bars. Click an available quest to start it, a completed one to claim it, shift-right-click an accepted one to give it
up. Progress shows in the action bar and optionally a boss bar (`notify.bossbar`). Players are reminded of unclaimed
rewards on join (`notify.join-reminder`). Everything is in `menus.yml` and `messages.yml`.

## Editor

`/quests editor` (`nexusquests.admin.edit`) lists every quest and creates new ones. Per quest: name, icon, type,
weight, min level, quest XP, cooldown, money reward, permission, next quest, NPC, objectives (add `MINE 20 IRON_ORE`
style, add "visit here", change amount, remove), on/off and delete. Changes are saved to `quests.yml` and used at once.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/quests` | `nexusquests.use` | Quest hub |
| `/quests daily` / `weekly` / `story` / `repeatable` / `permanent` | `nexusquests.use` | Open one type |
| `/quests list` | `nexusquests.use` | Progress in chat |
| `/quests accept <quest>` / `abandon <quest>` | `nexusquests.use` | Start or give up a quest that must be accepted |
| `/quests claim <quest>` | `nexusquests.use` | Claim a completed quest's reward |
| `/quests level` | `nexusquests.use` | Quest level and XP |
| `/quests top` | `nexusquests.use` | Most quests completed |
| `/quests complete <player> <quest>` | `nexusquests.admin.complete` | Complete a quest for someone |
| `/quests reroll <player>` | `nexusquests.admin.reroll` | New daily and weekly quests |
| `/quests reset <player> [quest]` | `nexusquests.admin.reset` | Reset one quest or everything (also counts and XP) |
| `/quests xp <player> <amount>` | `nexusquests.admin.xp` | Give quest XP |
| `/quests editor` / `npc <quest> [npc]` | `nexusquests.admin.edit` | Editor; bind an NPC |
| `/quests reload` | `nexusquests.admin.reload` | Reload |

Aliases `quest` and `q`.

## API

`QuestCompleteEvent` (after a quest is completed) and `QuestAcceptEvent` (cancellable) in `dev.nexus.quests.event`.

## Storage

- `nexus_quest_progress`: player, quest, period (`D2026-01-14`, `W2026-01-12`, `P` for story and side quests,
  `R` for repeatable), progress, completed, claimed.
- `nexus_quest_stats` (v2): completions and last completion per player and quest.
- `nexus_quest_players` (v2): quest XP.

Migration 2 only adds tables and fills `quest_stats` from rows already completed, so existing progress counts toward
`COMPLETE` objectives and `/quests top`. All writes are off the main thread.

## Placeholders

`%nexus_quests_daily_completed%`, `weekly_completed`, `story_completed`, `repeatable_completed`,
`permanent_completed`, `claimable`, `daily_reset`, `weekly_reset`, `level`, `xp`, `xp_needed`, `completions`,
`completions_<quest>`.
