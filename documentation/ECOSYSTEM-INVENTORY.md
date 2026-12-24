# Nexus ecosystem inventory

Facts read from the repository on 2026-12-21 (module `plugin.yml`, resource files, test sources). Nothing here is a quality judgement: what each plugin still lacks has to be reviewed module by module, which has not been done yet. See "Findings" at the end.

78 plugin modules. Columns: *Hard deps* are `depend`, *Menus* means a `menus.yml` ships, *Editor* means the module has an in-game editor class, *Tests* counts `@Test` methods, *LOC* counts main Java lines.

| Module | What it does | Hard deps | Menus | Editor | Tests | LOC |
|---|---|---|---|---|---|---|
| [NexusAchievements](NexusAchievements.md) | Achievements, titles and badges driven by the shared progress events. | Core, Menus | yes | no | 13 | 911 |
| [NexusAdmin](NexusAdmin.md) | The /nexus admin dashboard for the Nexus plugin ecosystem. | Core, Menus | yes | no | 11 | 1494 |
| [NexusAlchemy](NexusAlchemy.md) | Cauldron recipes, multi-dose flasks with quality, aging barrels and potion sickness. | Core, Menus | yes | no | 19 | 1575 |
| [NexusAlliances](NexusAlliances.md) | Alliances, wars and truces between guilds, towns and other organisations. | Core, Menus | yes | no | 16 | 1281 |
| [NexusAnalytics](NexusAnalytics.md) | Sessions, peak players, new players and retention, TPS and memory samples and plugin counters, with a dashboard and CSV export. | Core, Menus | yes | no | 17 | 890 |
| [NexusAntiExploit](NexusAntiExploit.md) | Server-side checks for impossible items, oversized books and signs, chat and command spam, click floods and entity floods, with a violation log. Not a movement anticheat. | Core, Menus | yes | no | 18 | 804 |
| [NexusAuction](NexusAuction.md) | Player auction house with a full GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 17 | 2898 |
| [NexusBank](NexusBank.md) | Savings accounts apart from wallets, capped daily interest, crash-safe money moves. | Core, Menus | yes | no | 24 | 1168 |
| [NexusBosses](NexusBosses.md) | Multi-phase bosses with abilities, damage rankings, anti-leech rules, rank rewards and persisted respawn timers. | Core, Menus, NexusMobs, NexusLoot | yes | no | 55 | 2803 |
| [NexusBusinesses](NexusBusinesses.md) | Businesses with owners, employees and payroll. The money lives in Bank accounts. | Core, Menus, NexusBank | yes | no | 14 | 1562 |
| [NexusChat](NexusChat.md) | Chat channels, whispers, a chat filter and a Bedrock-safe format; respects the block list. | Core, Menus | yes | no | 25 | 904 |
| [NexusClaims](NexusClaims.md) | Chunk claims with trust levels, flags, protection, claim blocks, transfers and a GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 38 | 6309 |
| [NexusClasses](NexusClasses.md) | Combat roles with specialisations, class levels, ability loadouts and balance tools. | Core, Menus | yes | no | 21 | 2045 |
| [NexusCombat](NexusCombat.md) | Combat tagging, combat-log punishment, PvP toggles and new-player protection, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 19 | 1790 |
| [NexusContracts](NexusContracts.md) | Item commissions, deliveries and bounties paid from crash-safe escrow. | Core, Menus | yes | no | 13 | 1072 |
| [NexusCooking](NexusCooking.md) | Pots, grills and cutting boards, recipes with quality, food buffs with caps, feasts and cookbooks. | Core, Menus | yes | no | 21 | 1424 |
| [NexusCore](NexusCore.md) | Shared API, storage, messaging, command and GUI framework for the Nexus plugin ecosystem. |  | no | no | 119 | 13350 |
| [NexusCosmetics](NexusCosmetics.md) | Particle effects, trails, join/kill/victory effects and cosmetic pets with menus and unlocks, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 14 | 2772 |
| [NexusCrates](NexusCrates.md) | Crates with weighted prizes, physical and virtual keys, opening animations, previews, an in-game editor and statistics, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 11 | 3303 |
| [NexusDiscord](NexusDiscord.md) | Discord bridge for Nexus (through DiscordSRV or Discord webhooks), part of the Nexus plugin ecosystem. | Core | no | no | 14 | 2519 |
| [NexusDuels](NexusDuels.md) | 1v1 duels in arenas with best-of rounds, wagers held in escrow and a ranked ladder. | Core, Menus | yes | no | 25 | 1892 |
| [NexusDungeons](NexusDungeons.md) | Procedurally assembled dungeon runs in instances, with ready checks, lives, objectives, keys, lockouts and records. | Core, Menus, NexusMobs, NexusLoot, NexusInstances, NexusStructures, NexusBosses | yes | no | 53 | 3690 |
| [NexusEconomy](NexusEconomy.md) | Player balances, payments, transaction history and a Vault economy provider for the Nexus plugin ecosystem. | Core, Menus | yes | no | 24 | 3944 |
| [NexusEnchants](NexusEnchants.md) | Custom enchantments with levels, conflicts, caps, books, anvil and enchanting table rules. | Core, Menus, NexusItems | yes | no | 17 | 1244 |
| [NexusEvents](NexusEvents.md) | Scheduled competitions counted from progress events, with leaderboards and once-only prizes. | Core, Menus | yes | no | 8 | 932 |
| [NexusExploration](NexusExploration.md) | Discovery codex, atlas, treasure maps and unique relics. Reports discoveries as events; pays nothing itself except codex page rewards. | Core, Menus | yes | no | 9 | 2090 |
| [NexusFarming](NexusFarming.md) | Crops that grow by the clock, with seasons, fertiliser, quality tiers, sprinklers and scarecrows. | Core, Menus | yes | no | 19 | 1734 |
| [NexusFishing](NexusFishing.md) | Catch tables with size and weight, bait, hotspots, personal records, a collection log and tournaments. | Core, Menus | yes | no | 15 | 1535 |
| [NexusForge](NexusForge.md) | Upgrades, quality, reforging, sockets, set bonuses, salvage and repair for weapons and armour. | Core, Menus, NexusItems | yes | no | 17 | 1816 |
| [NexusFriends](NexusFriends.md) | Friend list, requests and the network's block list, which Chat, Mail and Trade respect. | Core, Menus | yes | no | 20 | 851 |
| [NexusGraves](NexusGraves.md) | A death leaves a grave that holds the drops for their owner, then for everyone, then lets go. | Core, Menus | yes | no | 22 | 1296 |
| [NexusGuilds](NexusGuilds.md) | Persistent guilds with ranks, bank, levels, home and chat, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 24 | 3337 |
| [NexusHolograms](NexusHolograms.md) | Floating text and item holograms with per-player text and visibility, an in-game editor and a DecentHolograms import, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 15 | 1706 |
| [NexusHomes](NexusHomes.md) | Personal homes with a full GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 19 | 1788 |
| [NexusHub](NexusHub.md) | Player menu that lists every installed Nexus plugin, with a short guide for each. Part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 19 | 867 |
| [NexusInstances](NexusInstances.md) | Temporary worlds from templates - pre-warmed pool, capacity queue, safe returns and crash cleanup. API for dungeons, trials and minigames. | Core, Menus | yes | no | 24 | 1769 |
| [NexusItems](NexusItems.md) | Custom items with rarities, categories, abilities, effects, restrictions, recipes and an editor, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 14 | 2878 |
| [NexusJobs](NexusJobs.md) | Jobs with money, job levels, daily limits, salaries, perks, leaderboards and an in-game editor, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 18 | 3783 |
| [NexusKits](NexusKits.md) | Kits with cooldowns, prices, previews and a GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 14 | 2015 |
| [NexusLeaderboards](NexusLeaderboards.md) | Kills, deaths, killstreaks, playtime, balance, auction and guild rankings with menus, placeholders and hologram boards, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 20 | 1130 |
| [NexusLoot](NexusLoot.md) | Weighted loot tables with conditions, luck, pity and shared distribution, producing Nexus reward bundles. | Core, Menus | yes | no | 30 | 1920 |
| [NexusMagic](NexusMagic.md) | Spells with mana, mastery, spellbooks, scrolls, summons and a crafting station. | Core, Menus | yes | no | 26 | 1755 |
| [NexusMail](NexusMail.md) | Offline mail with money and item attachments, a mailbox menu and a block list, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 28 | 2083 |
| [NexusMentors](NexusMentors.md) | Experienced players guide new ones: a queue, a pair chat staff can read, reports and capped rewards. | Core, Menus, NexusFriends | yes | no | 29 | 1418 |
| [NexusMenus](NexusMenus.md) | Shared GUI framework, theme and Bedrock form view for the Nexus plugin ecosystem. | Core | yes | yes | 54 | 4503 |
| [NexusMines](NexusMines.md) | Mine areas that refill by timer or by how much was mined, with rich veins and pickaxe tiers. | Core, Menus | yes | no | 14 | 1159 |
| [NexusMobs](NexusMobs.md) | Custom mobs - stats, equipment, hit effects, drops through NexusLoot, caps, natural spawn rules, spawners, damage ledger and a read-only MythicMobs bridge. | Core, Menus, NexusLoot | yes | no | 24 | 1672 |
| [NexusModeration](NexusModeration.md) | Bans, mutes, warnings with escalation, kicks, reports and punishment history. Works across servers with NexusNetwork. | Core, Menus | yes | no | 23 | 1208 |
| [NexusMounts](NexusMounts.md) | Summonable mounts with upgrades and a dash, plus locks and trust for vanilla horses. | Core, Menus | yes | no | 12 | 1556 |
| [NexusNPC](NexusNPC.md) | Player-like and mob NPCs with skins, click actions, menus, animations and an in-game editor, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 19 | 1816 |
| [NexusNetwork](NexusNetwork.md) | Multi-server layer for Nexus - server registry, signed message bus, presence, locks and player transfer over the shared database. | Core, Menus | yes | no | 25 | 1470 |
| [NexusNotifications](NexusNotifications.md) | One notification bus for Nexus plugins - chat, action bar, title, boss bar, sound, inbox, preferences and an offline queue. | Core, Menus | yes | no | 17 | 990 |
| [NexusOrigins](NexusOrigins.md) | Origins with strengths, weaknesses, abilities, levels and recipes, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 14 | 3122 |
| [NexusParty](NexusParty.md) | Temporary player parties with party chat, friendly-fire control and a full GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 16 | 1923 |
| [NexusPermissions](NexusPermissions.md) | Groups, ranks, tracks, prefixes and permissions shared across a network, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 46 | 5816 |
| [NexusPets](NexusPets.md) | Pets that follow, defend and level up, with a stable, eggs, evolutions and one ability each. | Core, Menus | yes | no | 17 | 2263 |
| [NexusPlayerShops](NexusPlayerShops.md) | Virtual player shops with crash-safe purchases and item deliveries. | Core, Menus | yes | no | 11 | 1119 |
| [NexusPluginManager](NexusPluginManager.md) | Overview, dependency checks and management tools for every plugin on the server, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 110 | 5715 |
| [NexusPortals](NexusPortals.md) | Box-shaped portals between worlds and spawns with permissions, cooldowns, safe-destination checks, effects and commands, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 24 | 1673 |
| [NexusProfiles](NexusProfiles.md) | Player profiles with bio, privacy and a showcase. Shows data that Friends, Achievements and Core own. | Core, Menus | yes | no | 11 | 623 |
| [NexusQuests](NexusQuests.md) | Daily, weekly, story, repeatable and side quests with NPCs, chains and quest levels, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 20 | 3474 |
| [NexusRelationships](NexusRelationships.md) | Partners who agreed to it, with a shared home, teleport and small capped perks. | Core, Menus, NexusFriends | yes | no | 20 | 1172 |
| [NexusReputation](NexusReputation.md) | Player reputation from ratings and finished deals, with levels and anti-farming caps. | Core, Menus | yes | no | 8 | 570 |
| [NexusRewards](NexusRewards.md) | Daily rewards with streaks, playtime, rank, weekly and monthly rewards, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 19 | 2104 |
| [NexusScoreboard](NexusScoreboard.md) | Sidebar scoreboards and tab list header and footer with layouts per world and permission, animations and placeholders, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 18 | 927 |
| [NexusSeasons](NexusSeasons.md) | A shared calendar with seasons, weather bias and modifiers other Nexus plugins read. | Core, Menus | yes | no | 11 | 723 |
| [NexusShop](NexusShop.md) | Server shop with categories, buying and selling through a GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 18 | 2360 |
| [NexusSkills](NexusSkills.md) | RPG skills with XP, levels, level rewards, bonuses and leaderboards, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 17 | 2312 |
| [NexusSpawn](NexusSpawn.md) | Spawn points, first-join spawn, join and quit messages, respawning at spawn and spawn protection, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 8 | 1340 |
| [NexusStore](NexusStore.md) | Coin store for ranks, keys, items and commands, paid in a premium currency. Part of the Nexus plugin ecosystem. | Core, Menus | yes | yes | 12 | 1668 |
| [NexusStructures](NexusStructures.md) | Structure templates, a sliced placement engine with crash-safe undo, natural ruins, camps and shrines, and points of interest. | Core, Menus | yes | no | 17 | 3405 |
| [NexusTalents](NexusTalents.md) | Talent trees with points, prerequisites, respec and effects that other plugins can extend. | Core, Menus | yes | no | 17 | 1567 |
| [NexusTowns](NexusTowns.md) | Towns as governance over claims, with mayors, residents, plots, a treasury and tax. | Core, Menus, NexusClaims | yes | no | 21 | 2535 |
| [NexusTrade](NexusTrade.md) | Safe player-to-player trading with a confirmation countdown, money and a trade log, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 34 | 2795 |
| [NexusVotes](NexusVotes.md) | Vote rewards with an offline queue, streaks and server goals, over Votifier protocol 2. | Core, Menus | yes | no | 23 | 1301 |
| [NexusWarps](NexusWarps.md) | Server warps and player warps with a full GUI, part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 20 | 2239 |
| [NexusWorld](NexusWorld.md) | Admin regions with flags (build, PvP, mobs, entry, fly, ...), part of the Nexus plugin ecosystem. | Core, Menus | yes | no | 5 | 3281 |
| [NexusWorlds](NexusWorlds.md) | Persistent worlds - create, load, teleport, configure, back up, regenerate and delete the extra worlds of a server. | Core, Menus | yes | no | 47 | 1837 |

## Findings

- Test methods in module sources: 1933. Every module has at least one test and a documentation page.
- 12 of 79 modules have an in-game editor class. `/nexus config` (Configuration Studio, first slice) edits selected `config.yml` settings of four plugins in game; everything else still needs the file. NexusMenus also customises menu layouts (GUI Studio).
- NexusPermissions has the roles panel (`/roles`) and the older node editor (`/perms editor`). Until the escalation guard (see `NexusPermissions.md`) anyone holding `nexusperms.command.roles` could allow any permission on a role, including `*`.
- NexusWorld protects regions. World creation and backups are in NexusWorlds; cloning does not exist yet.
- Open pull requests at the time of writing: #2 (CookieSMP modules, draft) and #14 (shop, bank, jobs menus, draft).
- Not assessed yet: per-module incomplete features, duplicate functionality between modules, which modules synchronise over the network, Bedrock behaviour of each menu, performance of each module. Claims about those would be guesses.
