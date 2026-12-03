# NexusDiscord

Posts what happens on the server to Discord and answers commands typed in Discord. It works **through DiscordSRV**
(when installed) or through **Discord webhooks**, so NexusDiscord never needs a bot token of its own.

Requires **NexusCore**. Optional: **DiscordSRV** (sending with its bot, Discord commands, account links),
**NexusAuction**, **NexusCrates**, **NexusQuests** (their announcements). DiscordSRV is not required: with webhooks
alone everything except Discord commands and account links works.

## Transports

`transport.mode` in `config.yml`:

| Mode | What happens |
|---|---|
| `auto` (default) | Each channel uses DiscordSRV when it has a `discordsrv` target and DiscordSRV is installed (messages wait while DiscordSRV connects), otherwise its `webhook`. |
| `discordsrv` | Only DiscordSRV. |
| `webhook` | Only webhooks. |

Webhooks are sent on a background thread (never on the server thread), in order, with a bounded queue per webhook
(`queue-size`; when full the oldest message is dropped and counted), Discord's rate limits are waited out and server
errors retried (3 attempts). When the server stops, NexusDiscord waits at most 3 seconds for queued messages. After
`/ndiscord reload` messages already queued keep being sent in the background (`reload-drain-millis`), so a reload
never waits on the server thread.

## Channels

```yaml
channels:
  events:
    discordsrv: "global"          # a DiscordSRV game channel name or a Discord channel id
    webhook: "env:NEXUS_EVENTS_WEBHOOK"
```

Channels `chat`, `events`, `announcements`, `staff` and `status` are included; add more and point events at them.

### Keeping webhook URLs secret

A webhook URL lets anyone post in that channel. NexusDiscord:
- accepts `env:NAME` instead of the URL, so the URL can live in an environment variable instead of the config;
- only accepts `https://discord.com/api/webhooks/...` URLs (and `discordapp.com`, `canary.`, `ptb.`);
- never writes webhook URLs to the console, `/ndiscord status` or the debug report (errors name the channel instead).

Never put a bot token in NexusDiscord's files: it has no use for one.

## Events

| Event | Default | Notes |
|---|---|---|
| `join`, `leave`, `chat` | `auto` | `auto` = only when DiscordSRV is not used, because DiscordSRV posts these itself. Players with `nexusdiscord.silent-join` or vanished players are not posted. |
| `first-join` | on | With the number of unique players |
| `death` | off | The death message |
| `server-start`, `server-stop` | on | |
| `staff-actions` | on | Every admin log entry (money given, warps deleted, admin dashboard actions...) to the staff channel. `actions` / `ignore` take patterns like `eco.*`. |
| `staff-note` | on | `/ndiscord staff <message>` |
| `auction-listed` | off | NexusAuction, from `min-price` |
| `auction-sold` | on | NexusAuction, from `min-price` (1000) |
| `crate-win` | on | NexusCrates; `only-broadcast` = only prizes that are broadcast in game |
| `quest-complete` | on | NexusQuests; `types` (default story quests) |

## Formats (formats.yml)

Each format has `content` and/or an `embed` (title, description, url, color, author, thumbnail, image, fields,
footer, timestamp). Placeholders are written `{player}`; every format knows `{server}`, `{online}` and `{max}`.
Text that players can influence (names, chat, item names, staff notes) is escaped so it can't break the formatting,
and mentions are switched off for every message (`allowed_mentions` is empty, and `@` in players' text can't ping),
so nobody can make the bot ping `@everyone`. Texts are cut to Discord's limits.

With `webhook-chat-as-player: true` chat over webhooks shows the player's name and head as the sender
(`avatar-url`).

## Status message

`status.enabled: true` keeps one message in the `status` channel up to date (online players, TPS, uptime, version)
every `update-seconds`. It is edited in place, not posted again; its id is kept in `data.yml`, so the same message is
edited after a restart and a new one is posted if it was deleted. When the server stops it switches to
`status-offline`.

## Discord commands (needs DiscordSRV)

`!status`, `!players`, `!profile <player>` and `!me` (the linked account), with `prefix`, the `channels` they work in
and, per command, `roles` (names or ids) and `require-linked`. `!profile` shows the values in
`discord-commands.profile` (any Nexus placeholders). Replies are in `formats.yml` `replies`.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/ndiscord` / `/ndiscord link` | `nexusdiscord.use` | Is your Discord account linked? (DiscordSRV) |
| `/ndiscord staff <message>` | `nexusdiscord.staff` | Note to the staff channel |
| `/ndiscord status` | `nexusdiscord.admin.status` | Transport, channels, sent / failed / dropped / queued, last error |
| `/ndiscord test <channel>` | `nexusdiscord.admin.test` | Test message |
| `/ndiscord reload` | `nexusdiscord.admin.reload` | Reload |

It is `/ndiscord` (alias `/nexusdiscord`) because DiscordSRV owns `/discord`.

## Placeholders

`%nexus_discord_linked%` (yes/no), `%nexus_discord_name%`, `%nexus_discord_transport%`.

## Notes

- NexusDiscord was compiled and tested against DiscordSRV 1.30.5. Its webhook transport was tested against a local
  stand-in for Discord's API (requests, rate limits, edits, failures). Posting into a real Discord server needs a
  real webhook or bot and was not part of the automated tests.
- Account links are DiscordSRV's (`/discord link`); NexusDiscord only reads them.
- If DiscordSRV stops (for example it has no bot token yet, or a plugin manager disables it), NexusDiscord notices,
  logs "DiscordSRV stopped; sending through webhooks only." and keeps posting through the webhooks. When DiscordSRV
  is enabled again it hooks in again. Checked on the live test server with DiscordSRV 1.30.5 and no token.
