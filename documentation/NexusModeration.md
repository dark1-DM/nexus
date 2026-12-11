# NexusModeration

Bans, mutes, warnings, kicks, reports and a punishment history. Requires NexusCore (API 10) and NexusMenus. NexusNetwork is optional.

**Commands** (all also under `/mod <action>`): `/ban`, `/tempban <player> <length> [reason]`, `/unban`, `/mute`, `/tempmute`, `/unmute`, `/warn`, `/clearwarns`, `/kick`, `/history <player>` (menu), `/report <player> <reason>`, `/reports` (menu), `/mod reload`. Lengths: `30m`, `2h`, `7d`, `1d12h`, `1w`, `perm`. Names and aliases are set under `commands` in `config.yml`.

**How it works**
- A ban is checked when a player logs in (database read on the login thread). A banned player who is online is kicked at once.
- A mute is loaded at login and cached; chat is cancelled and the commands in `mute.blocked-commands` are refused.
- Warnings count inside `warns.window-days`. At the counts under `warns.escalation` a mute or ban is issued once (default 3 warnings = 1 h mute, 5 = 1 d ban).
- With NexusNetwork on the server, a ban, mute or lift is published on the bus (`moderation.changed`) and the other servers re-read it within about a second. The database is shared, so a ban also stops a login on any server even without the bus.
- Reasons typed by staff or players are never read as MiniMessage.
- Tables `mod_punishments`, `mod_reports`. API: the `ModerationService` (also in Bukkit's ServicesManager) with `issue(...)`, `lift(...)`, `mute(uuid)`; event `PunishmentEvent`. Capability `moderation.punish`.

**Permissions**: `nexusmoderation.ban`, `.mute`, `.warn`, `.kick`, `.history`, `.reports`, `.report` (players, default on), `.alerts`, `.exempt` (cannot be punished with commands), `.admin.reload`; `nexusmoderation.admin` has all staff nodes.

**Not built**: IP bans (no IP addresses are stored), appeals, shadow mutes, a web view. Bans are by account.

**Verified**: 23 automated MockBukkit tests (bans, tempbans, expiry, mutes incl. chat and blocked commands, relogin, escalation, exempt players, offline targets, history and report menus, injection-safe reasons, two servers through NexusNetwork). Live Paper results: see the Stage 2 report.
