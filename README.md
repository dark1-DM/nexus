# Nexus

A modular, from-scratch plugin ecosystem for Paper Survival Multiplayer servers. Every Nexus plugin is a
separate JAR built on one shared library, **NexusCore**, plus the shared menu plugin **NexusMenus**, so storage,
messages, menus, teleports and integrations behave the same everywhere.

Release candidate 2.0.0: 80 modules (NexusCore, NexusMenus and 78 plugins) built from one source tree. The plugins are independent
JARs; install the ones you want. Each has a guide in [documentation](documentation/).

| Group | Plugins |
|---|---|
| Foundation | NexusCore, NexusMenus, NexusNetwork, NexusPermissions, NexusWorld, NexusWorlds, NexusLoot, NexusMobs, NexusInstances, NexusSeasons, NexusNotifications, NexusPluginManager, NexusAdmin |
| Economy | NexusEconomy, NexusShop, NexusAuction, NexusBank, NexusVaults, NexusPlayerShops, NexusContracts, NexusBusinesses, NexusTrade, NexusMail, NexusReputation, NexusStore |
| Land and governance | NexusClaims, NexusTowns, NexusAlliances, NexusGuilds, NexusParty, NexusEvents |
| Player basics | NexusEssentials, NexusHomes, NexusWarps, NexusSpawn, NexusKits, NexusRewards, NexusCrates, NexusFriends, NexusChat, NexusProfiles, NexusAchievements, NexusCosmetics |
| Progression | NexusOrigins, NexusSkills, NexusJobs, NexusClasses, NexusTalents, NexusEnchants, NexusForge, NexusMagic, NexusItems, NexusQuests |
| World and professions | NexusStructures, NexusExploration, NexusPets, NexusMounts, NexusFarming, NexusFishing, NexusMines, NexusAlchemy, NexusCooking |
| Combat and endgame | NexusCombat, NexusBosses, NexusDungeons, NexusDuels, NexusGraves |
| Servers and display | NexusNPC, NexusHolograms, NexusPortals, NexusLeaderboards, NexusScoreboard, NexusHub, NexusPanels |
| Community | NexusVotes, NexusRelationships, NexusMentors |
| Operations | NexusModeration, NexusAntiExploit, NexusAnalytics, NexusDiscord |

What was and was not tested for this release is in [RELEASE.md](documentation/RELEASE.md).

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
2. Put `NexusCore-2.0.0.jar` and `NexusMenus-2.0.0.jar` in `plugins/`. Every other Nexus plugin needs both.
3. (Optional) install Vault plus an economy plugin, PlaceholderAPI, LuckPerms, Geyser/Floodgate.
4. Start the server. NexusCore creates `plugins/NexusCore/config.yml`, `integrations.yml`, `messages.yml` and
   `data/nexus.db`; NexusMenus creates `plugins/NexusMenus/config.yml`, `menus.yml` and `messages.yml`.
   Upgrading from an older NexusCore: your `gui.yml` is copied to NexusMenus' `menus.yml` automatically.
5. To use MySQL: set `database.type: mysql`, fill in `database.mysql`, then restart (changing the database type needs a restart).
6. Add the Nexus plugins you want to `plugins/` and restart: `NexusEconomy`, `NexusHomes`, `NexusWarps`, `NexusShop`, `NexusAuction`,
   `NexusClaims`, `NexusKits`, `NexusRewards`, `NexusQuests`, `NexusCombat`, `NexusCrates`, `NexusSpawn`,
   `NexusOrigins`, `NexusSkills`, `NexusJobs`, `NexusItems`, `NexusCosmetics`, `NexusDiscord`, `NexusAdmin` (each `-2.0.0.jar`). Any combination works. Shop and Auction need money: NexusEconomy, or Vault plus an economy plugin; the others only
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

The plugin JARs are written to `<module>/target/`, e.g. `NexusCore/target/NexusCore-2.0.0.jar`
(ignore `original-*.jar`) and likewise `Nexus<Name>/target/Nexus<Name>-2.0.0.jar` for every other module.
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
- [NexusHub guide](documentation/NexusHub.md) – the player menu, per-plugin guides, menu NPC, catalog
- [NexusPanels](documentation/NexusPanels.md) – profile, daily, moderation, economy and server health panels
- [NexusEssentials guide](documentation/NexusEssentials.md) – teleport requests, random teleport, /back, everyday commands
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
- [Release notes and test status](documentation/RELEASE.md)
- [Changelog / test report](documentation/CHANGELOG.md)
- Every plugin has its own guide, `documentation/<PluginName>.md`
