# NexusMentors

Pairs new players with experienced ones, pays the mentor for what the new player reaches, and keeps a private pair chat that staff can read.

## What it does
- Players apply as mentors (`/mentor apply`). With `mentor.auto-approve: true` they are active at once if they pass `mentor.min-playtime-hours`, otherwise staff approve (`/mentor pending`, `approve`, `revoke`).
- New players use `/mentor request` and wait in a queue. A mentor takes one with `/mentor accept <player>` up to `mentor.max-mentees` (only players under `mentee.max-playtime-hours` can ask; `auto-match` can pair them at once). Pairs from the same address and blocked players are refused.
- `/mentor chat <message>` is a plain-text private channel inside the pair. It is logged, and holders of `nexusmentors.spy` see every message.
- Milestones (playtime minutes, progress events such as a number of kills, graduation) are reached by the new player. Each milestone is stored once per new player (primary key mentee + milestone), so changing mentors never pays it twice. The mentor's reward is owed in a row and claimed with one guarded update before it is given. `mentor.daily-reward-cap` limits the milestones a mentor is paid for per day.
- `/mentor report <text>` tells staff. A pair ends with `/mentor stop` or when the new player reaches `mentee.graduate-after-hours` of playtime.

## Commands
`/mentor` (menu), `apply`, `request`, `cancel`, `queue`, `browse`, `accept <player>`, `stop [player]`, `chat <message>`, `report <text>`, `toggle`, `status`, staff: `approve`, `revoke`, `pending`, `reload`. Aliases `/mentors`, `/mc`.

## Permissions
`nexusmentors.use` (default true), `nexusmentors.mentor`, `nexusmentors.spy` (op), `nexusmentors.staff` (op), `nexusmentors.admin` (op).

## Not built
Voice or in-world guided tours, ratings of mentors by new players.
