# NexusLeaderboards

Rankings for kills, deaths, killstreaks, kill/death ratio, playtime, balance, auction activity and guild level, with
placeholders, menus and hologram displays.

Requires **NexusCore** and **NexusMenus**. Optional: **NexusHolograms** (ranking holograms), **NexusGuilds** (guild level),
**NexusAuction** (auction rankings read its table), an economy provider (balance), **PlaceholderAPI**.

## Who counts what

No Nexus plugin tracked kills before, so this plugin does. It records player kills and deaths in `lb_stats` with atomic updates,
keeps the current and best killstreak, and ignores a repeat kill of the same victim by the same killer inside
`anti-farm.same-victim-seconds` (the death still counts).

Rankings are snapshots recomputed every `update-interval-seconds` (or a per-ranking `interval-seconds`), off the main thread where
possible; balance is read on the main thread in small batches because economy plugins expect that.

## Commands

`/lb` (aliases `leaderboards`, `top`, `baltop`) opens the menu of rankings. `list` prints them in chat, `stats [player]`, `refresh [ranking]`, `reset <player|all confirm>`,
`hologram <ranking> [name]`, `reload`, and `/lb <ranking>` opens that ranking.

## Placeholders

- `%nexus_lb_<ranking>_<rank>_name%`, `_value%` (formatted), `_raw%`, `_uuid%`
- `%nexus_lb_<ranking>_rank%` and `_value%` for the viewing player
- `%nexus_stats_kills%`, `deaths`, `kdr`, `killstreak`, `bestkillstreak`

Rankings: `kills deaths killstreak kdr playtime balance auctionsales auctionearned guildlevel`. Turn one off, rename it or change its
interval under `metrics:` in config.yml. Other plugins can add rankings through `MetricRegistry`.

## Holograms

`/lb hologram kills` creates a hologram with a title and ten lines that use the placeholders above and refresh on the hologram's interval.
The title and line format are in config.yml under `hologram:`.

## Permissions

`nexusleaderboards.use` (true), `nexusleaderboards.admin` (op) with `.admin.refresh .reset .hologram .reload`.

## Checked on a live server

Paper 26.3 with Mineflayer bots: kills and deaths are counted from real player kills, the same-victim window drops repeat kills, `/lb stats` and
the scoreboard placeholders show the numbers, and a ranking hologram lists the leader.

## Not verified yet

Guild level against a live NexusGuilds, balance and auction rankings against real economy and auction plugins, and the ranking menu clicks.
