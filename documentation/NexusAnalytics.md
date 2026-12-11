# NexusAnalytics

Player and server statistics. Requires NexusCore (API 10) and NexusMenus.

Stores only player ids, times and counts. No IP addresses, no chat text and no command arguments (only the command name, e.g. `command.pay`).

**Collected**: one row per session (join, leave, first visit, Bedrock yes/no, server id); every `sample-seconds` the online count, TPS, memory and entity count; daily counters by name. A crashed session ends at the last heartbeat (written once a minute).

**Report** (`/analytics report [days]`, the dashboard `/analytics`, or `AnalyticsService.report(days)`): unique players, new players, peak players online (from session overlap, so it does not depend on the sample interval), sessions, average session length, total playtime, players per day, retention (share of new players who came back the next day and after seven days; `n/a` when nobody is old enough), average TPS and the biggest counters. Days are cut at midnight in the configured `zone`.

**For other plugins**: `AnalyticsService.count("shop.sales")` (from Bukkit's ServicesManager; capability `analytics.count`). Names are cut to 64 characters and at most `max-counter-names` different names are kept.

**Other commands**: `/analytics player <name>`, `/analytics export [days]` (CSV in `plugins/NexusAnalytics/exports/`), `/analytics forget <name>` (deletes that player's sessions), `/analytics reload`. Old rows are deleted after `keep-days`. Tables `an_sessions`, `an_samples`, `an_counters`.

**Verified**: 17 automated MockBukkit tests (session open/close/crash recovery, report maths with overlapping sessions across servers, retention cohorts, zones, counters and caps, privacy of command counting, purge and forget, menu, export). Live Paper results: see the Stage 2 report.

**Not built**: charts, a web dashboard, economy or per-world statistics.
