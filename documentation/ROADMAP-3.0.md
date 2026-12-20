# Nexus 3.0 roadmap, audit and decision log

Kept in the repository so it changes together with the code. Last updated with the GUI Studio pull request.

## 1. Where the code stands

Counted from the tree this work started from (the control panels branch, which stacks on the 2.0.0 release candidate):

| | |
|---|---|
| Maven modules | 77 (all listed in the root pom) |
| Main Java files / lines | 1,241 / about 165,000 |
| Test methods | 1,688 (`@Test`), every module has at least one |
| Modules with a `menus.yml` | 75 of 77 (not NexusCore, NexusDiscord) |
| Menu definitions (sections with a layout) | about 264 |
| Places that build a menu from YAML (`MenuTemplate.from`) | 229 |
| Permission nodes declared in plugin.yml files | 594 |
| GitHub Actions workflows | `ci.yml` (build, all tests, MariaDB job), `release.yml` |
| Open pull requests | #1 hardening, #2 CookieSMP, #3 Hub, #4 stages 5-11, #5 RC2, #7 flake fixes, #8 control panels |

This audit was done by counting and reading the code that matters for the Studio work (NexusMenus, MenuTemplate, the
config service, call sites) and by running scans over the whole tree. It did not read all 165,000 lines. Items below
are marked **verified** (checked in code or by a scan, result stated) or **to check** (suspicion that needs a closer look).

## 2. Findings

### GUI and configuration

1. **No menu registry, no separation of defaults and owner changes (verified).** Each plugin keeps its menus in its
   own `plugins/<Plugin>/menus.yml`. A server owner edits that file in place; the framework merges only new default
   keys. There was no way to list menus or to change one without editing YAML. Addressed by GUI Studio (this PR).
2. **No shipped translations (verified).** The code supports `lang/messages_<code>.yml` per plugin (`LanguageSettings`,
   `MessageBundle`), but no plugin ships one. Menu texts still live in `menus.yml` in 150 `title:` entries and in item
   names; 25 plugins have moved texts to `messages.yml` with `tools/extract-menu-texts.py`, the rest have not.
3. **Configuration versioning is rare (verified).** Only 1 of 77 default `config.yml` files carries a `config-version`.
   The migration mechanism exists (`ConfigFile`, `ConfigMigration`) but most modules do not use it, so a renamed
   option cannot be migrated cleanly.
4. **Plain `.` in YAML item keys (verified, fixed in new code).** `ConfigurationSection.contains(".")` does not behave
   like a key lookup. The new code uses `getKeys(false)`. Existing code follows the "never use `.` as an item key" rule.

### Reliability and performance

5. **Small synchronous file writes in commands (verified, example).** `DuelCommands` saves `arenas.yml` on the main
   thread inside `/duel arena ...`. Low impact (tiny file, rare command) but it breaks the rule that I/O leaves the main
   thread. A scan for the same pattern in other command classes is still to do.
6. **SQL built by concatenation (verified for the matches read).** Statements in `EventStore`, `InstanceStore` and
   `DungeonStore` concatenate only the prefixed table name; values go through `?`. All concatenation sites still
   need the same check (the scan matched more files than were read).
7. **Database calls from menu, command and listener classes (verified by scan: none found).** The scan looked for
   direct `db.query/update` in `menu/`, `command/` and listener classes. It cannot see indirect calls.
8. **`Thread.sleep` (verified).** Five uses: Discord webhook back-off, database retry, the money journal's crash-test
   delays (off by default), and the network poller thread. None runs on the main thread.
9. **Reliability work sits in unmerged pull requests (verified).** The journal leases, trade escrow and claim
   transactions from PR #1 are part of the chain #4, #5, #8, but none of it is on `main` yet.

### Test coverage

10. **Thin coverage relative to size (verified).** Fewest tests per code size: NexusWorld (5 tests, 3,281 lines),
    NexusSpawn (8, 1,340), NexusEvents (8, 932), NexusExploration (9, 2,090), NexusCrates (11, 3,303),
    NexusReputation (8, 570), NexusStructures (17, 3,405), NexusClaims (32, 6,062).
11. **Menu rendering had no test against a real plugin's menu definition until now.** The new workflow tests load
    NexusMenus and check customisation of its own admin menu.

### Build and process

12. **Full build needs Java 25 and downloads from Maven Central.** Repeated runs from one network hit HTTP 429 from
    `repo1.maven.org`; offline mode cannot fetch the surefire provider. CI is unaffected.
13. **Seven open pull requests stack on each other (#4, #5, #7, #8 chain).** Anything new has to name its base.

### Not yet audited

Per-module command and permission consistency, duplicate implementations across modules, the integration code
(Vault, PlaceholderAPI, LuckPerms, DiscordSRV, Floodgate), Bedrock behaviour of menus beyond the earlier live runs, and
per-module documentation accuracy. These are the audit tasks for phase 2 and 5.

## 3. Roadmap

Your ten phases, with where each stands. Each PR is small and independently reviewable.

| Phase | Content | Status |
|---|---|---|
| 1 Audit | Inventory, findings, roadmap | Done for GUI and configuration; the "not yet audited" list stays open |
| 2 Core reliability | Registry of editable properties in NexusCore, config-version everywhere, I/O off the main thread | Next after Studio |
| 3 GUI Studio | See below | In progress |
| 4 Text and configuration editor | Central search over messages and menu texts, language packs, safe config editor | Not started |
| 5 Improve existing plugins | One module at a time, using the audit list | Not started |
| 6 to 8 | Gameplay, economy and social, networking | Most modules exist from 2.0; expansions follow the audit |
| 9 NexusPanel | Web panel on top of Studio and the editors | Not started |
| 10 Release | Security and performance pass | Not started |

### GUI Studio breakdown

| Step | Content | Status |
|---|---|---|
| S1 | Overlay model, store with backups and validation, registry, `/nexus gui`, slot editor, undo and redo, tests | This PR |
| S2 | Import and export of a menu customisation as one file; backups list in the editor | Done  |
| S3 | Conditional visibility (permission, placeholder), sound per button | Done (plugin-state conditions not included) |
| S4 | Reusable components and templates (a saved header row, a footer) | Planned |
| S5 | Pagination and content-area settings for menus that opt in | Planned |
| S6 | Public API for plugins to declare editable properties (labels, allowed values, reload hook) | Planned |
| S7 | Animations (frame lists), live preview for players | Planned |
| S8 | Per-language titles and texts, handed over to the text editor of phase 4 | Planned |
| S9 | Web version of the editor in NexusPanel, using the same files | Planned |

## 4. Decision log

| # | Decision | Reason |
|---|---|---|
| D1 | New work is based on the control panels branch (PR #8), the tip of the open chain. The PR targets that branch, not `main`. | It contains stages 5-11, RC2 and the control panels, so nothing is overwritten. When #8 merges, retarget. |
| D2 | Customisations are an overlay in separate files, not edits to `menus.yml`. | The plugin's file stays the default. An update cannot overwrite an owner's change and a reset is deleting one file. |
| D3 | The overlay is keyed by slot number, not by layout character. | A character can fill many slots; owners think in slots. The editor replaces one slot without changing the others. |
| D4 | Slots the plugin fills itself are not editable, and a row count that cuts them off is refused. | Replacing them would break the plugin's list or paging. |
| D5 | Menus are discovered from `menus.yml` sections with a layout; no registration call is needed. | 229 call sites exist; discovery gives every plugin the editor at once. |
| D6 | `/nexus gui` is no longer an alias of `/nexus menu`. | The name now belongs to Studio. `/nexus menu` and `/nexus panel` still open the admin panel. |
| D7 | Saves apply the next time a menu is opened, not to menus that are open. | Menus fix their title and layout when built. |
| D8 | Customised titles are literal MiniMessage text and win over translations until S8. | A per-language title needs the text editor. |

## 5. Open issues

- Studio edits one button at a time through chat prompts. Drag and drop is not possible with the inventory API on
  Bedrock (single tap only), so the editor uses select-and-place; a "move" action is still to add.
- The editor shows `<placeholder>` text of buttons as written; it does not substitute live values.
- Bedrock: the editor menus use only left clicks, but they have not been tried through Geyser. The scripted Bedrock
  client from phase 6 could run them; not done in this PR.
- No live-server run of Studio yet (the tests use MockBukkit).
- The 2.0 release candidate still awaits review; Studio does not change that.
