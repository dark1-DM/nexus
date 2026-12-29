# NexusVotes

Receives votes from voting sites, queues them for offline players, pays rewards, and keeps streaks, monthly counts and server goals.

## What it does
- Built-in Votifier protocol 2 listener (token, HMAC-SHA256, challenge). The token is generated on first start and written to `config.yml`. Connections are rate limited per address and the message size is capped. A NuVotifier install is supported through its `VotifierEvent` (reflective bridge, no hard dependency).
- Every vote has an id built from site, name and timestamp, so a vote that a site sends twice is paid once. Votes older than `max-age-days` or from the future are refused.
- Votes for offline players wait in a queue and are paid at the next join. Payment is one transaction: the vote moves from QUEUED to PAID with a guarded update and the stats change with it.
- More than `same-address-limit` paid votes from one address in 24 hours are blocked.
- Streaks count voting days in the configured timezone. Streak rewards are paid when the streak reaches a listed number of days. Monthly counts feed `/vote top`. Server goals (a total number of votes) are paid once each through a primary key row, then run console commands, a broadcast or a reward for online players.
- Rewards use the shared reward bundle (items, money, xp, commands). Crate keys go through commands when NexusCrates is installed.

## Commands
`/vote` (menu with the sites), `/vote links`, `/vote streak`, `/vote stats [player]`, `/vote top`, `/vote test <player> [site]`, `/vote queue`, `/vote reload`. Alias `/votes`.

## Permissions
`nexusvotes.use` (default true), `nexusvotes.admin` (op).

`nexusvotes.admin` includes these, which can also be given one by one (all op): `.test` (Send a test vote), `.queue` (See how many rewards are waiting), `.reload` (reload).

## Setup
Give the voting sites your host, the `listener.port` (default 8192, open it in the firewall) and the token from `config.yml`.

## API and placeholders
`VoteService`. Placeholders `%nexus_votes_total%`, `%nexus_votes_month%`, `%nexus_votes_streak%`. Capability `admin.votes`.

## Not built
Per-site reward tables, vote reminders, a website that shows the queue.
