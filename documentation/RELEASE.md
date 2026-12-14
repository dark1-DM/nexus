# Nexus 2.0.0 release candidate: status

Built from one source tree on 2026-12-14. The JARs are still named `2.0.0-SNAPSHOT`; no version string was changed for the candidate. Nothing has been deployed anywhere.

## What is in it

70 modules: NexusCore, NexusMenus and 68 plugins (see the table in the README). The hardening branch (journal leases, trade escrow, claim transactions, bank limit, network authentication, CI) is merged. The five CookieSMP plugins (NexusNPC, Holograms, Portals, Leaderboards, Scoreboard) and NexusHub are in separate pull requests and are **not** part of this candidate.

## Upgrade notes

- NexusNetwork refuses to start without `security.secret` (32 or more characters, the same on every server). With a shared MySQL or MariaDB database signing is always on. Set the secret before the first start of the new JARs.
- NexusTrade needs Core API 10. Take all JARs from the same candidate folder; mixing JARs from earlier stages (API 8 or 9) is not supported.
- New tables and columns (`trade_escrow`, `claim_transactions`, `bank_accounts.reserved`, journal lease columns) are created by migrations on first start. There is no automatic downgrade; back up the database first.
- NexusBank, NexusContracts, NexusTowns and NexusDuels clean their system account once at the first start and store that in `once_guard` (scope = plugin, key `escrow-provisioned`, `vault-provisioned` or `treasury-provisioned`). Do not delete those rows on a running network.

## Compatibility actually used in the test runs

| | |
|---|---|
| Paper | 26.3 build 271 |
| Java | 25 |
| Database | MariaDB 10.11 (MySQL 8 was not run) |
| Other plugins loaded | only the NexusVia forks, so that the test clients can join |

Vault, EssentialsX, LuckPerms, PlaceholderAPI, WorldGuard, GriefPrevention, Geyser and Floodgate were **not** loaded in the Stage 11 runs. Earlier stages tested several of them against earlier builds; see the stage folders.

## Test status of this candidate

| Level | Result |
|---|---|
| Build, unit and MockBukkit tests | 70 modules, 1577 tests in the full build, 0 failed, 13 skipped (MySQL-only tests and one preview test), plus 2 new tests for `SystemAccounts`. One test (`NexusTownsTest.theTreasuryMenuDepositsAndOnlyTheMayorWithdraws`) failed once and passed on the rerun. |
| All 70 modules on one real Paper server | Boots in about 13 s, no errors from Nexus. |
| Live regression of the Stage 10 suites on that server | Graves, Votes, Talents 37/37; Talents respec 4/4; Relationships, Mentors 27/27; Duels with wagers and kill -9 38/38. |
| 40-player load, everything loaded | 40 of 40 joined and stayed, about 9,500 actions, 549 shop purchases, 505 payments. TPS 20 throughout, mean tick about 16 ms (worst 5 s average 27 ms), 601 main-thread samples with no database or network call, Nexus code in 2 of them, no warnings from Nexus. |
| Two servers on one database | 11/11: registry, player lookup, broadcast, maintenance, 60 simultaneous payments across both servers with no money created or lost, guild created on one server visible on the other. |
| kill -9 recovery | Covered inside the Graves and Duels suites (a grave and a wager survive a hard kill). Other plugins' crash recovery was last run at their own stage, not again here. |

The result files and logs are in the release folder under `testing/`.

## What was not tested

- A real Java client. All live runs use Mineflayer protocol bots.
- Any Bedrock client, real or scripted, against this candidate. Geyser and Floodgate were not loaded.
- The live suites of Stages 1 to 9 against this build (only unit tests cover those modules here, plus the load run, which exercises menus, shop, payments, homes, warps, quests, kits, auction, friends, bank, mail and chat commands).
- Third-party plugins (Vault, EssentialsX, LuckPerms, PlaceholderAPI, WorldGuard, GriefPrevention, MythicMobs and others) against this build.
- MySQL 8 (MariaDB only), more than two servers, a network partition, clock skew, a lease expiring in the middle of a recovery.
- Real vote sites and NuVotifier, Discord, and update checks against Modrinth and GitHub (the test network blocks them).
- The GitHub Actions workflow: it was never run on GitHub.
- Long-running behaviour (hours), and 40 players on more than one server at once.
- Commands issued faster than the NexusAntiExploit limit (12 commands in 5 seconds, then a kick) were not exercised against real players; scripted multi-server runs raise the limit.

## Behaviour worth knowing

- With NexusOrigins' forced selection on (default), a player without an origin gets the selection menu again 20 ticks after closing it, so other menus cannot stay open. This is intended, but it breaks scripted clients. Turn `selection.force` off to let players play without an origin.
- The first Stage 11 load run exposed an inefficiency: the origin menu rebuilt its item list several times per frame. Fixed in NexusMenus (see the changelog).
