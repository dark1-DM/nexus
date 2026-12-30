# NexusGuilds

Persistent guilds with ranks, a bank, levels, a home, guild chat, history and a ranking, with a full GUI.
Requires **NexusCore** and **NexusMenus** (API version 9); money features use Vault or NexusEconomy.

## Installing

Put `NexusGuilds-2.0.0.jar` in `plugins/` next to NexusCore and NexusMenus and restart. NexusGuilds creates
`plugins/NexusGuilds/config.yml`, `messages.yml` and `menus.yml` and stores everything in the shared Nexus database
(tables `nexus_guilds`, `nexus_guild_members`, `nexus_guild_log`; SQLite or MySQL as configured in NexusCore).
Guilds are loaded into memory at start-up and every change is written to the database at once. **One server per
database:** the cache is not synchronised between servers (the bank itself is updated with guarded SQL, so balances
stay correct, but member and rank changes made on another server appear only after a restart).

## For players

- `/guild` opens the **guild menu** (or the start menu when you have no guild: create, invitations, open guilds, ranking).
  The guild menu shows name, tag, leader, level, members, bank and message of the day, and has buttons for members,
  invite, bank, upgrade, home, guild chat, settings, ranking and leave. Buttons your rank may not use are hidden.
- **Ranks:** member, officer, leader. `ranks.*` in `config.yml` sets the lowest rank for each action; the leader can
  always do everything.
- **Bank:** `/guild deposit <amount>` and `withdraw <amount>`, or the bank menu with quick amounts (`bank.quick-amounts`)
  and "type an amount". The bank history is in `/guild history` (last `log.size` lines). Deposits are never free, not
  even with `nexusguilds.bypass.cost`.
- **Levels:** the leader pays the next level from the bank (`levels.*`) to raise the member limit.
- **Home:** officers set it, members teleport with the NexusCore warm-up, cooldown and safety check.
- **Guild chat:** `/gc <message>` or `/gc` to switch your normal chat to the guild. The tag is available as
  `%nexus_guild_tag%`.
- **Open guilds:** a leader may open the guild so anyone can `/guild join <name>`; otherwise by invitation
  (clickable accept/decline in chat, expires after `guild.invite-expire-seconds`).
- A guild disbanded with money in the bank pays the balance out to the leader.

## Commands

Names and aliases are set under `commands` (`guild`: `/guild`, `/g`, `/guilds`; `guildchat`: `/gc`).

| Command | Permission | What it does |
|---|---|---|
| `/guild` (`menu`) | `nexusguilds.use` | Opens the guild or start menu. |
| `/guild create <name> <tag>` | `nexusguilds.command.create` | Creates a guild (cost `costs.create`). |
| `/guild invite <player>`, `kick <player>`, `promote`, `demote`, `transfer <player>` | rank | Member management. |
| `/guild accept [guild]`, `deny [guild]`, `invites` | `nexusguilds.use` | Invitations. |
| `/guild join <guild>` | `nexusguilds.command.join` | Joins an open guild. |
| `/guild leave`, `disband` | `nexusguilds.use` | Leave or disband (leader). |
| `/guild rename <name>`, `tag <tag>`, `description <text>`, `motd <text>`, `open`, `close`, `friendlyfire <on\|off>` | rank | Settings. |
| `/guild sethome`, `/guild home` | rank / `nexusguilds.command.home` | Guild home. |
| `/guild vault [page]` | rank (`vault-put`, `vault-take`) | Shared storage, with [NexusVaults](NexusVaults.md). |
| `/guild deposit <amount>`, `withdraw <amount>`, `balance`, `upgrade`, `history` | rank | Bank and levels. |
| `/guild chat [message]`, `/gc` | `nexusguilds.command.chat` | Guild chat. |
| `/guild info [guild]`, `members [guild]`, `list`, `top` | `nexusguilds.use` | Information and ranking. |
| `/guild spy` | `nexusguilds.admin.spy` | Reads other guilds' chat. |
| `/guild forcedisband <guild>` | `nexusguilds.admin.disband` | Disbands any guild (audited). |
| `/guild reload` | `nexusguilds.admin.reload` | Reloads config, messages and menus. |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusguilds.player` | everyone | Everything a normal player needs. |
| `nexusguilds.use` | everyone | `/guild`, menus, invitations, rank-based actions. |
| `nexusguilds.command.create` / `join` / `chat` / `home` | everyone | The matching sub-commands. |
| `nexusguilds.admin` | op | All admin permissions: `.spy`, `.disband`, `.reload`. |
| `nexusguilds.bypass.cooldown` / `delay` | op | Guild home without cooldown / warm-up. |
| `nexusguilds.bypass.cost` | op | Create, rename and tag without fees. |
| `nexusguilds.bypass.closed` | op | Join a guild that is not open. |

## Configuration

`guild.*` (name and tag patterns, blocked names, description and motd lengths, invite expiry, open guilds,
friendly fire), `costs.*`, `ranks.*`, `levels.*`, `bank.*` (enabled, `max-balance`, quick amounts), `home.*`, `chat.*`,
`log.size`, `top.size`, `commands.*`. Every key is used. Texts: `messages.yml`; layouts: `menus.yml`.

## Developers

`NexusGuilds.guilds()` returns the `GuildService` (`guildOf(UUID)`, `sameGuild(a, b)`, ...). Events: `GuildCreatedEvent`,
`GuildMemberJoinedEvent`, `GuildMemberLeftEvent`, `GuildDisbandedEvent`. Placeholders (PlaceholderAPI):
`%nexus_guild_in_guild%`, `_name`, `_tag`, `_rank`, `_level`, `_members`, `_max_members`, `_online`, `_bank`, `_leader`, `_motd`. Money moves only through guarded SQL (`bank >= ?` for withdrawals, `bank + ? <= max` for
deposits), so two players acting at once can't overdraw or overfill the bank.

## Tested

- 20 unit tests (MockBukkit): create/invite/join, ranks, bank limits and races, levels, home, chat, disband payout,
  friendly fire, menus end to end, no raw placeholders in any menu.
- Live on Paper 26.3 with MariaDB (`s6.js`): create, invitation, accept, deposit and wallet balance, member can't
  withdraw, menu title, members menu, guild chat, leave; after a server restart the guild and its bank (500) are
  still there.
- Found live and fixed: the guild menu title showed the raw text `<guild>`.
- Not covered live: levels/upgrade, guild home teleport, friendly fire in combat, rename/tag. Bedrock clients were not
  used in this run.
