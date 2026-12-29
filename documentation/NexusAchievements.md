# NexusAchievements

Achievements, titles and badges. They are counted from NexusCore's shared progress events (the same ones Quests, Skills and Jobs use), so blocks that players placed themselves are skipped and nothing is counted twice. Needs NexusCore and NexusMenus.

## achievements.yml
Each entry: `name`, `description`, `category`, `icon`, `hidden` (shown only once done), `type` (a progress type; `CUSTOM` for ids other plugins report with `CustomProgress.fire`), `keys` (materials, entities, `*` wildcards, `@groups`), `amount`, `ignore-player-placed`, `requires` (other achievements; only progress made after they are done counts), `title` (MiniMessage text), `badge` (short symbol), `rewards` (same format as quests: money, xp-levels, items, commands) and `announce`.

## Titles and badges
Achievements owns the chosen title and badge. Profiles (and any other plugin) reads them through `AchievementService.titleText(uuid)`, `badge(uuid)` or `summary(uuid)` (works for offline players). A title or badge that is no longer earned is not shown.

## Commands
`/achievements` (menu), `titles` (menu), `info <id>`, `title <id|none>`, `badge <id|none>`; admin: `grant`, `revoke`, `progress <player> <id> <n>`, `reload`. Aliases `/ach`, `/advancements`.

## Permissions
`nexusachievements.use` (default true), `nexusachievements.admin` (op).

`nexusachievements.admin` includes these, which can also be given one by one (all op): `.players` (Grant and revoke achievements and set progress), `.reload` (reload).

## Saving
Progress of online players is held in memory, saved every 30 seconds, on quit, on shutdown and at once when something unlocks. With several servers on one database a player's progress is loaded when they join; two servers do not merge progress made at the same time.

## API
`AchievementService` (Bukkit service), `AchievementUnlockedEvent` (main thread, after rewards).
