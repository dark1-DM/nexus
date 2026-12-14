# Nexus 2.0.0 release candidate: status

Built from one source tree on 2026-12-14. Every module is versioned `2.0.0` (no `-SNAPSHOT`). Nothing has been deployed anywhere.

## What is in it

76 modules: NexusCore, NexusMenus and 74 plugins (see the table in the README). Included: the hardening branch (journal leases, trade escrow, claim transactions, bank limit, network authentication, CI), the five CookieSMP plugins (NexusNPC, Holograms, Portals, Leaderboards, Scoreboard) and NexusHub. The plugins are independent JARs; every one needs NexusCore and NexusMenus.

## Upgrade notes

- NexusNetwork refuses to start without `security.secret` (32 or more characters, the same on every server). With a shared MySQL or MariaDB database signing is always on. Set the secret before the first start of the new JARs.
- NexusTrade needs Core API 10. Take all JARs from the same candidate folder; mixing JARs from earlier stages (API 8 or 9) is not supported.
- New tables and columns (`trade_escrow`, `claim_transactions`, `bank_accounts.reserved`, journal lease columns) are created by migrations on first start. There is no automatic downgrade; back up the database first.
- NexusBank, NexusContracts, NexusTowns and NexusDuels clean their system account once at the first start and store that in `once_guard` (scope = plugin, key `escrow-provisioned`, `vault-provisioned` or `treasury-provisioned`). Do not delete those rows on a running network.

- JAR file names no longer carry `-SNAPSHOT` (`NexusCore-2.0.0.jar`). Remove the old `*-2.0.0-SNAPSHOT.jar` files from `plugins/` before copying the new ones,, or two copies of each plugin are on disk.
- NexusScoreboard is the command `/sb` (vanilla owns `/scoreboard`) and warns when TAB is installed. NexusHub uses `/menu` and `/guide`, not `/hub`, because NexusSpawn already answers to `/hub`.

## Compatibility actually used in the test runs

| | |
|---|---|
| Paper | 26.3 build 277 |
| Java | 25 |
| Database | MariaDB 10.11 (MySQL 8 was not run) |
| Other plugins loaded | only the NexusVia forks, so that the test clients can join |

Vault, EssentialsX, LuckPerms, PlaceholderAPI, WorldGuard, GriefPrevention, Geyser and Floodgate were **not** loaded in these runs. Earlier stages tested several of them against earlier builds; see the stage folders.

## Test status of this candidate

| Level | Result |
|---|---|
| Build, unit and MockBukkit tests | 76 modules, 1714 tests, 15 skipped (MySQL-only tests, MockBukkit gaps, one preview test). In the final full build two tests failed: `NexusTownsTest.theMenuFlowResidentsAndKicking` and `NexusBusinessesTest.aFiredEmployeeIsNotPaid`. Both passed on three reruns of the single test and in a rerun of their two modules, so they look timing-dependent; the cause was not found. A third flake (`NexusLeaderboardsTest.rankingsAreSortedAndTiesBreakByName`) failed once in the first full build and passed in every run after that. Log: `testing/rc-logs/full-build-final.log`. |
| All modules on one real Paper server | Boots in about 15 s with MariaDB storage, no error from Nexus. |
| Stage 10 suites on that server (Graves, Votes, Talents, Relationships, Mentors, Duels) | 37/37, 4/4, 27/27, 38/38. The Duels suite failed once in the first chained run (an outsider lost health from a duelist's hit, check "a duelist cannot hurt an outsider") and passed 38/38 on a fresh rerun; not explained. |
| CookieSMP plugins (Scoreboard, Holograms, NPC, Portals, Leaderboards) | 35/35 in one run, 6/6 after a server restart (holograms, NPC, portal and kill counts survive). New suite `s15.js`. |
| NexusHub | 22/22 (menu, guides, `/guide`, click on the menu NPC with the real NexusNPC). |
| 40-player load, everything loaded | 8 of 9 checks. 40 of 40 joined and stayed, 9,198 actions, 531 shop purchases, 506 payments, TPS 19.4 or better, no database or network call on the main thread, no warnings from Nexus. **Failed:** "every menu opened": 3 menu opens timed out (homes, auction, shop, one each) out of about 9,000. The mean tick was about 25 ms (16 ms in the Stage 11 run with 70 modules and Paper build 271), the worst tick in the 60-second window 1.6 s during the join wave. The cause of the three timeouts was not investigated. |
| Two servers on one database | 11/11. |
| kill -9 recovery | Not rerun for this candidate; last run at the stage of each plugin. |

Found and fixed by this round of live runs: a left click on an NPC did nothing on a real server (NexusNPC, see the changelog). Everything else in the table passed as listed. The result files are in `testing/ingame/results-rc-*.json`, scripts in `testing/rc/`, run output in `testing/rc-logs/`.

## What was not tested

- A real Java client. All live runs use Mineflayer protocol bots.
- Any Bedrock client, real or scripted, against this candidate. Geyser and Floodgate were not loaded.
- The live suites of Stages 1 to 9 against this build (only unit tests cover those modules here, plus the load run, which exercises menus, shop, payments, homes, warps, quests, kits, auction, friends, bank, mail and chat commands).
- Visual checks of the new menus and holograms (no real client), NPC skins (no Mojang access), real Citizens and DecentHolograms, TAB next to NexusScoreboard, portals to NexusSpawn spawns and other worlds (only a position destination was run), and the Hub menu on Bedrock.
- Third-party plugins (Vault, EssentialsX, LuckPerms, PlaceholderAPI, WorldGuard, GriefPrevention, MythicMobs and others) against this build.
- MySQL 8 (MariaDB only), more than two servers, a network partition, clock skew, a lease expiring in the middle of a recovery.
- Real vote sites and NuVotifier, Discord, and update checks against Modrinth and GitHub (the test network blocks them).
- The GitHub Actions workflow: it was never run on GitHub.
- Long-running behaviour (hours), and 40 players on more than one server at once.
- Commands issued faster than the NexusAntiExploit limit (12 commands in 5 seconds, then a kick) were not exercised against real players; scripted multi-server runs raise the limit.

## Behaviour worth knowing

- With NexusOrigins' forced selection on (default), a player without an origin gets the selection menu again 20 ticks after closing it, so other menus cannot stay open. This is intended, but it breaks scripted clients. Turn `selection.force` off to let players play without an origin.
- The first Stage 11 load run exposed an inefficiency: the origin menu rebuilt its item list several times per frame. Fixed in NexusMenus (see the changelog).
