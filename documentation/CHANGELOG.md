# Changelog

## Configuration Studio: undo and redo stop at hand edits

- NexusMenus: undo and redo in Configuration Studio now refuse when the file was edited outside Studio since the last change made there, and say so, instead of replacing the file and losing the edit. The next change made in Studio backs the file up with the hand edit in it, after which undo works again. Studio records a hash of what it last wrote in `config-backups/<plugin>/<file>.written`; history from before this change has no record and still undoes.

## NexusWorlds: first version

- New module for permanent worlds: `/worlds` with list, info, tp, create, load, unload, setspawn, difficulty, pvp, autoload, backups,
  regenerate, delete and confirm, plus a menu (list, world settings, create). Types normal, flat, amplified and large biomes in the
  overworld, nether or end, with seed, difficulty and structures.
- Delete and regenerate are armed first and run only after `/worlds confirm <world>` (or a typed world name in the menu). A zip backup
  is written, read back and verified before the folder is removed; if it fails the world stays. Worlds not created by NexusWorlds
  are never touched.
- Table `managed_worlds`. 47 tests. Not checked on a live server in this entry; see the pull request.

## NexusPanels: profile, daily, moderation, economy and server health panels

- New plugin NexusPanels with five panels: `/mystats`, `/myday`, `/modpanel`, `/econpanel`, `/healthpanel`, and `/panels`
  as a list. They read the data of the other plugins (placeholders and public services) and open those plugins' own menus.
  Permissions `nexuspanels.profile`, `.profile.others`, `.myday`, `.moderation`, `.economy`, `.health`, `.reload`.
- The staff panels are added to the NexusAdmin section list; My stats and My day are in the NexusHub catalog.
- NexusEconomy: `AccountRepository.flows(since)` returns money in and out per day, kind and source (payments between players left out).
- Details in [NexusPanels](NexusPanels.md).

## Menus: themes, seasonal borders, tabs and a header tile

- `theme:` and `season:` in NexusMenus' config.yml pick a look from `themes:` and `seasons:` in menus.yml. A theme only lists
  the presets (filler, accents, back, page buttons) and the keys it changes. Unknown names or materials are logged and ignored.
  Menus that use their own colours in titles keep them.
- The server menu has a header tile with the player's head and balance, and tabs for Home, All plugins and Getting started.
  Helpers for other plugins: `MenuTheme`, `PanelTabs` and `PanelHeader` in `dev.nexus.menus.style`.
- Menus opened from the server menu or the admin dashboard get a back button to it (`PanelTrail`). A menu that has a parent
  but no back button in its layout gets one in the first free slot of its bottom row.
- NexusVotes is in the server menu catalog, and a test fails when a plugin with a menu is missing from it.
- Admin dashboard: Plugin manager and Menu studio tiles (`nexusadmin.section.pluginmanager`, `nexusadmin.section.studio`).
- `/nexus menu` opens the admin dashboard when NexusAdmin is installed.
- Fixed footer rows that were shorter than nine characters in the server menu, the pet stable and the store history.

## Generator wait after a failed build

- NexusStructures: a generator build that fails (for example the template could not be saved) no longer starts the player's wait before the next request. A build that works still does.

## Building generators, first slice

- NexusStructures: `/structure generate` builds houses, towers and walls from a few settings (size, floors, roof, gate, eight block palettes), with a menu to change the settings, outline the footprint, save or build. `/structure generators` lists them. Designs are saved as ordinary templates (`gen_<type>_<hash>`) and placed by the existing sliced, journalled engine, so undo, rotation, mirroring and claim checks apply. Computation and file writes run off the main thread.
- New permission `nexusstructures.generate` (default op), config section `generators` (enabled, max-volume, cooldown-seconds), admin panel tile, `GeneratorService` in the services manager for other plugins to register generators.
- 18 new tests (35 in the module). Not run on a real server; see `NexusStructures.md`.

## Preset rollback and reloads

- NexusMenus: rolling back a preset puts back the value the editor actually replaced, so a value the owner changed between the preview and applying it is no longer lost. A preset or a rollback reloads each plugin once instead of once per value (`ConfigEditor.batch`).

## Configuration presets and the Control Center

- NexusMenus: `/nexus control` opens a Control Center (settings, presets, roll back, menu layouts). Presets Casual,
  Standard and Hardcore ship with it; owners add their own in `plugins/NexusMenus/presets/`. Applying a preset shows a
  preview first, keeps values the owner changed unless told to replace them, goes through the same validation and backups
  as a single edit, and can be rolled back (`preset-history.yml`). Same permission, `nexus.menus.config`. Nothing is
  changed in existing configs until a preset is applied and confirmed.

## Configuration Studio, first slice

- NexusMenus: `/nexus config [plugin]` edits selected settings of NexusHomes, NexusWarps, NexusClaims and NexusRewards in game.
  Values are validated against a definition (type, range, choices), written by changing only that line of `config.yml`,
  backed up to `plugins/NexusMenus/config-backups/` and reloaded; the previous file is restored if the plugin can't load the
  result. Undo and redo. New permission `nexus.menus.config` (default op). Plugins can ship a `settings.yml` to add their own
  settings. See `CONFIG-STUDIO.md` for what is not built yet.

## NexusPermissions: the other ways of taking a group away are guarded

- `parent set`, promote, demote, `/roles remove` and the role members menu now need the same permissions as removing a group with `parent remove`.

## NexusPermissions: taking away a role that denies something

- Deleting a role, or taking it away from a role (`/perms`, the `/perms` editor, the roles panel), now needs every permission that role denies, inherited denials included. Taking the role away lifts those denials, which already counted as allowing. Operators, `nexusperms.admin` holders and the console are not limited, and the switch `roles.escalation-guard` still turns it off. New message `roles.escalation-drop`.

## NexusPermissions: `/perms` and its editor follow the escalation guard

- `/perms` (group and user permissions, parents, track promotions, weights, `creategroup`), the `/perms` editor and the
  weight and template steps of `/roles` now apply the same checks as the roles panel to anyone who is not an operator, a
  `nexusperms.admin` holder or the console. Weights stay at or under the editor's own strongest group. `/perms import`
  needs `nexusperms.admin`. Config key `roles.escalation-guard` still switches it all off. New message
  `roles.escalation-weight`. Servers that handed `nexusperms.command.group` or `.user` to non-administrators will see
  refusals after updating.
- Handing out a group now looks at every loaded world, not only one named `world`.

## Tournament prizes, forge counter and two flaky tests

- NexusFishing: a player who left before a tournament prize was handed out lost it; the prize now waits for their next join. Ending a tournament no longer writes to the database on the main thread.
- NexusForge: a late load of the failed-upgrade counter could overwrite a newer count.

## NexusPermissions: taking a denial away needs the permission too

- In the roles panel, clearing a denied permission (the third click of the picker) is now checked like allowing it. Before,
  an editor could remove a denial that a parent role's allow was being held back by and so grant the permission. Operators and
  `nexusperms.admin` holders are not limited. New message `roles.escalation-unset`.

## NexusPermissions: escalation guard for the roles panel

- A role editor who is not an operator and does not hold `nexusperms.admin` can now only allow permissions they hold
  themselves, never `*` or `nexusperms.*`, and cannot hand out a role that allows more than they could. Templates with
  refused permissions are not created. Config key `roles.escalation-guard` (default `true`; `false` restores the old behaviour).
  Existing roles and database records are not touched.
- `ECOSYSTEM-INVENTORY.md`: list of all 77 modules with dependencies, menus, editors and test counts.

## Economy sinks and the daily checklist

- NexusCore API 11: `SlotPurchases` (bought slot counters, journaled) and the `ChecklistProvider` service.
- NexusHomes: `/homes buy` slot prices and a teleport fee. NexusWarps: warp creation fee, `/warps buy` slot prices and a
  default visit fee. New permissions `nexushomes.command.buy`, `nexushomes.bypass.cost`, `nexuswarps.command.buy`.
- NexusClaims: daily upkeep per claimed chunk with a grace period (`upkeep:` in config.yml, `/claim upkeep`), and default
  prices for chunks and claim blocks.
- NexusShop: dynamic prices are on by default; diamonds and emeralds have a daily sell limit per player.
- NexusJobs: lower pay for ores, crops and logs so the job money no longer doubles what the shop pays. Salary now waits
  to be claimed (`salary.delivery`, default `claim`; `instant` restores the old behaviour). Servers with their own
  `jobs.yml` keep their rates: run `tools/economy-sim/simulate.py --check` to see how they compare.
- NexusRewards: the daily checklist (`/rewards today`) with one claim button and a streak bonus; NexusQuests, NexusVotes
  and NexusJobs add entries. `/rewards` now opens the checklist; the calendar is `/rewards menu`
  (`checklist.default-menu: false` keeps the old behaviour).
- `tools/economy-sim`: income per hour by level and the first ten purchases, from the real config files.
- The new default prices only apply when an economy plugin is installed. Existing config.yml files keep their old
  values: add the new keys to use the prices.

## Quality sweep: menus and messages

- NexusClaims: the `/claims` menu lost its next-page arrow (the layout row was 10 characters wide and the last was cut off).
- Unquoted `on`, `off`, `yes` and `no` keys in messages.yml of NexusAdmin, NexusPluginManager, NexusChat, NexusCombat, NexusCosmetics, NexusDiscord, NexusDuels, NexusMines and NexusPermissions are quoted. YAML read them as booleans, so those messages and menu texts showed "Missing message". Existing servers get the quoted keys merged in on the next start; the old unquoted entries are ignored and can be deleted.
- NexusAlchemy, NexusCooking, NexusFarming, NexusFishing, NexusMounts and NexusPets used a message key they never defined when a named player was offline; they use the shared message now.
- New test `MenuDefinitionsLintTest` checks every module's default menus and message keys on each build.

## GUI Studio: conditions and sounds

- NexusMenus: every menu button accepts `visible-if` (permission and placeholder rules) and `sound` (own click sound). The button editor sets both. See `GUI-STUDIO.md`. Menus that do not use the options behave as before.

## GUI Studio: import, export and backups list

- NexusMenus: `/nexus gui export <plugin> <menu>` and `/nexus gui import <file>` move a customisation between servers as one file. The editor has a Backups button (menus up to five rows) that loads an earlier saved version into the draft.

## GUI Studio, first slice

- NexusMenus: `/nexus gui` opens an in-game editor for the title, size and buttons of any menu defined in a plugin's `menus.yml`. Customisations are kept in `plugins/NexusMenus/customizations/` apart from the plugin's own files, validated when loaded, backed up on every save (10 kept) and restorable with `/nexus gui restore`. See `GUI-STUDIO.md`.
- NexusMenus: `/nexus gui` was an alias of `/nexus menu`; the alias is gone. `/nexus menu` and `/nexus panel` are unchanged. New permission `nexus.menus.studio`.
- `ROADMAP-3.0.md`: audit findings and the plan for the next phases.

## Control panels: coin store and roles panel

New module: NexusStore (see its page). Changes to existing modules:
- NexusEconomy: the default `config.yml` defines the extra currency `coins`. Servers that already have a config keep
  `currencies: {}` and add the block themselves.
- NexusPermissions: the roles panel (`/roles`) with templates (`roles.yml`), a permission picker grouped by plugin,
  prefix colors, inheritance and members, plus `/roles create|templates|edit|give|remove`. New permission
  `nexusperms.command.roles`. Registers a Roles tile in the admin dashboard.
- NexusAdmin: Coin store and Roles tiles on the dashboard, coin buttons in the economy section, permissions
  `nexusadmin.section.store` and `nexusadmin.section.roles`.
- NexusHub: catalog entry for the store (73 entries).
- Module count: 77.

## CookieSMP expansion: NPC, Holograms, Portals, Leaderboards, Scoreboard

New modules: NexusNPC, NexusHolograms, NexusPortals, NexusLeaderboards, NexusScoreboard. See their pages.
- NexusCore: `TextPlaceholders.apply` expands `%nexus_...%` without PlaceholderAPI plus PlaceholderAPI text, for plugins that draw text outside the chat.
- Merged into the 2.0.0 release candidate on top of Stage 11; built on Core API 10.
- NexusNPC: a left click on an NPC did nothing on a real server. The NPC entity is invulnerable and the server does not build a damage event for an attack on an invulnerable entity, so the action never ran (the unit test called the damage event by hand). The click now comes from `PrePlayerAttackEntityEvent`. Found by the live run of the release candidate.
- NexusHub (own page) is part of the release. Its catalog has entries for NexusBosses, Dungeons, Duels, Graves, Mentors, Relationships and Talents.
- Versions: every module is now `2.0.0` (no `-SNAPSHOT`).

## Stage 11 - Hardening and release candidate (2026-12-14)

No new plugins. All 70 modules built from one tree, the hardening branch merged in, and the whole set run together on Paper 26.3 with MariaDB. Details and test status: `RELEASE.md`.
- NexusCore: `SystemAccounts.provision(...)` prepares accounts that hold plugin money. NexusBank (vault), NexusContracts (escrow), NexusTowns (treasury) and NexusDuels (escrow) used the same start-up routine, which decided from a balance read whether an account was empty. A read of an account that does not exist yet is not reliable: it could leave an economy's starting balance on the account as money from nowhere, or, if the read showed zero for an account that held money, empty it. The cleanup now runs once and is recorded in the shared once-guard. Additive, API stays 10.
- NexusMenus: `PaginatedMenu` built the full entry list again for every page-count and next-page question while drawing one frame. It builds it once per frame now. With 40 busy players on the origin selection menu the average tick went from about 45 ms to about 19 ms.
- Merged the hardening branch (journal leases, trade escrow, claim transactions, bank limit in the database, network authentication, CI). In NexusBank the payroll hook of NexusBusinesses now takes the receiver limit as well, and a refused transfer is reported as CAP or NO_BANK_FUNDS like a player transfer.
- Documentation: guides for NexusClasses, NexusEnchants, NexusForge, NexusMagic, NexusDuels, NexusGraves, NexusMentors, NexusRelationships, NexusTalents, NexusVotes and NexusPluginManager were missing from the repository and are added. README rewritten for the current module list.
- Upgrade note: NexusNetwork refuses to start without a shared secret of at least 32 characters (see the hardening entry below).
- Known flaky test: NexusTowns `theTreasuryMenuDepositsAndOnlyTheMayorWithdraws` failed once in a full build and passed on the rerun.

## Stage 9 - Bosses and Dungeons (2026-12-14)

New modules: NexusBosses, NexusDungeons. See their pages.
- NexusMobs: `MobService.registerExtra` and `unregisterExtra` let another plugin add mob definitions that `mobs.yml` can still override.
- NexusStructures: `StructureService.forgetWorld(world)` drops the placements and journals of a world that is going away (used when a dungeon instance closes). Covered by a test.
- NexusInstances: the default `templates.yml` gets a `dungeon` template. The game rule in the `void` template is now written `keep_inventory`; the old camel-case name was ignored by Paper 26 with a warning.
- Found by the live runs and fixed before release: dungeon rooms never woke up because the position check ignored the origin of the instance layout (unit test added); a boss that was killed came back after a crash when the chunk saved before the kill still held its entity (unit test added).
- Not built: see the "Not built" list on each page.

## Stage 8 - Professions: Farming, Fishing, Mines, Alchemy, Cooking (2026-12-14)

New modules: NexusFarming, NexusFishing, NexusMines, NexusAlchemy, NexusCooking. See their pages.
- No change to NexusCore; all five depend on Core and Menus only. Seasons, Loot, Combat, Economy, Skills and World are soft dependencies.
- Found by the live run and fixed before release: cookbooks did nothing on a right click in the air (Bukkit reports such clicks with the block side denied), and a station row left behind by a missing block made the next placement there fail.
- Fishing prizes, Cooking feast portions, Alchemy flasks, Farming harvests and the Mines reset flag are written before the item or block change, and were checked with kill -9 on a live server.
- Not built: see the "Not built" list on each page.

## Stage 7 - World: Structures, Exploration, Pets, Mounts (2026-12-13)

New modules: NexusStructures, NexusExploration, NexusPets, NexusMounts. See their pages.
- NexusCore: `RegionProvider.remove(world, id)` and `RegionService.remove(world, id)` (default method, returns false, so existing providers keep working; API stays 10). NexusWorld implements it.
- Structures uses its own template format (.nxs) and not NBT, so templates cannot carry chest contents or command text. NBT and schematic import are not built.
- Known flaky test: NexusAuction `historyAndRecentSales` compares rows by timestamp and failed once in a full build (same millisecond); it passes alone. Not changed in this stage.

## Stage 5 - Governance and events: Events, Alliances, Towns, Businesses (2026-12-13)

New modules: NexusEvents, NexusAlliances, NexusTowns, NexusBusinesses. See their pages.
- NexusClaims: `ClaimService.AccessProvider`, so another plugin can say who may do what on a claim (Towns uses it). Also claim, unclaim and delete for an owner id that is not a player.
- NexusBank: `transfer` can write extra rows in the same transaction (payroll uses it).
- NexusMenus: menu items accept `requires-handler: true` (the button only shows when the plugin handles its action), titles can use per-viewer placeholders (`titleWith`), and page tokens `(<page>/<pages>)` in titles are dropped because an inventory title cannot change after opening.
- NexusFriends: one flaky test fixed.

## Hardening pass (2026-12-13)

Money and trade safety fixes. Every item has regression tests; see the pull request for the list of files.
- **MoneyJournal** (NexusCore, API stays 10): leases and conditional state changes, so several servers on one database can run recovery without settling an intent twice; periodic recovery sweep; `shutdown()` waits for running moves. New columns `lease_owner` and `lease_until` are added by an automatic migration.
- **NexusTrade**: trades now go through a persistent escrow (`trade_escrow` table, created automatically). Needs Core API 10 (was 9). A crash at any step is finished or undone on the next start. New messages `trade.pending`, `settled-late`, `refunded-late`, `waiting-space` are added to `messages.yml` by the config merge.
- **NexusClaims**: paid claims, area claims, claim blocks and refunds run through the money journal with durable transaction ids (`claim_transactions` table, created automatically). Refunds can no longer be paid twice. Needs Core API 10. Claims without chunks left over from a crash are removed at start.
- **NexusBank**: the receiver's `max-balance` is checked atomically in the database. New column `bank_accounts.reserved` (automatic migration). Intents opened by the previous version are still settled.
- **NexusNetwork**: new `security.authentication` (default `true`). **Upgrade note:** NexusNetwork now refuses to start without a secret of at least 32 characters. Set the same `security.secret` on every server, or on a single SQLite server set `security.authentication: false`. See `NexusNetwork.md`.
- CI: GitHub Actions workflow `.github/workflows/ci.yml` builds and tests all modules on Java 25.
- Test scripts no longer carry a database password: `testing/ingame/s5.js` reads `NEXUS_TEST_DB_PASSWORD`.

## Stage 4 - Economy group: Bank, PlayerShops, Reputation, Contracts (2026-12-12)

New modules: NexusBank, NexusPlayerShops, NexusReputation, NexusContracts. See their pages and `MoneyJournal.md`.
- NexusCore gets the crash-safe money journal (`NexusAPI.journal()`), `LedgerService.sync()` / `applied(key)` (additive, API stays 10) and the Bukkit event `DealCompletedEvent`.
- NexusEconomy: the transaction note of an atomic move now starts with the idempotency key (`[key] reason`) so recovery can ask whether a move happened.
- Reconciliation, kill -9 and load results are in the Stage 4 report.

## Stage 3 - Social core: Friends, Chat, Achievements, Profiles (2026-12-11)

New modules: NexusFriends, NexusChat, NexusAchievements, NexusProfiles. See their pages.
- NexusCore gets the additive interface `dev.nexus.core.social.BlockList` (Core API stays 10). NexusFriends provides it.
- NexusMail refuses mail from players the recipient blocked (also offline) and writes blocks to the shared list; the old `mail_blocks` rows move into Friends once.
- NexusTrade refuses a request when either side blocked the other.

## Stage 2 - Moderation, AntiExploit, Analytics (2026-12-11)

New modules: NexusModeration, NexusAntiExploit, NexusAnalytics. See their pages. Test levels and results are in the Stage 2 report.

## Stage 1 (Platform)

- NexusCore API 10: `once()` (exactly-once claims), `ledger()` (atomic multi-account transfer, provided by NexusEconomy), `capabilities()`, `flags()`, `adminSections()` and `ProgressType.CUSTOM`.
- New plugins: NexusNotifications, NexusSeasons, NexusLoot, NexusNetwork, NexusInstances, NexusMobs.
- NexusGuilds keeps its cache and guild chat in sync across servers when NexusNetwork is present.
- NexusAdmin has an Extensions menu for sections other plugins add.

## Social plugins – NexusParty, NexusGuilds, NexusMail, NexusTrade (2026-12-09)

Four new plugins (modules 24-27), all with a full GUI, a command system, permissions, `messages.yml`/`menus.yml`
texts and database storage through NexusCore (SQLite or MySQL). 515 unit tests in the whole build (92 new), live tests
on Paper 26.3 with MariaDB: 53/53 (`testing/ingame/s6.js`). See the per-plugin documents.

### New
- **NexusParty**: parties with invitations, party chat, friendly-fire control, party teleports, open parties.
- **NexusGuilds**: guilds with ranks, bank, levels, home, chat, history and ranking, stored in the database.
- **NexusMail**: offline mail with money and item attachments, mailbox/compose menus, block list, expiry that returns
  gifts to the sender, server announcements.
- **NexusTrade**: two-player trade window with a confirmation countdown, money, tax/fee, trade log; nothing is taken
  until the final step and every failure undoes the steps already done.
- **NexusCore API 9**: `InventoryUtil.holdsSlots` / `takeSlots` (check and take items by inventory slot, all or nothing).
- **NexusMenus**: `Menu.onBottomClick(MenuClick)` hook, called for clicks in the player's own inventory while a menu is
  open (menus still never let items move). Used by the mail compose menu and the trade window.

### Fixes found by the live tests
- The guild menu title showed the raw text `<guild>`.
- Mail compose and trade window texts showed raw `<max-items>`, `<money-mine>`, `<items-mine>`: placeholder names are
  stored with `_` instead of `-`, so templates must use `<max_items>`. Every menu test of the four plugins now fails
  on any raw `<placeholder>` text.

### Known limits
- NexusGuilds keeps guilds in a per-server cache: run one server per database (bank balances stay correct either way).
- Bedrock clients were not used in this run. The compose and trade menus stay chest menus on Bedrock (attaching items
  needs clicks in the own inventory).
- The NexusAdmin unit test `pluginsIntegrationsDatabaseAndLogMenus` failed once under heavy load in a full parallel
  build and passed on every rerun (it waits for an asynchronous log load).

## Phase 6 – Integrations, Bedrock, performance, security, release (2026-12-02)

Last phase of the 21-plugin roadmap: the external integrations that were only detected so far now work, and the whole
ecosystem was tested on a live Paper 26.3 server with real external plugins, a Bedrock client, 40 players and a
security pass. No table, data file or existing config value changes; all 21 plugins are released as 1.0.0.

### New
- **WorldEdit claim selections** (NexusClaims): `/claim selection` previews the chunks and cost of your WorldEdit or
  FastAsyncWorldEdit selection, `/claim selection confirm` claims them all at once or nothing (every chunk is checked
  first, money is taken once and refunded on a failure). Permission `nexusclaims.command.selection` (everyone),
  config `worldedit.enabled`, `worldedit.max-chunks` (64).
- **BlueMap markers**: warps, spawns and claims (merged rectangles with the owner) on the web map, following changes.
  `bluemap` sections in NexusWarps, NexusSpawn and NexusClaims, `maps.refresh-seconds` in NexusCore.
- **DecentHolograms** crate holograms (NexusCrates `holograms.provider: auto|decentholograms|builtin`).
- **Multiverse-Core**: NexusCore loads after it, so warps, homes and spawns in Multiverse worlds survive restarts.
- **NexusCore API 5**: `maps()` (web map markers for any plugin), `MessageBundle.text()`, `TextFormatter.toBedrock()`,
  `ConfigFile.error()` / `ConfigService.errors()`. See DEVELOPER.md.
- **Clear start-up errors**: when NexusCore can't start (for example MySQL is down), NexusCore logs one line with the
  database address and what to check, and every other Nexus plugin logs one line and stays off, instead of 20 stack
  traces (`NoClassDefFoundError`).

### Fixes found by the Phase 6 tests
- NexusSkills took `/skills` from AuraSkills while handing over to it; it now registers only `/nskills` then. (a9)
- BlueMap claim areas failed because BlueMap's colour parser only reads hex; Nexus now parses colours itself. (a9)
- Chat prompts (naming a home, warp, claim, price...) showed a raw `<prefix>` and ignored the player's language in
  Homes, Warps, Shop, Auction, Claims, Crates and Kits/Economy editors. They now use `MessageBundle.text()`. (Bedrock test)
- Bedrock forms received Java hex colour codes, which Bedrock shows as the wrong colour (often black text). Form text
  now uses the nearest of Bedrock's 16 colours. (Bedrock test)
- A YAML typo during a reload reset the plugin to its built-in defaults and printed a long stack trace. The settings
  loaded before are now kept, the error is one line with file, line and column, and `/nexus reload` names the broken
  files. (security test)
- A negative shop price (other than -1) silently turned buying or selling off for that item; it is now reported. (security test)
- NexusSkills `auraskills.mode: off` was ignored: YAML reads an unquoted `off` as the boolean false, so AuraSkills kept
  owning skills. `off`, `no` and `false` now all count as off. The same spelling is now accepted for NexusJobs'
  `limits.*: off`. (regression run)
- Test tooling: `srv.sh` starts MariaDB when it is down, `reset.sh` clears bans and resets the world spawn, a1 starts
  homes at 0,0.

### Tested (live, Paper 26.3, MariaDB, all 21 plugins)
- `a9.js` (30 checks) with the real plugins: WorldEdit 7.4.6, BlueMap 5.29, DecentHolograms 2.10.2, Multiverse-Core
  5.8.2, ExcellentCrates 7.2.0 (+ nightcore), AuraSkills 2.4.0, MythicMobs 5.14.0, Skript 2.17.2, TAB 6.2.1,
  DeluxeMenus 1.14.1, Chunky 1.5.66, next to the earlier ones (EssentialsX 2.22, Vault 1.7.3, LuckPerms 5.5.71,
  PlaceholderAPI 2.12.3, WorldGuard 7.0.21, GriefPrevention 16.18.8, ViaVersion 5.12.2). Downloads from Modrinth.
- `testing/bedrock/b1.js` (58 checks): a scripted Bedrock 1.26.60 client through Geyser 2.12.1 and Floodgate 2.2.5,
  every player menu as a chest with taps only, chat prompts, and the same menus as native forms.
- `p1.js` (9 checks): 40 players, about 5,200 actions in 3 minutes (460 shop buys, 460 payments, menus, homes, chat):
  20 TPS, about 30 ms per tick on 4 shared cores, no database or network call in any of 284 samples of the main
  thread, Nexus code in about 1% of them.
- `s1.js` (21 checks): menu items can't be taken with any click type and own items can't be put into menus; two
  buyers on one auction listing (one gets it, one is charged), payment, shop, kit, reward and crate-key bursts (each
  happens exactly as often as allowed), MiniMessage and SQL in names and searches, 38 admin commands as a normal
  player (all refused, nothing changes), broken YAML and invalid prices. A code review found every SQL query
  parameterised (only table names, from the validated prefix, are joined in).
- Unit and MockBukkit tests: 356 tests, 0 skipped, 0 failed.
- Full live regression (`testing/ingame/run-all.sh` order, fresh reset per suite): 335/335 checks. a1 29, a2 27,
  a3 24, a4 38, a5 11, a6 37, a7 41, a8 51, a9 30, s1 21, b1 (Bedrock) 58, p1 (40 players) 9.

### Not tested here
- CoreProtect CE 24.1 refuses to start on Minecraft 26.3; Nexus needs no hook for it (it changes no blocks).
- Shopkeepers, AuctionHouse, Quests, Citizens, MMOItems/MythicLib, ItemsAdder, ModelEngine and Jobs Reborn are not on
  Modrinth and their sites are outside this build environment; their hooks are written to and unit-tested against
  their documented APIs (see INTEGRATIONS.md).
- Bedrock was tested with a scripted client speaking the real protocol, not by a person on a phone or console. A real
  Discord server was not used (a local stand-in for its API was).

### Breaking changes
- None. API 5 only adds to API 4. Data, tables and config values are unchanged; new config keys (`worldedit`,
  `bluemap`, `maps`, `holograms.provider`) are added with defaults on first start.
- Behaviour change: a config file with a YAML error during a reload now keeps the previous settings instead of
  switching to the defaults.

## Phase 5 – Cosmetics, Discord, Admin dashboard (2026-12-02)

Fifth phase of the 21-plugin roadmap: three new plugins and a few events added to existing ones. No existing table,
config value or content file is changed; new plugins create their own tables through numbered migrations.

### New plugins
- **NexusCosmetics**: particles (11 shapes), trails, join, kill and victory effects and pets; 16 examples in
  `cosmetics.yml`, rarities, menus by type, 5-second previews, unlock by permission, free or bought with in-game money
  (with confirmation), `/cosmetics give|take`, per-type permissions, view distance and particle budgets per tick,
  hides effects of vanished/spectating players, safe pets (can't be hurt, targeted, leashed or ridden; removed on quit
  and after a crash). See [NexusCosmetics.md](NexusCosmetics.md).
- **NexusDiscord**: sends through **DiscordSRV** (when installed) or **webhooks** (no bot token needed). Join, leave,
  first join, chat, death, server start/stop, staff notifications (every admin log entry, filterable), auction,
  crate and quest announcements, a live server status message that is edited in place, configurable embeds
  (`formats.yml`) and channels, `env:` webhook URLs that are never logged, Discord commands with role checks and
  linked-account profiles (through DiscordSRV), `/ndiscord link|staff|status|test|reload`. Falls back to webhooks if
  DiscordSRV stops. See [NexusDiscord.md](NexusDiscord.md).
- **NexusAdmin**: the `/nexus admin` dashboard (also `/nadmin`): players and player statistics with teleport, bring,
  inventory and ender chest (read-only without the edit permission), heal and kick; economy, warps, crates, quests,
  origins, jobs, claims and rewards sections; plugin status and reload, integration status, database status and
  schema versions, reload everything, debug tools and a masked debug report, and the admin log. Every button has a
  permission, checked when drawn and when clicked; sensitive actions are logged. See [NexusAdmin.md](NexusAdmin.md).

### NexusCore (API version 4), NexusAuction, NexusCrates
- `NexusAuditEvent`, fired on the main thread for every admin log entry (secrets already masked).
- NexusAuction: `AuctionListedEvent`, `AuctionSoldEvent`. NexusCrates: `CrateWinEvent`.

### Fixes found while testing
- Reloading NexusDiscord (or "Reload everything") waited up to 3 seconds on the server thread for webhook messages
  still queued, for example when Discord was unreachable. The old queue now drains in the background
  (`transport.reload-drain-millis`); a full reload with 21 plugins went from 2.9 s to 0.4 s. Found by the a1 regression.
- NexusDiscord now notices when DiscordSRV stops (such as when it has no bot token) and keeps sending through webhooks.

### Breaking changes
- None. API 4 only adds to API 3; Phase 1–4 plugins and their data work unchanged. The three new plugins need
  NexusCore from this release (API 4).
- `/nexus admin` is new; `/nexus menu` (NexusMenus) stays as it was. NexusAdmin registers no command that another
  Nexus plugin uses.

### Testing
- 349 unit tests (MockBukkit) across 21 plugins, all passing, none skipped.
- Live: the new `a8.js` (51/51) on Paper 26.3 with MariaDB and all 21 plugins: cosmetics (menu, free and bought
  cosmetics with confirmation, particles seen by another player, hide, trail, locked refusal, preview, pet, victory
  effect); NexusDiscord against a local stand-in for Discord's webhook API (join, leave, chat escaping, no mentions,
  staff note and admin log entries, auction and quest posts, status message posted, edited in place and set offline
  on stop, no webhook URL in the log); the admin dashboard (permission refusal, sections, database tile, player page,
  heal, inventory, give money with prompts and confirmation, admin log, plugin and schema pages, debug report without
  secrets). Rate limits, retries, queue overflow and crate posts are covered by the unit tests.
- Phase 1–4 bot suites again with all 21 plugins: a1 29/29, a2 27/27, a3 24/24, a4 38/38, a5 11/11, a6 37/37,
  a7 41/41; with a8 that is 258/258. a1 first failed on the slow reload (fixed above, then 29/29). a7 first failed
  twice: once on NexusDiscord warnings left over from a8's test config (reset.sh now restores NexusDiscord's default
  config), and once because the bot stood too far from the body's drops to pick them up (the test now walks onto
  the spot). Neither of those two was a plugin bug.
- DiscordSRV 1.30.5 installed without a bot token: NexusDiscord hooks in, sees DiscordSRV stop and keeps sending
  through webhooks, with no errors.
- Not testable here: posting into a real Discord server (needs a real webhook or bot token) and Bedrock (Geyser).

## Phase 4 – Origins, Skills, Jobs, Items, Quests, Combat (2026-12-01)

Fourth phase of the 21-plugin roadmap: four new plugins and big upgrades to Quests and Combat. Existing data is kept:
table changes are numbered migrations that only add tables, new config keys are added to your files without changing
values you set, and content files (`quests.yml`, `origins.yml`, `items.yml`...) are never rewritten by an update.

### New plugins
- **NexusSkills**: nine skills levelled by what players already do (NexusCore progress events, counted once, after
  protection plugins), passive bonuses (double drops, melee/bow damage, damage reduction, health), level rewards,
  menus, leaderboards, XP boosts by permission or LuckPerms meta. Hands over to **AuraSkills** when it is installed
  (no double XP; menus and placeholders show AuraSkills levels). See [NexusSkills.md](NexusSkills.md).
- **NexusJobs**: eight jobs paying money and job XP per action, income growing with level, salaries (optionally only
  for active players), perks, rewards, daily limits (formulas), place-break farming protection, batched economy
  deposits, leaderboards, in-game editor. Pauses next to **Jobs Reborn** and imports its levels
  (`/jobs import jobsreborn`, preview first, never overwrites). See [NexusJobs.md](NexusJobs.md).
- **NexusOrigins**: ten example origins with attributes, conditional effects, passives, abilities (sneak + swap
  hands, works on Bedrock), origin levels and rewards, origin-only recipes, forced selection on join, switching
  with cost and cooldown, in-game editor. See [NexusOrigins.md](NexusOrigins.md).
- **NexusItems**: custom items with rarities, categories, abilities (8 triggers, 11 types), held/worn effects,
  attributes, restrictions (permission, world, level, origin), shaped/shapeless/furnace recipes with custom
  ingredients, automatic refresh of outdated items, item browser, in-game editor. See [NexusItems.md](NexusItems.md).

### NexusQuests
- New quest types **story** (done once, chains) and **repeatable** (`cooldown`, `max-completions`); permanent quests
  are shown as "Side quests".
- New objectives: `BREAK`, `SMELT`, `TAME`, `CONSUME`, `ENCHANT`, `COLLECT` (with `take`), `VISIT`, `NPC`, `COMPLETE`;
  `KILL` accepts `mythicmobs:<MobType>`; custom item ids in `COLLECT`.
- **Citizens NPC quest givers**: accept and hand in at the NPC, NPC quest menu, automatic turn-in, `/quests npc` to
  bind the NPC you look at.
- **Quest levels and quest XP** (`quest-xp`, `min-level`, `levels.xp-formula`), `next` for chains, accept and
  abandon, unlock notices, join reminder, optional progress boss bar, locked quests shown with the reason.
- **In-game editor** (`/quests editor`) for quests and objectives.
- `/quests accept`, `abandon`, `level`, `top`, `xp`, `editor`, `npc`, `story`, `repeatable`.
- `QuestAcceptEvent` (cancellable) next to `QuestCompleteEvent`.
- Migration 2: `nexus_quest_stats` (completions) and `nexus_quest_players` (quest XP), filled from completed rows.

### NexusCombat
- **Safe zones**: your own areas (box or sphere) and **WorldGuard** regions (pvp deny, or listed ids). No PvP into or
  out of them; tagged players can't walk, ride or teleport in. `/combat zones`, `%nexus_combat_safezone%`.
- **Logout bodies** (`combat-log.npc`, off by default): a killable stand-in with the player's armour; killing it drops
  their items, which they lose on rejoin; survives a restart.
- Never punishes logouts while the server stops; `CombatTagEvent`, `CombatUntagEvent`, `CombatLogEvent`.
- `mob-tag-seconds`, `blocked-items` (chorus fruit), `ender-pearl-cooldown-seconds`, boss bar colour and style.
- Anti-cheat friendly: no velocity changes; entry is a normally cancelled move. See the doc's compatibility notes.

### NexusCore (API version 3) and NexusMenus
- `Formula` (safe maths expressions), `KeyFilter`, `ProgressSource`, `LevelRewards`, `ProgressBar`, `PlayerArgs`,
  `Area`, `Experience`.
- Progress events (`NexusProgressEvent`) for block break/place, harvest, kills, craft, fish, smelt, enchant, breed,
  tame, consume, damage dealt/taken, projectile hits, with core-wide placed-block tracking.
- `AbilityAction` / `AbilityType` shared by Origins and Items.
- `CustomItemService` with providers for NexusItems, ItemsAdder, MMOItems and MythicMobs; `item: <id>` in every item
  definition and reward.
- Reward bundles can grant `permissions` (LuckPerms).
- `IntegrationService.npcId(entity)` (Citizens) and `mythicMobType(entity)` (MythicMobs).
- NexusMenus `ChatPrompt` for editor questions.

### Fixes
- Jobs' explorer job no longer prints "not a vanilla material" notes for world names.
- `BLINK` landed in the ground (and did nothing) for players smaller or bigger than normal, such as a Dwarf origin
  or a changed `scale` attribute; it now uses the player's real eye height. Found by the live test.
- A right-click item ability no longer also does the item's vanilla use (an Eye of Ender with Blink was thrown and
  used up). Found by the live test.
- `VISIT` quest objectives now also count when a player teleports into the area or joins inside it.

### Breaking changes / behaviour changes
- **API 3**: the four new plugins and the upgraded Quests need NexusCore with API 3 (this release). Phase 1–3 plugins
  keep working with it.
- **Developers**: `RewardBundle` has a new record component (`permissions`); `Quest`, `Objective` and `QuestCategory`
  changed (new types and fields; `Objective.Area` is now `dev.nexus.core.util.Area`); `CombatSettings` gained fields;
  `NexusCombat.combatLogged(Player)` is now `combatLogged(Player, boolean kicked)`.
- **NexusQuests**: `tracking.placed-block-memory` is gone; NexusCore tracks placed blocks for every plugin. Locked
  side quests are now shown in the lists (`menus.show-locked: false` hides them). Old `category: daily|weekly|permanent`
  files load unchanged. The new example quests only appear in new installs (your `quests.yml` is not touched).
- **NexusCombat**: safe zones are on by default. On servers with WorldGuard, regions with `pvp: deny` now keep tagged
  players out and block hits into them; set `safe-zones.worldguard.enabled: false` (or `safe-zones.enabled: false`)
  for the old behaviour. Chorus fruit can't be eaten while tagged (`while-tagged.blocked-items: []` to allow it).
- **NexusCombat**: players who log out while the server is stopping are no longer punished.

### Testing
- 312 unit tests (MockBukkit) across 18 plugins, all passing, none skipped.
- Live: Paper 26.3 with MariaDB, Vault, EssentialsX, LuckPerms, PlaceholderAPI, WorldGuard and GriefPrevention; the
  Phase 1–3 bot suites again (a1 29/29, a2 27/27, a3 24/24, a4 38/38, a5 11/11, a6 37/37) plus the new `a7.js`
  (41/41), 207/207 checks from a fresh database.
- Not testable here: Citizens, AuraSkills, Jobs Reborn, MythicMobs and MMOItems (downloads blocked), and Bedrock
  (Geyser). Their code paths use the plugins' documented APIs through reflection and are covered by unit tests with
  stand-ins where possible; see INTEGRATIONS.md.

## Phase 3 – Shop, Auction, Claims, Crates, Rewards (2026-12-01)

Third phase of the 21-plugin roadmap. Existing data is kept: every table change is a numbered migration that only
adds columns and tables, and new config keys are added to your files without changing values you set.

### NexusShop
- **Stock**: per item `stock:` in shop.yml with server stock, restock period (`1d`, `7d`, `never`), per-player buy
  and sell limits per period, and optionally sold items going back into stock. Shown on the item; sold-out items say
  when they refill. Stored in `nexus_shop_stock` / `nexus_shop_limits`, written off the main thread.
- **Confirmation** for purchases of `confirm.buy-above` (default 1,000) or more.
- `/shop log [player] [count]`: the transaction log in chat, also from the console (`nexusshop.admin.log`).
- `/shop restock <all|category|category item>`; the item editor gained stock, restock time and both limits.

### NexusAuction
- Every listing, purchase, cancel, expiry, staff removal and collection-box claim is a **conditional update in a
  database transaction**; items and money only move once the database confirms it. Two buyers at once: one gets
  it, the other is never charged (tested live). Safe with two servers sharing MySQL.
- **Categories** (configurable, material wildcards and groups), **history** (`/ah history`), **recent sales**
  (`/ah sales [item]`).
- **Moderation**: `/ah admin` view, `/ah cancel <id> [reason]`, `/ah purge <player> [reason]`; items go to the
  seller's collection box, the seller is told, and removals are written to the admin log.
- Listing fee and sales tax are now stored per sale.

### NexusClaims
- **Claim blocks**: chunk limit = base (permission/meta/default) + playtime (`chunks-per-hour`, `max-earned`) +
  staff bonus (`/claim bonus`) + bought (`/claim buy`). `/claim blocks [player]`.
- **Transfer**: `/claim transfer <player> [claim]` and a menu button, with confirmation and limit checks.
- **Staff**: `/claim all [player]` menu of every claim (manage, teleport, sort), `/claim tp <id>`.
- **WorldGuard**: chunks overlapping a region can't be claimed (`allowed-regions` to allow some).
- **GriefPrevention**: chunks overlapping a GP claim can't be claimed; `/claim import griefprevention [confirm]`
  imports GP claims (preview first, owners and trust kept, never twice). File storage only.
- Both hooks are optional soft dependencies; neither plugin is replaced.

### NexusCrates
- **Admin editor** (`/crate editor`): create, rename, icon, key mode, animation, preview, permission, get key,
  delete; prizes added from the item in hand, weight, rarity, broadcast, icon, name, remove.
- **Statistics** (`/crate stats [crate]`): openings per crate, wins per prize next to the configured chance, unique
  players, top openers. Kept `statistics.keep-days`.
- **Duplicate-reward protection**: each opening is logged `PENDING` before the animation and marked `GIVEN`
  conditionally; a crash mid-animation delivers the prize on the next join, never twice.
- `/crate delete <crate> confirm`.

### NexusRewards
- **Weekly** and **monthly** rewards (calendar weeks from `week-starts`, calendar months).
- **Streak bonus**: +`percent-per-day` money per streak day, up to `max-percent`.
- **Claim history** menu (`/rewards history [player]`).
- **Anti-exploit**: AFK time doesn't count towards playtime rewards; optional daily claims per IP (hashed, never
  stored in plain text); optional minimum playtime before claiming.

### NexusCore / NexusMenus
- `MaterialPatterns` (shared material wildcard and group matching, now also used by Claims' protection lists).
- `TimeFormatter.formatDate` / `formatDateTime` for history menus.
- New `loading` and `empty` menu presets.

### Breaking changes / behaviour changes
- **NexusClaims**: players now earn extra chunks from playtime (1 per hour, up to 32) on top of their old limit.
  Set `claim-blocks.chunks-per-hour: 0` to keep the old limits exactly.
- **NexusClaims**: with GriefPrevention installed, NexusCore gives `/claim`, `/trust` and `/untrust` to NexusClaims
  (logged at start-up; GP's stay reachable as `/griefprevention:claim`). Add them to
  `command-conflicts.leave-to-others` to keep GP's.
- **NexusClaims**: chunks inside WorldGuard regions or GriefPrevention claims can no longer be claimed. Existing
  NexusClaims claims are not touched.
- **NexusRewards**: playtime rewards ignore AFK time. `anti-exploit.count-afk-playtime: true` restores the old
  behaviour.
- **NexusAuction**: the `/ah` Category and History buttons, and the Claims Transfer/Teleport and Rewards
  Weekly/Monthly/History buttons, need their letters in your existing menu layouts (missing menus and button
  definitions are added automatically; layouts you have are never rewritten).
- No API removals. `CrateService` and `RewardListMenu` (was `PlaytimeMenu`) changed constructors; only matters for
  code that builds them directly.

### Upgrading from Phase 2
1. Stop the server, back up `plugins/` and the database.
2. Replace the 5 JARs (and NexusCore/NexusMenus); start. Migrations run automatically: `auction` v2, `shop-stock`
   v1, `claims` v2, `crates` v2, `rewards` v2. Checked on the Phase 2 MySQL test database: all existing rows kept,
   only new columns at their defaults.
3. Content files are never changed on update: add `stock:` to shop.yml items, and `streak-bonus`, `week-starts`,
   `weekly:`, `monthly:` to rewards.yml (copy from the defaults in the JARs).
4. Add the new button letters to your menu layouts, or delete those `menus.yml` files for fresh ones.

### Fixed during testing
- Rewards: the per-IP daily count wasn't re-read on a new day.
- Crates: marking an opening as given could run before its insert on MySQL (now chained).
- Claims: teleporting from the staff list now uses NexusCore's safe teleport.

### Tests
- 227 automated tests, all passing, none skipped (Auction 17, Shop 15, Claims 17, Crates 11, Rewards 14, plus the
  existing modules).
- Live Paper 26.3 on MariaDB with Vault, EssentialsX, LuckPerms, PlaceholderAPI, **WorldGuard 7.0.21 + WorldEdit
  7.4.6** and **GriefPrevention 16.18.8**: from a fresh database, the Phase 1–2 bot suites (118 checks) and the new
  Phase 3 suite `a6.js` (37 checks: two buyers at once, categories, history, staff purge and collection; shop stock,
  limits, confirmation, log; weekly reward and history; crate editor, openings, statistics; claim blocks, bonus,
  transfer, staff list, WorldGuard and GriefPrevention refusals, GP import preview/import/re-import) all passed,
  155 of 155.

### Not verified yet
- Bedrock (Geyser can't run on the test machine).
- A hard crash mid crate animation on the live server; recovery is covered by unit tests (PENDING rows delivered on
  join, exactly once).
- GriefPrevention's MySQL storage mode (not supported by the import).

## Phase 2 – Economy, Homes, Warps, Spawn, Kits (2026-11-30)

Second phase of the 21-plugin roadmap. Existing data is kept: every table change is a numbered migration, and new
config keys are added to your files without changing values you set.

### New plugin: NexusEconomy
- Balances, `/pay` (with confirmation above a limit, tax, cooldown, offline payments), `/baltop`, transaction history,
  and an economy menu (balance, pay a player, history, richest players, staff account management).
- Currency symbol, name, decimals (0–4), `k`/`m`/`b` suffixes, starting and maximum balance.
- `provider: auto | nexus | external`: next to EssentialsX it leaves the money with Essentials by default; in `nexus`
  mode it registers with Vault at the highest priority. Works with VaultUnlocked (tested on 2.20.3) and without Vault.
- `/eco import essentials|vault [overwrite]`, staff give/take/set/reset, large-transaction and income alerts,
  admin log entries, history retention.
- Anti-duplication: all balances under one lock, transfers in one step, amounts stored as whole 1/10,000 units,
  batched async saves with a final flush on shutdown.

### NexusWarps
- Warp categories (config.yml `categories`, with icons, permissions and staff-only categories) and a Categories menu.
- Visit prices per warp, paid to the owner (or to nobody for server warps), with `bypass.cost`.
- `teleport.blocked-from-worlds`; `/warps import essentials [overwrite]` (keeps Essentials per-warp permissions).

### NexusHomes
- Per-world home limits (`homes.world-limits`) and worlds `/home` can't be used from (`teleport.blocked-from-worlds`).
- `/homes import essentials [overwrite]`.

### NexusKits
- In-game admin kit editor (`/kit editor`, `/kit edit <kit>`): items in a chest, name, description, icon, cooldown,
  cost, permission, one-time, first-join, availability window, preview, delete.
- Timed kits: `available-from` / `available-until` (`yyyy-MM-dd HH:mm`, time zone in `kits.time-zone`).
- `/kit import essentials [overwrite]`: items (with Essentials item aliases, names, lore, enchantments, colours,
  base64 items), delays, one-time kits, money and commands. Unsupported item meta is listed, not silently lost.

### NexusSpawn
- World-specific spawns (`/spawns world <world> <spawn|none>`, or nearest spawn in the same world).
- New-player onboarding: timed steps with messages, console commands and player commands.
- `/spawns import essentials [overwrite]`: EssentialsSpawn group spawns and the newbies spawn.

### NexusCore
- `EssentialsData` helper shared by all importers (reads Essentials files off the main thread).
- Config merging now also adds new empty sections (such as `world-limits: {}`) to existing files.
- Vault/EssentialsX integration texts updated.

### Fixed during live testing
- A `max-balance` default above the highest storable amount (now 100 billion, and larger values are capped with a warning).
- Empty default sections were not added to existing config files.
- Essentials kits using item aliases or `slot:` lines were not imported.

### Upgrading from Phase 1
- Add `NexusEconomy-1.0.0.jar` if you want it. With EssentialsX installed it changes nothing about who holds the
  money until you set `provider: nexus`.
- Existing menus.yml files are kept, so the new Warps **Categories** button only appears after you add it to your
  layout (see NexusWarps.md). New Kits menus are added automatically.
- Onboarding is on by default for players joining for the first time; turn it off with `onboarding.enabled: false`.

### Tests
- 201 automated tests, all passing (166 after Phase 1, plus NexusEconomy 19 and new Homes, Kits, Spawn, Warps and
  Core tests).
- Live Paper 26.3 on MariaDB with Vault, EssentialsX + EssentialsSpawn, LuckPerms and PlaceholderAPI: the five
  two-player bot suites passed 129 of 129 checks (a1 29, a2 27, a3 24, a4 38 new Phase 2 checks, a5 11 with
  `provider: nexus`). VaultUnlocked 2.20.3 checked separately. The Warps database migration was checked on a
  Phase 1 SQLite database (warp kept, new columns added).

### Not verified yet
- Bedrock (Geyser can't run on the test machine).
- Essentials base64 (`@...`) kit items on a live server; the parsing uses Paper's own item format.

## Phase 1 – NexusCore + NexusMenus (2026-11-30)

First phase of the 21-plugin roadmap. The existing 12 plugins keep working; their data and settings are untouched.

### Breaking for server owners
- **New required JAR: NexusMenus.** The menu framework, theme and `/nexus` admin panel moved out of NexusCore. Every
  Nexus plugin with menus now depends on NexusCore *and* NexusMenus.
- NexusCore's `gui.yml` is copied to `plugins/NexusMenus/menus.yml` on first start (only when menus.yml doesn't exist
  yet), so a customised theme is kept. `gui.click-cooldown-ms` is now `click-cooldown-ms` in NexusMenus' config.yml.
- Integration switches moved from config.yml to the new `integrations.yml`. Old `integrations:` values of `false` in
  config.yml are still honoured.

### Breaking for developers
- `dev.nexus.core.gui.*` → `dev.nexus.menus.*`; `ItemBuilder`/`ItemParser` → `dev.nexus.core.item`;
  `nexus.menus()` → `NexusMenus.service()`. Core API version is now 2. See DEVELOPER.md.

### Added
- **Bedrock forms (NexusMenus, off by default):** list menus become button forms, confirm menus yes/no dialogs, chat
  prompts text-input forms, for Floodgate players. Per-menu opt-out and a permission to keep chest menus.
- **31 known integrations** with version detection, minimum versions, `auto`/`true`/`false` per plugin and
  `/nexus integrations [all]`. Most are detection only for now; INTEGRATIONS.md says which phase adds each hook.
- **Languages:** `language:` plus optional `lang/messages_<code>.yml` per plugin, and per-player client language.
- **Admin log:** `nexus_admin_log` table, `/nexus log [player] [count]`, console output, secrets masked.
- **Progress events:** shared `NexusProgressEvent` for 14 activity types (for Skills, Jobs, Quests), with placed-block
  tracking stored in chunk data so re-broken blocks earn nothing.
- **Persistent cooldowns** (`nexus_cooldowns`), loaded before join.
- **Database transactions** with rollback (`transaction`, `transactionAsync`).
- **Per-plugin debug logging:** `/nexus debug <plugin> [on|off]`.
- **Version checks:** Java 25 and Minecraft version check at startup, API version for add-ons, optional update check
  (off by default, https only, logs only, never downloads).
- **Secret masking** in every Nexus log line and exception message (passwords, tokens, Discord webhooks, URL
  credentials).
- `/nexus info` shows Minecraft, Java and API versions and active integrations.

### Tests
- 166 automated tests, all passing (148 before Phase 1, plus 7 Bedrock form tests with a simulated Bedrock player,
  9 Core service tests, 2 gui.yml upgrade tests).
- Live Paper 26.3 (build 271): all 13 plugins enable with no errors; gui.yml import, `/nexus info`, `integrations`,
  `debug`, `log`, `modules` and `reload` checked from the console.
- In game (Mineflayer bot): the first suite passed 24 of 28 checks. 3 of the 4 misses expect MySQL, EssentialsX,
  Vault and LuckPerms, which were not installed on this run (they passed in the 2026-11-29 full-stack run); the 4th
  expected 11 modules and found 12 because NexusMenus is now one. The script now expects 12.

### Not verified yet
- Bedrock forms with a real Bedrock client (Geyser can't run on the test machine).
- The full two-player in-game suites with the Vault/EssentialsX/LuckPerms/PlaceholderAPI/MySQL stack. Planned for the
  end of Phase 2.

## In-game test pass (2026-11-29)

Every plugin was driven from a real Minecraft Java client (a headless Mineflayer bot, two players for PvP and the
auction) on Paper 26.3 with MySQL (MariaDB 10.11), Vault, EssentialsX economy, LuckPerms 5.5 and PlaceholderAPI 2.12.

### Fixed
- **Commands taken by EssentialsX.** With EssentialsX installed, `/kit`, `/home`, `/sethome`, `/delhome`, `/warp`,
  `/setwarp`, `/delwarp`, `/sell` and `/worth` ran EssentialsX instead of Nexus. Nexus now takes those names over
  (new `command-conflicts` section in NexusCore's config.yml; `leave-to-others` keeps any you prefer), and re-checks
  after every plugin has loaded.
- **Errors on reload with players online.** Reloading (admin panel or `/nexus reload`) sent each player a new command
  list while modules were still re-registering, and Paper logged `ConcurrentModificationException` from its command
  builder threads. Command list updates are now batched into one update on the next tick.
- **Quest order after relogging.** Daily and weekly quests could come back in a different order after a relog or
  restart (the database returns rows in any order). They now always follow the order in quests.yml.

### Verified in game (80 checks, all passing, no server errors)
- NexusCore admin panel (info, integrations, modules, back, debug toggle, reload with confirmation), `/nexus info`.
- Homes: `/sethome`, menu create via chat prompt, options menu, teleport from the menu and `/home` with warm-up,
  delete with confirmation. Warps: `/setwarp`, menu, right-click teleport, `/warp`, filter and sort buttons.
- Spawn: `/spawn`, spawns menu, spawn protection against a non-op player.
- Shop with EssentialsX money through Vault: buy, right-click sell, `/sell hand`, `/worth`, sell all with
  confirmation, admin editor. Kits: preview and claim, one-time kit, paid kit. Daily rewards (items and money),
  playtime and rank submenus. Quests: real block mining counts, completion and claiming.
- Auction: sell from the menu with a chat price, a second player buys it, money moves (with the 5% tax).
- Claims: claiming, a stranger can't break blocks, trusting lets them, claim menu, flags, map.
- Crates: key item on the crate block plays the animation and gives the prize, virtual key from the menu, preview
  with chances, hologram present. Combat: hits tag both players, `/spawn` blocked, combat menu timer, combat logging
  kills and broadcasts, `/pvp`. PlaceholderAPI `%nexus_*%` placeholders. LuckPerms numeric limits and meta.
- Storage on MySQL (MariaDB 10.11).

### Not verified in game
- Geyser/Floodgate and Bedrock players: Geyser shuts down without access to Microsoft's servers, which the test
  machine doesn't have, and no headless Bedrock client was available.
- Real vanilla clients (the bot is Mineflayer through ViaVersion), online-mode logins, and more than two players.


## Stages 5–10 – Kits, Rewards, Quests, Combat, Crates, Spawn, shop editor and integration (2026-11-29)

### NexusKits (Stage 5)
- Kits with cooldowns, one-time kits, prices, permissions, first-join kits, a kits menu and a preview menu with a claim
  button. `/kit create|setitems` save your inventory exactly, plus `setcooldown`, `delete`, `give`, `reset`.
- Placeholders `%nexus_kits_available%`, `%nexus_kits_cooldown_<kit>%`.

### NexusRewards (Stage 5)
- Daily login rewards on a 7-day calendar (calendar or rolling days, streak reset on a missed day, milestones),
  playtime rewards (once or repeating) and rank rewards with their own cooldowns, each with a menu.

### NexusQuests (Stage 6)
- Daily, weekly and permanent quests (kill, mine, farm, fish, craft, breed, place) with weighted random daily/weekly
  picks, quest chains, progress bars in menus, action-bar progress, auto-claim, rerolls and admin tools. Placed
  blocks don't count as mined, crops only count when fully grown.

### NexusCombat (Stage 7)
- Combat tagging (players, projectiles, TNT, lingering potions, pets; optional monsters) with an action-bar or boss-bar
  countdown. While tagged: blocked commands (blacklist or whitelist, matching aliases and `plugin:` forms), no
  teleports (NexusCore teleports and `/tp` style), optional ender pearl, flight and elytra rules.
- Combat logging kills the player (items drop), tells the server and runs commands; kicks are exempt by default.
- `/pvp on|off` with a cooldown (saved per player) and new-player protection for the first 30 minutes of playtime.
- Status menu (`/combat`), admin tag/untag/status, placeholders.

### NexusCrates (Stage 8)
- Crates with weighted prizes and rarities, key items and virtual keys (`physical`, `virtual` or `any`), three
  animations (roll, shuffle, instant), a preview with chances, crate blocks with holograms, and broadcasts.
- The prize is chosen before the animation; closing the menu, logging out or a restart still gives it exactly once.
  Keys aren't used when the prize doesn't fit. Virtual key changes are single atomic SQL statements.
- In-game editing: `/crate create`, `setblock`, `removeblock`, `addreward` (held item), `removereward`, `setweight`.
- Works next to ExcellentCrates (soft dependency, separate key tags, `/ncrate` alias).

### NexusSpawn (Stage 9)
- Named spawns with priorities and permissions, a first-join spawn, `/spawn`, `/spawn <name>`, `/spawns` menu,
  `/spawn send`, `/setspawn`, `/delspawn`. Custom join, first-join and quit messages, a private welcome, silent join.
- Respawn at spawn (beds optional), void rescue, and spawn protection (build, PvP, damage, hunger, hostile mobs,
  explosions). Blocked PvP at spawn never combat-tags; tagged players can't `/spawn`.

### NexusShop – admin editor (Stage 10)
- `/shop editor`: the shop in edit mode. Set buy/sell prices by typing in chat (`off` disables), change units per
  sale, delete items with a confirmation, add the held item, and set a category's icon from your hand.
- Commands `/shop additem`, `setprice`, `removeitem`, `addcategory`, `removecategory`. Named or enchanted items are
  stored exactly (`serialized:`). New permission `nexusshop.admin.edit`.

### NexusCore fixes found during integration
- **Database deadlock:** when a player joined without having been preloaded (for example after a plugin reload),
  NexusCore held one database connection while asking for a second one. With SQLite (one connection) this froze
  profile loading for 10 seconds and failed. The profile now loads on a single connection. Regression test added.
- **Deleted entries came back:** content files (`kits.yml`, `quests.yml`, `rewards.yml`, `shop.yml`, `crates.yml`,
  `spawns.yml`) were merged with the bundled defaults on every load, so a kit, quest, shop item or prize you deleted
  reappeared after a restart. They are now only copied when missing (`ConfigService.loadContent`). Normal config and
  message files still gain new keys after updates.
- YAML keys `on`/`off`/`yes`/`no` in `gui.yml` are now quoted, so YAML doesn't read them as true/false.

### Verified
- `mvn clean install` builds all 12 JARs. **145 automated tests pass, 0 skipped** (core 48, homes 10, warps 10,
  shop 10, auction 11, claims 12, kits 8, rewards 8, quests 8, combat 8, crates 7, spawn 5).
- Live Paper 26.3 build 270 server with all 12 plugins: every plugin enables with no errors, all database migrations
  apply, `/nexus modules` lists 11 modules, `/kit list`, `/crate list`, `/spawns` and `/combat` work from the
  console, `/nexus reload` reloads everything in 145 ms, crate holograms appear when the crate's chunk loads (one per
  crate block, no duplicates after `/nexus reload crates`) and disappear with the chunk.

### Not verified live
- Anything that needs a real Java or Bedrock client: opening crates and their animations, combat tagging and combat
  logging, PvP toggles, kit/quest/reward menus, the shop editor, join messages and spawn protection. These are covered
  by the MockBukkit tests above, which drive the same listeners, commands and menus.
- Vault/economy prizes and prices on the live server (no economy plugin was installed there), PlaceholderAPI output
  (not installed there), and MySQL (all live and automated runs used SQLite).

## Stage 4 – NexusClaims 1.0.0 (2026-11-29)

### NexusClaims
- Chunk claims: `/claim` claims the chunk you stand in and joins an adjacent claim of yours; chunk and claim limits
  from permissions or LuckPerms meta, buffer between players' claims, disabled worlds, optional price per chunk with
  partial refund, server claims, admin bypass.
- Four trust levels (access, container, build, manager), `/trust`, `/untrust`, managers who can trust up to build.
- Seven flags (PvP, explosions, fire spread, monster spawning, mob griefing, public access, public containers), with
  per-flag defaults and a list of the ones players may change.
- Protection for breaking/placing, buckets, block use (configurable block and item lists with wildcards), containers,
  animals, villagers, item frames, armor stands, paintings, vehicles, PvP (including projectiles, potions and TNT),
  explosions, fire, mob griefing and trampling, natural monster spawns, and liquids/pistons/dispensers across borders.
- Menus: claims list, claim, trusted players, member level, flags, a 9×5 claim map (click wilderness to claim), plus
  a confirmation before deleting. Enter/leave messages (action bar or chat) and particle borders (`/claim show`).
- Placeholders `%nexus_claims_count|chunks|chunk_limit|claim_limit|here_owner|here_name%`.

### Verified
- `mvn clean package` builds all six JARs with no compiler warnings in plugin code.
- 99 automated tests pass (12 new for NexusClaims). They cover claiming, extending, chunk and claim limits
  (config and permission based), other players' land, the buffer, disabled worlds, price and refund, break/door/
  chest/bone meal/crafting table checks at each trust level, managers' limits, public flags, flags players may not
  change, PvP, explosions, liquid flow into a claim, enderman griefing, natural monster spawning, enter/leave
  messages, bypass, server claims, admin unclaim, persistence of chunks/members/flags, deletion from the database,
  every menu path (flags toggle, trust through chat, level change, remove, rename, delete with confirmation, the map
  with claiming, panning and opening a claim), console use, help, unknown players and tab completion.
- Live Paper 26.3 build 270 server with all six plugins: everything enables, the claims migration applies, all
  block and item patterns in the default config match real materials, and `/claim help`, `/claim list`,
  `/claims` from the console and `/claim reload` run cleanly.

### Not verified live
- Protection and menus with a real Java or Bedrock client, particles, and pistons, dispensers, fire spread and
  hanging entities in a running world. These are covered by code review, and partly by the MockBukkit tests.

## Stage 3 – NexusShop 1.0.0 and NexusAuction 1.0.0 (2026-11-29)

### NexusShop
- Category menu (slots from shop.yml), item lists with buy/sell prices, quantity menu (±1/16/64 units, buy, sell,
  sell all of item), sell-all with confirmation, Java right-click quick selling; Bedrock works with single taps.
- `/shop [category]`, `/shop sellall|list|reload`, `/sell [hand|all]`, `/worth`; per-unit prices, custom items,
  category/item permissions, exact item matching, no charge when the inventory is full, transaction log table.

### NexusAuction
- Browse menu with sort, chat search, my listings, collection box, sell-item-in-hand; buy and cancel confirmations.
- `/ah sell <price> [amount]` (250, 1.5k, 2m), `search`, `listings`, `collect`, `cancel`, `info`, `reload`.
- Listing limits, min/max price, blacklist, listing fee, sales tax, expiry into the collection box, offline sellers
  paid immediately and told on join, admin cancel to the seller's box, items stored in Paper's versioned format.

### NexusCore changes
- `InventoryUtil` (count, all-or-nothing remove, space, give into storage slots only) and `ItemSerializer`.

### Verified
- `mvn clean package` builds all five JARs with no compiler warnings in plugin code.
- 87 automated tests pass: 47 NexusCore (2 new), 10 Homes, 10 Warps, 9 Shop, 11 Auction. Shop and Auction tests
  use an in-memory economy in place of Vault and cover buying/selling maths, units, refusals that must not charge
  or take items (no money, full inventory, no economy, failed payout with refund), exact item matching, sell
  hand/all, worth, logging, category permissions, reload with an invalid entry, console help and tab completion,
  every menu path (quantity buttons, confirmations, quick sell, search through chat, sort, my listings, cancel to
  collection box, claim all), double-buy prevention, expiry, offline seller payout and join notification, and
  persistence of listings across restarts.
- Live Paper 26.3 build 270 server with all five plugins: everything enables, the shop and auction migrations apply,
  the shop loads 5 categories / 49 items, the missing-economy warning is shown, and `/shop list`, `/shop help`,
  `/sell`, `/ah help`, `/ah info`, `/ah cancel`, both reload commands and `/nexus reload` run cleanly.

### Not verified live
- Buying and selling with a real Vault economy (Vault and an economy plugin couldn't be downloaded in the test
  environment) and menus with a real Java or Bedrock client. Both are covered by the MockBukkit tests only.

## Stage 2 – NexusHomes 1.0.0 and NexusWarps 1.0.0 (2026-11-29)

### NexusHomes
- Homes menu (paginated, icon per home, count/limit, "set a home here" chat prompt), home options menu (teleport,
  rename, icon picker, move here and delete with confirmation), back/close everywhere, Bedrock single-tap flow.
- `/homes` (+ set, delete, rename, tp, icon, list, others, reload), `/home`, `/sethome`, `/delhome`, all
  configurable; tab completion; console support for list/others/help.
- Limits by permission or LuckPerms meta, name rules, blocked names, disabled worlds, overwrite option, cooldown,
  warm-up, safety check, admin view and management of other players' (also offline) homes.
- PlaceholderAPI: `%nexus_homes_count|limit|remaining|names%`.

### NexusWarps
- Server warps (optional per-warp permissions) and player warps (limits, optional cost, public/private).
- Warps menu with filter (all/server/player/mine) and sort (name/visits/newest), create-here button; options menu
  (teleport, rename, description, icon, visibility, move, delete, permission for server warps).
- `/warps` (+ create, server, delete, rename, desc, icon, public, private, move, setperm, edit, info, list, tp,
  reload), `/warp`, `/setwarp`, `/delwarp`; visit counter; hidden warps behave as non-existent.
- PlaceholderAPI: `%nexus_warps_total|server|owned|limit|visits_<warp>%`.

### NexusCore changes
- `ItemBuilder.retype`, `IconPickerMenu`, `StoredLocation`, `NexusCommand.fallback`.
- Fix: default config files are now read from the plugin's own JAR rather than the shared class path, so a
  module's `config.yml`/`messages.yml` can never be mistaken for another plugin's (this showed up in tests).

### Verified
- `mvn clean package` builds all three JARs with no compiler warnings in plugin code.
- 65 automated tests pass: 45 NexusCore, 10 NexusHomes, 10 NexusWarps. The module tests load NexusCore and the
  module in MockBukkit and drive real commands and menu clicks: set/teleport/rename/delete, persistence across
  rejoin, limits and LuckPerms-style permissions, cooldowns, name validation, console output, tab completion,
  every menu button including chat prompts, icon picker and confirmation menus, item protection, admin access to
  offline players' homes, private/restricted warps staying hidden, filters and sorting, visit counting,
  creation cost without an economy, and reload with changed command aliases.
- Live Paper 26.3 build 270 server: all three plugins enable, both database migrations apply, config files are
  created, and `/nexus modules`, `/homes help`, `/homes list <player>`, `/warps list`, `/warp`, `/delwarp`,
  `/homes reload`, `/warps reload` and `/nexus reload [homes|warps]` run cleanly from the console.

### Not verified live
- Menus and teleports with a real Java or Bedrock client (no game client in the test environment); covered by
  MockBukkit tests only. Warp creation cost with a real Vault economy.

## NexusCore 1.0.0 – section 8 UI update (2026-11-29)

- Shared Nexus theme in `gui.yml`: presets for fillers, purple/blue accents, back, close, page, confirm and cancel
  buttons; charcoal/navy panes with purple `#7F5AF0` and blue `#4F8CFF` accents.
- Back navigation between menus, per-menu permissions, open sounds, named items placed by slot, `refresh` action,
  item model components and tooltip styles, live refresh of open menus.
- Shared confirmation menu for important actions.
- Named sound system (`menu-open`, `click`, `success`, `error`, `confirm`, `purchase`, `reward-claim`, teleport
  sounds) and `[sound]` lines in messages.
- Command framework with configurable command names and aliases, permissions, usage, help, argument validation,
  player-only checks and tab completion. `/nexus` now uses it.
- `/nexus` opens an admin panel GUI (status, integrations, modules submenu with reload, reload everything with
  confirmation, debug toggle).
- Design guide for all plugins: [DESIGN.md](DESIGN.md).

Verified: 45 automated tests pass (7 new GUI/command tests: presets and back navigation, menu permissions,
confirmation menu, item models, admin panel navigation end to end, command validation/completion/unregistering,
configurable aliases). Live Paper 26.3 server: plugin enables, `gui.yml` is created, `/nexus`, `/ncore info`,
`/nexuscore modules`, usage, unknown sub-command and player-only errors all work from the console.
Not verified live: menus with a real Java or Bedrock client (no game client is available in the test
environment); covered by MockBukkit tests only.

## Stage 1 – NexusCore 1.0.0 (2026-11-29)

Built against Paper API 26.3 (build 252), Java 25.

### Verified
- `mvn clean package` builds with no compiler warnings (`-Xlint:deprecation`).
- 38 automated tests pass (4 database, 8 text formatting, 5 utility, 21 MockBukkit server tests):
  enable/API registration, config default merge and invalid-YAML fallback, first join/quit/rejoin profile
  persistence, playtime autosave, key/value store, permission limits and overrides, economy with and without a
  provider (refusing negative/NaN amounts, refunding transfers), messages (prefix, safe placeholders, lists,
  disabled and missing keys), teleport warm-up/move cancel/blockers/bypass/unsafe destination, menu item
  protection (clicks, shift-clicks from the player inventory), click anti-spam, YAML menu pagination,
  chat input (answer, cancel, timeout), placeholder registry, module reload isolation, all `/nexus`
  subcommands and tab completion, clean shutdown.
- Live boot on a real Paper 26.3 build 270 server (Java 25): plugin loads and enables, SQLite database and
  migration created through the relocated HikariCP pool, `/nexus`, `info`, `modules`, `player`, `debug`,
  `reload` all run from the console, and the pool shuts down cleanly on `stop`.

### Not yet verified live
- Behaviour with a real player connected (joins, menus, teleports) – covered by MockBukkit tests only.
- MySQL, Vault, PlaceholderAPI, LuckPerms and Floodgate against the real plugins – the code paths compile
  against their official APIs and are exercised with test doubles. Stage 10 covers full integration testing.
