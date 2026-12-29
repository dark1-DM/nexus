# NexusEvents

Timed competitions that count what players already do. Needs NexusCore and NexusMenus; prizes in money need NexusEconomy.

Each event in `config.yml` has a type (`MOB_KILL`, `BLOCK_BREAK`, ...) and optional `keys` to narrow it (for example only logs), a length, a schedule (`every-minutes` or fixed `daily-at` times), a `min-score` and prizes per rank (money and/or console commands). Scores come from NexusCore progress events, so any plugin that reports progress counts. Not counted: creative or spectator players, blocks a player placed themselves, and anything above `max-score-per-minute`.

The default calendar (server time): Mob Hunt every 4 hours; at 18:00 the Lumberjack Cup (Mon, Thu), Fishing Derby (Tue, Sat), Mining Rush (Wed, Sun) and Harvest Festival (Fri); on Saturday also Breeding Day (15:00) and PvP Hour (20:00). Upgrading adds the new events and the `days` and `participation` settings to an existing `config.yml`; set `enabled: false` on any you don't want, and check the `days` it gave your own `lumberjack` and the participation money it added.

- `mode: community` events (The Great Dig on Sunday 14:00, Monster Siege on Saturday 16:00) have one server-wide `target`. Reaching it ends the run within a few seconds and pays everyone with `min-score`; a missed target pays nothing, also when an admin stops the run.
- `mode: world` events happen at a random place on open ground, never in a NexusClaims claim or a NexusWorld, WorldGuard or GriefPrevention area that NexusClaims or NexusCore can see: Supply Drop (daily 12:00, first to open it), Treasure Hunt (Friday 16:00, five caches), King of the Hill (Sunday 19:00, a point for every second alone on it) and Boss Invasion (Saturday 19:00, needs NexusBosses; ranked by damage). Blocks and bosses are removed when the run ends, when the plugin stops and after a crash; a run cut by a restart gets a new place.
- `days` limits a schedule to some weekdays. `participation` pays everyone over `min-score` who won no rank prize. In `PLAYER_KILL` events the same victim counts once per run (`unique-victims`; a restart forgets who was counted).
- A boss bar shows the time left and your rank (`bossbar.enabled`), and the server is told when 10, 5 and 1 minutes are left (`announce-minutes-left`).
- `/event editor` (admin) switches events on and off, changes length, schedule, minimum score and prizes, and starts or stops them. Changes are saved to `config.yml`; a run already going on keeps its old settings. Console commands in prizes are edited in the file.
- `/event` opens the list, `/event list` prints it, `/event top <event>` prints the standings.
- Admin: `/event start <event>`, `/event stop <event>` (ends it and pays), `/event reload`.
- The leaderboard menu pages through everybody (21 per page). A finished event shows its last results.

When an event ends, what it owes is stored in the same transaction. A prize whose money payment fails (no economy, balance limit) stays owed and is tried again every minute, and it is paid one time only. Scores are written to the database about every five seconds; a crash can lose those seconds of score, not a prize.
Known limits: one run of an event at a time; standings live in the memory of the server that runs the event (a second server does not see them until the run ends).
Permissions: `nexusevents.use` (true), `nexusevents.admin` (op).
