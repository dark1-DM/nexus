# Changelog

All notable changes to Nexus are listed here, newest first. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the versions follow [Semantic Versioning](https://semver.org/).

This file is the summary. The per-stage notes with every detail, test result and known flaky test are in [documentation/CHANGELOG.md](documentation/CHANGELOG.md), and what was and was not tested for the candidate is in [documentation/RELEASE.md](documentation/RELEASE.md).

## Unreleased

### Added

- NexusEvents: fishing, mining, harvest, breeding and PvP competitions on a weekly calendar (`days`), participation rewards, a boss bar with your rank, countdown announcements and the `/event editor` menu.
- NexusEvents: community goals (`mode: community`) that the whole server works toward.
- NexusEvents: world events (`mode: world`): supply drop, treasure hunt, King of the Hill and boss invasion.

### Changed

- Admin permissions that covered several jobs are split (for example `nexusmines.admin.reset`); `<plugin>.admin` still grants all of them.
- NexusPermissions: the shipped role templates give real permission sets. An existing `roles.yml` is kept as it is.

### Fixed

- NexusEvents: a prize whose payment failed was lost; it now stays owed and is retried.
- NexusCore: shutting down now waits (up to 10 seconds) for money moves that are still running before the database closes.
- NexusBusinesses: a business can no longer be founded before the businesses have loaded, including when founding is free.
- NexusTowns: a town can no longer be founded before the towns have loaded, including when founding is free.
- NexusTowns: the start-up load runs on the main thread, so it can no longer put older data over a change a player just made. Founding a town no longer fails if the start-up claim repair reaches its chunk first.
- NexusGraves: no grave is made when a later listener (a duel, a region plugin) keeps the inventory, so the items are no longer copied.
- NexusAlchemy and NexusCooking: stations now need container permission in claims and regions, sneaking or not (new cancellable `StationUseEvent` in NexusCore).
- With `currency.decimals` below 2, a move between accounts that the currency cannot hold exactly is refused, and taxes, fees and interest are rounded down to what it can hold.
- NexusAntiExploit: the anvil check only flags what the anvil added, so custom gear can be repaired and renamed.
- NexusMenus: a menu left open after its permission is taken away no longer accepts clicks; it closes.
- Bedrock forms: buttons that also do something on right or shift click now ask which is meant (texts under `bedrock.click-buttons`). NexusEvents and NexusClaims menus are not covered yet.
- NexusEconomy: a balance save that fails is no longer reported to the money journal as stored. `LedgerService.sync()` now throws `IllegalStateException` while the write is pending and `applied()` answers unknown, so the move stays open until it is saved.
- NexusCore: MySQL/MariaDB backups are read in one consistent-snapshot transaction, so money and items moved during a backup are no longer half in the file, and large tables are streamed.
- NexusStore: purchase limits hold across rejoins and restarts with `log-purchases: false`. Purchases made while logging was off before this fix were never stored and are not counted.
- NexusBusinesses: the start-up task no longer reloads businesses on a background thread, where an older database read could undo a founding, firing or other change just made. Founding with a fee is refused until they are loaded.

## [2.0.0] - unreleased (release candidate built 2026-12-14)

76 modules: NexusCore, NexusMenus and 74 plugins, all versioned 2.0.0 (no `-SNAPSHOT`). NexusCore API version 10.

### Added

- NexusEssentials: `/tpa`, `/tpahere`, `/rtp`, `/back`, `/rules`, `/afk`, `/seen`, `/enderchest`, `/craft`, `/trash`, `/hat` and a timed cleanup of dropped items, with NexusHub guides and a `/rtp`, `/tpa`, `/menu` hint in the NexusSpawn welcome steps (new installs; existing `messages.yml` values are kept).
- NexusHub: a server menu item in the hotbar (`menu-item:` in config.yml); `/menu item` hides it.
- Success and error sounds on green and red result messages (`sounds.message-success`, `message-error` in NexusCore's config.yml).
- Close buttons on the claims, cosmetic, codex and item recipe menus; a tap clears a search on Bedrock.

- NexusWorlds: create, load, teleport to, configure, back up, regenerate and delete permanent worlds, with a menu. Delete and regenerate save a verified backup first and ask for confirmation.

- NexusShop: category menus can be sorted (shop order, name, cheapest, most expensive, best sell price) and limited to items the player can afford; items with a demand-driven price show their change against shop.yml.
- NexusBank: deposit and withdraw any amount from the menu (typed in chat, `all` works), send money from a list of online players, and see the interest one day pays at the current balance.
- NexusJobs: the job list can show only your jobs and can put your highest levels first (the documented `my-jobs` action now exists).
- Platform plugins: NexusNetwork (multi-server layer: signed message bus, locks, presence, transfers), NexusPermissions, NexusWorld, NexusLoot, NexusMobs, NexusInstances, NexusSeasons, NexusNotifications, NexusPluginManager.
- Social: NexusParty, NexusGuilds, NexusMail, NexusTrade, NexusFriends, NexusChat, NexusAchievements, NexusProfiles, NexusRelationships, NexusMentors.
- Economy: NexusBank, NexusPlayerShops, NexusReputation, NexusContracts, NexusBusinesses.
- Land and governance: NexusTowns, NexusAlliances, NexusEvents.
- Progression: NexusClasses, NexusTalents, NexusEnchants, NexusForge, NexusMagic.
- World and professions: NexusStructures, NexusExploration, NexusPets, NexusMounts, NexusFarming, NexusFishing, NexusMines, NexusAlchemy, NexusCooking.
- Combat and endgame: NexusBosses, NexusDungeons, NexusDuels, NexusGraves.
- Servers and display: NexusNPC, NexusHolograms, NexusPortals, NexusLeaderboards, NexusScoreboard, NexusHub.
- Operations: NexusModeration, NexusAntiExploit, NexusAnalytics, NexusVotes.
- NexusCore: crash-safe money journal (`journal()`), atomic multi-account transfers (`ledger()`), exactly-once claims (`once()`), `capabilities()`, `flags()`, `adminSections()`, `SystemAccounts.provision(...)`, `TextPlaceholders.apply`, `RegionService.remove`, and the `BlockList` interface for blocked players.
- NexusCore: `/nexus health`, and clickable help, usage and "did you mean" lines in every Nexus command.
- NexusMobs: `registerExtra` and `unregisterExtra` for mob definitions from other plugins.
- NexusStructures: `forgetWorld(world)`.
- NexusMenus: `requires-handler`, per-viewer title placeholders.
- GitHub Actions workflow `ci.yml`: build and test all modules on Java 25, plus the MariaDB tests.
- Guides in `documentation/` for every module.

### Changed

- NexusInstances no longer keeps a return location in memory after an instance closes.
- NexusTrade runs every trade through a persistent escrow (`trade_escrow`). A crash at any step is finished or undone at the next start.
- NexusClaims runs paid claims, area claims, claim blocks and refunds through the money journal with durable transaction ids (`claim_transactions`). Refunds cannot be paid twice.
- NexusBank checks the receiver's `max-balance` atomically in the database.
- NexusMenus builds the entry list of a paginated menu once per frame. With 40 busy players on the origin menu the average tick went from about 45 ms to about 19 ms.
- NexusCombat, NexusClaims, NexusMail, NexusDiscord and others gained hooks for the new platform plugins; see the stage notes.
- JAR names no longer end in `-SNAPSHOT`.

### Fixed

- NexusNPC: a left click on an NPC did nothing on a real server because the NPC is invulnerable and no damage event is built. The click now comes from `PrePlayerAttackEntityEvent`.
- NexusCore: system accounts of Bank, Contracts, Towns and Duels were cleaned up on a balance read that is not reliable for an account that does not exist yet. The cleanup now runs once and is recorded in `once_guard`.
- NexusCore money journal: leases and conditional state changes, so several servers on one database cannot settle the same intent twice.
- Cookbooks did nothing on a right click in the air (NexusCooking); dungeon rooms never woke up in a shifted instance layout; a killed boss could return after a crash (NexusDungeons, NexusBosses).
- NexusTowns: buying a plot right after the price was set could be refused as already owned, because the sale row was still being written. The purchase now waits for pending saves. A reload that overlapped a money move could also set the cached plots and treasury back to older rows.
- `keep_inventory` game rule in the `void` instance template is now spelled the way Paper 26 reads it.

### Security

- NexusNetwork signs every message with HMAC-SHA256 and drops unsigned, forged, replayed and out-of-date messages.
- NexusNetwork refuses to start without `security.secret` of 32 or more characters. See the upgrade notes.
- Test scripts no longer carry a database password.
- See [SECURITY.md](SECURITY.md) for how to report a problem.

### Upgrade notes

- Set `security.secret` (32 or more characters, identical on every server) before the first start of NexusNetwork. A single server on SQLite may set `security.authentication: false`.
- NexusTrade and NexusClaims need Core API 10. Take all JARs from the same release; mixing JARs from earlier stages is not supported.
- Migrations create `trade_escrow`, `claim_transactions`, `bank_accounts.reserved` and the journal lease columns on first start. There is no automatic downgrade; back up the database first.
- Remove old `*-2.0.0-SNAPSHOT.jar` files from `plugins/` before copying the new JARs.
- NexusScoreboard uses `/sb`, NexusHub uses `/menu` and `/guide`, because vanilla and NexusSpawn already own `/scoreboard` and `/hub`.

### Known issues

- Three tests are timing dependent and failed once in full builds without a found cause: `NexusTownsTest.theMenuFlowResidentsAndKicking`, `NexusBusinessesTest.aFiredEmployeeIsNotPaid`, `NexusLeaderboardsTest.rankingsAreSortedAndTiesBreakByName`.
- In the 40-player load run 3 of about 9,000 menu opens timed out; the cause was not investigated.
- Not tested: real Java and Bedrock clients against this build, third-party plugins against this build, MySQL 8, more than two servers. See RELEASE.md.

## [1.0.0] - 2026-11-29 to 2026-12-02

First release line, built in stages and phases.

### Added

- NexusCore with storage (SQLite, MySQL, MariaDB), messages, menus, teleports, placeholders and integrations; NexusMenus with Bedrock forms.
- NexusHomes, NexusWarps, NexusShop, NexusAuction, NexusClaims, NexusKits, NexusRewards, NexusQuests, NexusCombat, NexusCrates, NexusSpawn, NexusEconomy.
- NexusOrigins, NexusSkills, NexusJobs, NexusItems, NexusCosmetics, NexusDiscord, NexusAdmin.
- Integrations: Vault, PlaceholderAPI, LuckPerms, WorldGuard, GriefPrevention, WorldEdit, BlueMap, DecentHolograms, Multiverse, Floodgate and Geyser, and more (31 in total).

### Fixed

- Bedrock forms received Java hex colours and showed the wrong colour; they now use the nearest of Bedrock's 16 colours.
- A YAML typo during a reload reset a plugin to its defaults; the previous settings are now kept and the error names file, line and column.
- A negative shop price other than -1 silently disabled buying or selling for the item; it is now reported.

[2.0.0]: https://github.com/dark1-DM/nexus/compare/v1.0.0...HEAD
