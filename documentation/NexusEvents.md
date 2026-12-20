# NexusEvents

Timed competitions that count what players already do. Needs NexusCore and NexusMenus; prizes in money need NexusEconomy.

Each event in `config.yml` has a type (`MOB_KILL`, `BLOCK_BREAK`, ...) and optional `keys` to narrow it (for example only logs), a length, a schedule (`every-minutes` or fixed `daily-at` times), a `min-score` and prizes per rank (money and/or console commands). Scores come from NexusCore progress events, so any plugin that reports progress counts. Not counted: creative or spectator players, blocks a player placed themselves, and anything above `max-score-per-minute`.

- `/event` opens the list, `/event list` prints it, `/event top <event>` prints the standings.
- Admin: `/event start <event>`, `/event stop <event>` (ends it and pays), `/event reload`.
- The leaderboard menu pages through everybody (21 per page). A finished event shows its last results.

Prizes are claimed through NexusCore's `once()` per (run, player), so a rank is paid one time even if the server restarts while the event ends. Scores are written to the database about every five seconds; a crash can lose those seconds of score, not a prize.
Known limits: one run of an event at a time; standings live in the memory of the server that runs the event (a second server does not see them until the run ends).
Permissions: `nexusevents.use` (true), `nexusevents.admin` (op).
