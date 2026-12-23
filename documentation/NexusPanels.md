# NexusPanels

Overview panels that read what the other Nexus plugins already know. Two are for players, three for staff. Requires
**NexusCore** and **NexusMenus**; everything else is optional, and a panel tile whose plugin is missing shows as
*not installed* instead of failing.

| Panel | Command | Permission | Reads from |
|---|---|---|---|
| My stats | `/mystats [player]` (`/profilehub`, `/stats`) | `nexuspanels.profile` (`.others` for another player) | NexusCore, Economy, Bank, Jobs, Skills, Pets, Quests, Profiles |
| My day | `/myday` (`/today`) | `nexuspanels.myday` | NexusRewards (daily list), Quests |
| Moderation | `/modpanel` (`/staffpanel`) | `nexuspanels.moderation` | NexusModeration |
| Economy overview | `/econpanel` (`/economypanel`) | `nexuspanels.economy` | NexusEconomy |
| Server health | `/healthpanel` (`/serverhealth`) | `nexuspanels.health` | NexusPluginManager, NexusAnalytics |

`/panels` opens a list of the panels you may use. `nexuspanels.player` (default for everyone) covers the two player
panels, `nexuspanels.staff` (default op) the rest. `/panels reload` needs `nexuspanels.reload`. The three staff panels also
appear in the NexusAdmin dashboard's section list, and the player panels in the NexusHub menu. Panels opened from either
get a back button to it. Names and aliases of the commands are in `config.yml`.

## What each panel shows

- **My stats:** playtime, wallet and rank, bank, jobs, power level, pets and quest progress. Each tile opens that plugin's
  own menu. On another player's page the tiles are read only.
- **My day:** one tile per source of the daily list (rewards, quests, votes, salary) with its entries, the button that claims
  everything ready (the same claim and streak bonus as `/rewards today`) and the quest level with the reset times.
- **Moderation:** open reports and how long the oldest waited, the latest punishments, a player search. A player's page
  shows the ban and mute in force, warnings inside the escalation window and the last punishments, with buttons to warn, kick,
  mute, ban and lift. The buttons ask for the reason (and the length) in chat and run the real NexusModeration command as
  the staff member, so its permissions, exemptions and log apply. Mute, ban and lifting ask for confirmation first.
- **Economy overview:** money in circulation, accounts, average, the five richest players, and money in and out over
  `economy-days` days by source, with a small chart. Payments between players are not counted, they only move money.
- **Server health:** TPS (1, 5 and 15 minutes), tick time, memory, uptime, players, loaded chunks and entities, plugin errors
  (NexusPluginManager) and the week's peak, new players and daily activity (NexusAnalytics). A figure the server does not
  report is shown as `-`.

Panels refresh their numbers every `refresh-seconds` while open. Data that needs the database loads in the background and
the panel redraws when it arrives.

## Editing

Layout, texts and buttons are in `menus.yml` (NexusMenus format, works with the menu studio and with the themes of
NexusMenus). Buttons accept `action: open:<panel>`, `cmd:<command>` (`{player}` is the player the page is about) and
`refresh`; `requires: <Plugin>` and `self-only: true` are described at the top of the file. Texts of the chat questions are in
`messages.yml`.

## Notes for developers

`NexusPanels` talks to the optional plugins only through small classes (`EconomySource`, `ModerationSource`, `BankSource`,
`HealthSource`) that are used after checking the plugin is enabled, so a missing plugin never causes a class loading error.
`AccountRepository.flows(since)` in NexusEconomy gives the grouped history rows the economy panel uses.
