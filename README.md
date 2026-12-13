# Nexus

A modular, from-scratch plugin ecosystem for Paper Survival Multiplayer servers. Every Nexus plugin is a
separate JAR built on one shared library, **NexusCore**, plus the shared menu plugin **NexusMenus**, so storage,
messages, menus, teleports and integrations behave the same everywhere.

The full roadmap (21 plugins in six phases) is in the plan document. Phase 1 (NexusCore + NexusMenus), Phase 2 (Economy, Homes, Warps, Spawn, Kits), Phase 3 (Shop, Auction, Claims, Crates, Rewards), Phase 4 (Origins, Skills, Jobs, Items, Quests and Combat upgrades) Phase 5 (Cosmetics, Discord, Admin) and Phase 6 (external integrations, Bedrock, performance and security testing, release) are done: all 21 plugins are released as 1.0.0.

| Plugin | Status |
|---|---|
| NexusCore | Stage 1 – done; Phase 1 rework (languages, admin log, progress events, 31 integrations) |
| NexusMenus | Phase 1 – split from NexusCore, Bedrock forms |
| NexusEconomy | Phase 2 – new: balances, payments, history, menu, Vault/VaultUnlocked, EssentialsX import |
| NexusWarps, NexusHomes | Stage 2 – done; Phase 2: warp categories and prices, per-world home rules, EssentialsX import |
| NexusShop, NexusAuction | Stage 3 – done; Phase 3: shop stock, limits, confirmations and log; auction DB transactions, categories, history, moderation |
| NexusClaims | Stage 4 – done; Phase 3: claim blocks, transfers, staff list, WorldGuard/GriefPrevention compatibility and GP import |
| NexusKits, NexusRewards | Stage 5 – done; Phase 2: in-game kit editor, timed kits, EssentialsX import; Phase 3: weekly/monthly rewards, streak bonus, history, anti-exploit |
| NexusQuests | Stage 6 – done; Phase 4: story and repeatable quests, Citizens NPCs, 16 objective types, quest levels, chains, editor |
| NexusCombat | Stage 7 – done; Phase 4: safe zones (config and WorldGuard), logout bodies, combat events, item rules |
| NexusCrates | Stage 8 – done; Phase 3: crate editor, statistics, crash-safe exactly-once prizes |
| NexusSpawn | Stage 9 – done; Phase 2: world-specific spawns, onboarding, EssentialsSpawn import |
| NexusOrigins | Phase 4 – new: origins with attributes, effects, passives, abilities, levels, origin recipes, editor |
| NexusSkills | Phase 4 – new: nine skills, bonuses, rewards, leaderboards, AuraSkills hand-over |
| NexusJobs | Phase 4 – new: eight jobs, salaries, perks, daily limits, editor, Jobs Reborn hand-over and import |
| NexusItems | Phase 4 – new: custom items with abilities, effects, restrictions, recipes; ItemsAdder/MMOItems/MythicMobs ids |
| NexusCosmetics | Phase 5 – new: particles, trails, join/kill/victory effects, pets, previews, buying |
| NexusDiscord | Phase 5 – new: Discord through DiscordSRV or webhooks, announcements, staff log, status message, Discord commands |
| NexusAdmin | Phase 5 – new: `/nexus admin` dashboard for players, every plugin, integrations, database, log and debug tools |
| NexusNPC | CookieSMP expansion: player and mob NPCs, click actions, dialogs, Citizens import |
| NexusHolograms | CookieSMP expansion: text and item holograms, per-player visibility, DecentHolograms import |
| NexusPortals | CookieSMP expansion: box portals between worlds and spawns |
| NexusLeaderboards | CookieSMP expansion: kill/death/streak tracking and rankings with placeholders and holograms |
| NexusScoreboard | CookieSMP expansion: sidebar and tab text with layouts per world and permission |
| Shop admin editor, integration testing | Stage 10 – done |
| Integrations, Bedrock, performance, security | Phase 6 – WorldEdit claim selections, BlueMap markers, DecentHolograms crate holograms; tested live with 17 external plugins, a Bedrock client, 40 players and a security pass |
| NexusParty | Social plugins (2.0) – new: parties, party chat, friendly-fire control, teleports, open parties, GUI |
| NexusGuilds | Social plugins (2.0) – new: guilds with ranks, bank, levels, home, chat, history, ranking, GUI |
| NexusMail | Social plugins (2.0) – new: offline mail with item and money attachments, mailbox/compose menus, block list |
| NexusTrade | Social plugins (2.0) – new: two-player trade window with confirmation countdown, money, tax/fee, trade log |

## Version compatibility

| | Supported |
|---|---|
| Server | **Paper 26.3** (any build). Paper forks such as Purpur that keep the Paper API should work but are not tested. Spigot and Folia are not supported. |
| Java | **25** (required by Minecraft/Paper 26.x) |
| Vault | 1.7.x API, with any Vault economy (EssentialsX, CMI, …) – optional |
| PlaceholderAPI | 2.11+ – optional |
| LuckPerms | 5.x – optional (any permissions plugin works) |
| Geyser / Floodgate | Floodgate 2.2+ – optional; menus are standard chest GUIs, which Geyser shows to Bedrock players, or native forms with `bedrock.forms: true` in NexusMenus. Tested with a scripted Bedrock client through Geyser 2.12.1 + Floodgate 2.2.5 |
| Other plugins | 31 plugins are detected; see [INTEGRATIONS.md](documentation/INTEGRATIONS.md) |
| Database | SQLite (built in, default) or MySQL 8 / MariaDB 10.5+ |

## Installing

1. Stop the server.
2. Put `NexusCore-1.0.0.jar` and `NexusMenus-1.0.0.jar` in `plugins/`. Every other Nexus plugin needs both.
3. (Optional) install Vault plus an economy plugin, PlaceholderAPI, LuckPerms, Geyser/Floodgate.
4. Start the server. NexusCore creates `plugins/NexusCore/config.yml`, `integrations.yml`, `messages.yml` and
   `data/nexus.db`; NexusMenus creates `plugins/NexusMenus/config.yml`, `menus.yml` and `messages.yml`.
   Upgrading from an older NexusCore: your `gui.yml` is copied to NexusMenus' `menus.yml` automatically.
5. To use MySQL: set `database.type: mysql`, fill in `database.mysql`, then restart (changing the database type needs a restart).
6. Add the Nexus plugins you want to `plugins/` and restart: `NexusEconomy`, `NexusHomes`, `NexusWarps`, `NexusShop`, `NexusAuction`,
   `NexusClaims`, `NexusKits`, `NexusRewards`, `NexusQuests`, `NexusCombat`, `NexusCrates`, `NexusSpawn`,
   `NexusOrigins`, `NexusSkills`, `NexusJobs`, `NexusItems`, `NexusCosmetics`, `NexusDiscord`, `NexusAdmin` (each `-1.0.0.jar`). Any combination works. Shop and Auction need money: NexusEconomy, or Vault plus an economy plugin; the others only
   use it for money prices or prizes.
   Each creates its own `config.yml`, `messages.yml` and `menus.yml` in its folder.
   If NexusCore can't start (for example the MySQL server is down), each other Nexus plugin logs one line saying so
   and stays off; fix the cause shown in NexusCore's error and restart.
7. Run `/nexus` in game to open the admin panel, or `/nexus info` from the console, to check storage and integrations.

## Building from source

Requirements: JDK 25 and Maven 3.9+.

```bash
mvn clean package
```

The plugin JARs are written to `<module>/target/`, e.g. `NexusCore/target/NexusCore-1.0.0.jar`
(ignore `original-*.jar`) and likewise `Nexus<Name>/target/Nexus<Name>-1.0.0.jar` for the other nineteen.
`mvn test` runs the unit and MockBukkit server tests. The live tests against a real server (Java bots, a Bedrock
client, load and security tests) are in `testing/`; see `testing/ingame/README.md` and `testing/bedrock/README.md`.

### Upgrading

Copy the new JARs over the old ones and restart. Player data is never overwritten: each plugin upgrades its own
tables with numbered migrations (recorded in `nexus_schema_versions`), and missing config, message and menu keys are
added without touching the values you changed. Breaking changes are listed per phase in the changelog (Phase 6 has
none).

## Documentation

- [Design guide](documentation/DESIGN.md) – the shared look, menu, Bedrock and command rules
- [NexusCore guide](documentation/NexusCore.md) – features, commands, configuration, messages, languages, admin log
- [NexusMenus guide](documentation/NexusMenus.md) – menu theme, admin panel, Bedrock forms
- [Integrations](documentation/INTEGRATIONS.md) – the 31 detected plugins and what Nexus does with each
- [NexusHomes guide](documentation/NexusHomes.md) – homes, menus, commands, config
- [NexusWarps guide](documentation/NexusWarps.md) – server and player warps, menus, commands, config
- [NexusShop guide](documentation/NexusShop.md) – categories, prices, quantity menu, selling
- [NexusAuction guide](documentation/NexusAuction.md) – listings, buying, collection box, fees
- [NexusClaims guide](documentation/NexusClaims.md) – chunk claims, trust levels, flags, map
- [NexusKits guide](documentation/NexusKits.md) – kits, cooldowns, previews, in-game kit creation
- [NexusRewards guide](documentation/NexusRewards.md) – daily, playtime and rank rewards
- [NexusQuests guide](documentation/NexusQuests.md) – daily, weekly, story, repeatable and side quests, NPCs, quest levels, editor
- [NexusCombat guide](documentation/NexusCombat.md) – combat tag, combat logging and logout bodies, safe zones, PvP toggle, new-player protection
- [NexusCrates guide](documentation/NexusCrates.md) – crates, keys, animations, previews, ExcellentCrates notes
- [NexusSpawn guide](documentation/NexusSpawn.md) – spawns, first join, join messages, spawn protection
- [NexusOrigins guide](documentation/NexusOrigins.md) – origins, abilities, levels, origin recipes, editor
- [NexusSkills guide](documentation/NexusSkills.md) – skills, bonuses, rewards, AuraSkills
- [NexusJobs guide](documentation/NexusJobs.md) – jobs, payments, salaries, limits, Jobs Reborn import
- [NexusItems guide](documentation/NexusItems.md) – custom items, abilities, recipes, other plugins' items
- [NexusCosmetics guide](documentation/NexusCosmetics.md), [NexusDiscord guide](documentation/NexusDiscord.md), [NexusAdmin guide](documentation/NexusAdmin.md)
- [NexusNPC guide](documentation/NexusNPC.md), [NexusHolograms guide](documentation/NexusHolograms.md), [NexusPortals guide](documentation/NexusPortals.md), [NexusLeaderboards guide](documentation/NexusLeaderboards.md), [NexusScoreboard guide](documentation/NexusScoreboard.md)
- [Permissions](documentation/PERMISSIONS.md)
- [Developer guide](documentation/DEVELOPER.md) – using the Nexus API in a plugin
- [Changelog / test report](documentation/CHANGELOG.md)
