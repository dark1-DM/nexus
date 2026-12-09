# NexusParty

Short-lived groups of players with party chat, party teleports and friendly-fire control, with a full GUI.
Requires **NexusCore** and **NexusMenus** (API version 9).

## Installing

Put `NexusParty-2.0.0-SNAPSHOT.jar` in `plugins/` next to NexusCore and NexusMenus and restart. NexusParty creates
`plugins/NexusParty/config.yml`, `messages.yml` and `menus.yml`. Parties live in memory and end when the server
stops (members get a message); the only thing stored is each player's "receive party invitations" switch, in the
NexusCore player data (so it works with SQLite and MySQL alike).

## For players

- `/party` opens the **party menu**: members with their status, an invite button (player picker), open/closed and
  friendly-fire switches for the leader, invitations, a list of open parties and Leave. Players who are not in a party
  get a start menu (create, invitations, open parties) instead.
- Click a member for the **member menu**: teleport to them, make them leader or remove them (leader only).
- Invitations arrive in chat with clickable **[Accept]** / **[Decline]** buttons and expire after
  `party.invite-expire-seconds`. Players can switch invitations off with `/party invites off` (and on again with `/party invites on`).
- `/pc <message>` sends a party message, `/pc` alone turns party chat mode on or off for your normal chat.
- Friendly fire is off by default: members can't hurt each other until the leader turns it on.
- Party teleport (`/party tp <member>`) uses the NexusCore warm-up, cooldown and safety check.
- When the leader goes offline, leadership moves to the next online member; members who stay offline longer than
  `party.offline-timeout-seconds` are removed; a party of one is disbanded (all three configurable).

## Commands

Names and aliases are set in `config.yml` under `commands` (`party`: `/party`, `/nparty`; `partychat`: `/pc`).

| Command | Permission | What it does |
|---|---|---|
| `/party` (`menu`, `gui`) | `nexusparty.use` | Opens the party or start menu. |
| `/party create [name]` | `nexusparty.command.create` | Creates a party (default name `<player>'s party`). |
| `/party invite <player>` | `nexusparty.command.invite` | Invites a player (leader). |
| `/party accept [player]`, `deny [player]` | `nexusparty.use` | Answers an invitation. |
| `/party join <leader>` | `nexusparty.command.join` | Joins an open party. |
| `/party leave` | `nexusparty.use` | Leaves your party. |
| `/party kick <player>`, `promote <player>`, `disband`, `rename <name>`, `open`, `close`, `friendlyfire <on\|off>` | `nexusparty.use` (leader only, checked in the party) | Leader actions. |
| `/party invites [on\|off]` | `nexusparty.use` | Opens your invitations, or switches receiving invitations on/off. |
| `/party chat [message]`, `/pc` | `nexusparty.command.chat` | Party message or chat mode. |
| `/party tp <member>` | `nexusparty.command.tp` | Teleports to a member. |
| `/party info [player]` | `nexusparty.use` (`nexusparty.admin.info` for others) | Shows a party. |
| `/party list` | `nexusparty.admin.list` | Lists every party. |
| `/party spy` | `nexusparty.admin.spy` | Reads the chat of other parties. |
| `/party forcedisband <player>` | `nexusparty.admin.disband` | Disbands a party. |
| `/party reload` | `nexusparty.admin.reload` | Reloads config, messages and menus. |

`/nexus reload party` also reloads it. Everything tab-completes.

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusparty.player` | everyone | Everything a normal player needs. |
| `nexusparty.use` | everyone | Use `/party`, the menus, accept and leave. |
| `nexusparty.command.create` / `invite` / `join` / `chat` / `tp` | everyone | The matching sub-commands. |
| `nexusparty.size.<n>` / `nexusparty.size.unlimited` | nobody | Party size a leader may have (meta key `nexusparty-size` works too); default `party.default-max-size`, never above `party.max-size-cap`. |
| `nexusparty.admin` | op | All admin permissions: `.list`, `.info`, `.spy`, `.disband`, `.reload`. |
| `nexusparty.bypass.cooldown` / `delay` | op | Party teleports without cooldown / warm-up. |
| `nexusparty.bypass.invites-off` | op | Invite players who switched invitations off. |
| `nexusparty.bypass.invite-range` | op | Ignore `party.invite-range`. |
| `nexusparty.bypass.closed` | op | Join a party that is not open. |

## Configuration

`config.yml` (every key is used): `party.default-max-size`, `max-size-cap`, `name-pattern`, `invite-expire-seconds`,
`offline-timeout-seconds`, `pass-leader-when-offline`, `disband-when-alone`, `default-friendly-fire`,
`allow-friendly-fire-toggle`, `allow-open-parties`, `invite-range`; `teleport.enabled`, `delay-seconds`,
`cooldown-seconds`; `chat.enabled`; `commands.*`. Texts are in `messages.yml`, the menu layouts in `menus.yml`
(texts under `menus:` in `messages.yml`, translatable through `lang/`).

## Developers

`NexusParty.parties()` returns the `PartyService` (`partyOf(UUID)`, `sameParty(a, b)`, ...). Events:
`PartyCreatedEvent`, `PartyMemberJoinedEvent`, `PartyMemberLeftEvent`, `PartyDisbandedEvent`. Placeholders
(PlaceholderAPI): `%nexus_party_in_party%`, `_name`, `_size`, `_max`, `_leader`, `_is_leader`, `_online`.

## Tested

- 16 unit tests (MockBukkit): create/invite/accept, limits, leader hand-over, offline timeout, friendly fire, chat,
  teleports, menus end to end, no raw placeholders in any menu.
- Live on Paper 26.3 (bots, `testing/ingame/s6.js`): create, invitation, accept, menu lists both members, shift-click
  can't take menu items, party chat reaches the other member, leave announced, no invites without a party.
- Not covered live: party teleport, friendly fire in combat, open parties, offline timeout. Bedrock clients were not
  used in this run (menus are plain chest menus with single-tap buttons).
