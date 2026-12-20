# NexusPluginManager

An overview of every plugin on the server, with checks and a few maintenance tools. Needs NexusCore and NexusMenus. It never reloads, edits or disables another plugin.

- `/pm` (aliases `/pluginmanager`, `/npm`) opens the dashboard for players and prints a text summary on the console. The name and aliases are set under `commands.pm` in `config.yml`; EssentialsX also uses `pm`, and with NexusCore's command take-over on, `/pm` belongs to this plugin.
- `/pm plugins`: every plugin, paged (`display.page-size`). `/pm info <plugin>`: version, dependencies, commands and permissions.
- `/pm dependencies`: missing or disabled dependencies and load-order problems. `/pm integrations`: which third-party plugins Nexus found and what it does with each.
- `/pm errors`: warnings and errors from the server log, grouped by fingerprint (`errors.max-groups`, `keep-days`), stored in the database. `/pm errors clear` empties them.
- `/pm performance`: the cost of each plugin as seen by the server's own timings.
- `/pm config` and `/pm backup`: browse the config files of a plugin, create, verify, restore and delete zip backups in `plugins/NexusPluginManager/backups/`. Backups may contain passwords and tokens from other plugins' config files; keep that folder private. Nothing is deleted automatically (`backups.max-files`, `max-file-kb`, `max-total-mb` limit new backups).
- `/pm updates` asks Modrinth or GitHub for the newest version number of the plugins listed under `updates.sources`. Off by default; when off the plugin contacts nobody. Nothing is downloaded or installed.

Permissions: `pluginmanager.admin` (default op) holds `pluginmanager.use`, `plugins`, `info`, `dependencies`, `integrations`, `errors`, `errors.clear`, `performance`, `config`, `backup`, `backup.restore`, `backup.delete`, `reload` and `updates`.

Not verified in the Stage 11 live run: update checks against the real Modrinth and GitHub APIs (the test network blocks them).
