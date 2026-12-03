# Integrations

NexusCore detects 31 plugins at startup and records each one's version and state. Nothing is required: every Nexus
plugin works with none of them installed. `/nexus integrations` shows what was found; `/nexus integrations all` also
lists the ones that are missing.

## States

| State | Meaning |
|---|---|
| ACTIVE | Installed, enabled and new enough; Nexus uses it. |
| DISABLED | Installed, but turned off with `false` in `integrations.yml`. |
| OUTDATED | Installed, but older than the minimum version; Nexus leaves it alone and logs a warning. |
| MISSING | Not installed. With `true` instead of `auto`, a warning is logged at startup. |

## Settings

`plugins/NexusCore/integrations.yml`:

```yaml
integrations:
  Vault: auto            # auto = use when installed (default)
  LuckPerms: true        # true = same, but warn when missing
  DiscordSRV: false      # false = never use, even when installed
  WorldGuard:            # section form to change the minimum version
    mode: auto
    min-version: "7.0.9"
```

Changes apply on `/nexus reload`.

## What each integration does today

Every row is implemented. The last column says how it was checked: **live** means a real copy of that plugin ran on
the Paper 26.3 test server with all 21 Nexus plugins and a test bot used the feature; **API** means it is written to
and unit-tested against the plugin's documented API, but that plugin could not be downloaded here.

| Integration | Plugin names matched | Min. version | What Nexus does with it | Checked |
|---|---|---|---|---|
| Vault | Vault, VaultUnlocked | 1.7 | economy provider bridge (NexusEconomy registers with it) | live (Vault 1.7.3, VaultUnlocked 2.20.3) |
| PlaceholderAPI | PlaceholderAPI | 2.11 | %nexus_...% placeholders, placeholders in messages | live (2.12.3) |
| LuckPerms | LuckPerms | 5.4 | permission meta (limits), primary group | live (5.5.71) |
| floodgate | floodgate | 2.2 | Bedrock player detection and native forms | live (2.2.5 b141, Bedrock client) |
| Geyser-Spigot | Geyser-Spigot | 2.0 | Bedrock players join and use every menu | live (2.12.1, Bedrock client) |
| EssentialsX | Essentials | – | command conflicts handled; homes, warps, spawns, kits and balances import | live (2.22.0) |
| TAB | TAB | – | shows Nexus placeholders through PlaceholderAPI | live (6.2.1) |
| CoreProtect | CoreProtect | – | logs players' block changes itself; Nexus changes no blocks, so no hook is needed | CoreProtect CE 24.1 refuses to start on 26.3 |
| spark | spark | – | detected; no hook needed (Paper bundles it) | live |
| DiscordSRV | DiscordSRV | – | NexusDiscord sends through its bot, answers Discord commands, reads account links | live (1.30.5, no real Discord) |
| AuraSkills | AuraSkills | – | skills hand over to AuraSkills while it runs (NexusSkills) | live (2.4.0) |
| MythicMobs | MythicMobs | – | mob ids in quest KILL objectives, items (mythicmobs:Name) and MYTHIC_SKILL abilities | live (5.14.0, quest kill) |
| MythicLib | MythicLib | – | detected; needed by MMOItems | API |
| MMOItems | MMOItems | – | items by id (mmoitems:TYPE:ID) in rewards, recipes and /nitems give | API |
| Skript | Skript | – | scripts can run Nexus commands and read %nexus_...% placeholders | live (2.17.2) |
| GriefPrevention | GriefPrevention | – | claims never overlap GriefPrevention claims; /claim import griefprevention | live (16.18.8) |
| WorldGuard | WorldGuard | 7.0 | claims never overlap regions; pvp-deny regions are combat safe zones | live (7.0.21) |
| WorldEdit | WorldEdit, FastAsyncWorldEdit | – | `/claim selection` claims the chunks of a WorldEdit selection | live (WorldEdit 7.4.6) |
| Chunky | Chunky | – | detected; no hook needed | live (1.5.66) |
| JobsReborn | Jobs | – | jobs hand over to Jobs Reborn while it runs; /jobs import jobsreborn | API (import unit-tested) |
| Shopkeepers | Shopkeepers | – | detected; no overlap with NexusShop | not downloadable here |
| AuctionHouse | AuctionHouse | – | detected; command conflicts handled | not downloadable here |
| ExcellentCrates | ExcellentCrates | – | runs next to NexusCrates: separate keys, `/ncrate` when it owns `/crate` | live (7.2.0) |
| ItemsAdder | ItemsAdder | – | items by id (itemsadder:ns:id) in rewards, recipes and /nitems give | API (3.6.1) |
| ModelEngine | ModelEngine | – | detected; models come from resource packs (item-model / custom-model-data) | not downloadable here |
| DeluxeMenus | DeluxeMenus | – | its menus can open Nexus menus and run Nexus commands | live (1.14.1) |
| Citizens | Citizens | – | quest NPCs: hand out and turn in quests, NPC objectives | API |
| DecentHolograms | DecentHolograms | – | crate holograms are DecentHolograms holograms (`holograms.provider`) | live (2.10.2) |
| Quests | Quests | – | detected; command conflicts handled | not downloadable here |
| Multiverse-Core | Multiverse-Core | – | its worlds load before Nexus, so warps, homes and spawns in them work after restarts | live (5.8.2) |
| BlueMap | BlueMap | – | web map markers for warps, spawns and claims | live (5.29) |

"Not downloadable here" plugins are not on Modrinth and their own download sites are outside this build
environment's network; Nexus only reads their names (and handles command clashes), so nothing of theirs is called.

### Working now in detail

- **Vault / VaultUnlocked** – every money price, sale, fee and prize goes through the server's Vault economy
  (EssentialsX, CMI… or NexusEconomy). Failed transfers are refunded. NexusEconomy registers with Vault when no other
  economy exists or when `provider: nexus` is set; see NexusEconomy.md. VaultUnlocked was tested through its
  Vault-compatible API (2.20.3). Without Vault, NexusEconomy serves the Nexus plugins directly.
- **PlaceholderAPI** – `%nexus_<plugin>_<value>%` placeholders for every Nexus plugin, and PAPI placeholders inside any
  Nexus message. TAB, scoreboards and other PAPI users show them.
- **LuckPerms** – numeric limits (homes, claims, auction listings) also read LuckPerms meta, e.g. `nexushomes-limit`.
- **Floodgate / Geyser** – Bedrock players are detected (shown in `/nexus player`); menus work for them as chest menus,
  or as native forms with NexusMenus `bedrock.forms: true`. Tested with a scripted Bedrock client; see
  [Bedrock players](#bedrock-players) below.
- **EssentialsX** – Nexus takes over `/kit`, `/home`, `/warp`, `/sell`, `/balance`, `/pay`, `/eco`, `/spawn` and
  similar names (see NexusCore `command-conflicts`); EssentialsX's economy keeps working through Vault until you
  switch to NexusEconomy. Import its data with `/homes import essentials`, `/warps import essentials`,
  `/spawns import essentials` (EssentialsSpawn), `/kit import essentials` and `/eco import essentials`. The imports
  only read Essentials' files; the Essentials plugin doesn't have to be running.
- **Command conflicts in general** – any plugin that registers the same command name as Nexus (AuctionHouse, Quests…)
  is handled the same way: Nexus takes the plain name, theirs stays under `/<plugin>:<command>`, or you leave the name
  to them with `leave-to-others`.

### Phase 4 integrations in detail

- **AuraSkills** – while AuraSkills runs (`auraskills.mode: auto`), NexusSkills pays no XP, rewards or bonuses and
  shows AuraSkills levels in its menus and placeholders; AuraSkills keeps `/skills`, NexusSkills is `/nskills`. Read
  through AuraSkills' public API by reflection. Tested live with AuraSkills 2.4.0 in Phase 6 (that test found and
  fixed NexusSkills taking `/skills` from AuraSkills).
- **Jobs Reborn** – while it runs (`jobsreborn.mode: auto`), NexusJobs pauses so nothing pays twice; Jobs Reborn keeps
  `/jobs`, NexusJobs is `/njobs`. `/njobs import jobsreborn [confirm]` reads Jobs Reborn's SQLite file or MySQL tables
  directly (no API needed), never overwriting NexusJobs levels. The import is unit-tested against a database in
  Jobs Reborn's layout.
- **Citizens** – quest NPCs: right-click opens the NPC's quests, quests are accepted and handed in there, `NPC`
  objectives count. The NPC id comes from `CitizensAPI.getNPCRegistry().getNPC(entity).getId()` by reflection;
  unit-tested with a stand-in of that API. Not tested live (download blocked here).
- **MythicMobs** – `KILL` objectives with `mythicmobs:<MobType>` (from `MythicBukkit.inst().getMobManager()
  .getActiveMob(uuid)`), items `mythicmobs:<ItemName>` (`getItemManager().getItemStack`), and `MYTHIC_SKILL`
  abilities (`getAPIHelper().castSkill`). Tested live in Phase 6 with MythicMobs 5.14.0: killing a MythicMobs mob
  completes a `mythicmobs:` KILL objective.
- **ItemsAdder** – items `itemsadder:<namespace>:<id>` everywhere (rewards, kits, crates, recipes, quest `COLLECT`,
  `/nitems give`) through `CustomStack.getInstance` / `byItemStack`. Checked against ItemsAdder API 3.6.1.
- **MMOItems** – items `mmoitems:<TYPE>:<ID>` through `MMOItems.plugin.getItem(type, id)` and the type/id NBT
  getters. Written to the documented API; not tested (repository blocked).
- **ModelEngine** – ModelEngine animates entity models and has no item API. Custom item models from its (or any)
  resource pack are used through `item-model` or `custom-model-data` in `items.yml`.
- **WorldGuard** – besides NexusClaims' overlap check, NexusCombat treats regions whose `pvp` flag is deny (and the
  region ids you list) as safe zones. Method names checked against WorldGuard 7.0.21 / WorldEdit 7.4.6 and tested
  live.

### Phase 5 integrations in detail

- **DiscordSRV** (NexusDiscord): compiled and tested against DiscordSRV 1.30.5. Messages to channels with a
  `discordsrv` target go through DiscordSRV's bot (they wait while it connects); joins, leaves and chat are left to
  DiscordSRV by default so nothing is posted twice. Discord commands use DiscordSRV's message events, and `!me` /
  `/ndiscord link` use its account links. Without DiscordSRV, NexusDiscord uses webhooks only.
- **Discord webhooks** (NexusDiscord): no plugin needed. Tested against a local stand-in for Discord's API, not a
  real Discord server.
- **Vanish plugins** (EssentialsX, SuperVanish, PremiumVanish...): players with the standard `vanished` metadata are
  left out of Discord joins/leaves, player lists and the status message, and their cosmetics are hidden.

### Phase 6 integrations in detail

All tested live by `testing/ingame/a9.js` (30 checks) with the real plugins on Paper 26.3.

- **WorldEdit / FastAsyncWorldEdit** (NexusClaims): `/claim selection` previews how many chunks your selection covers
  (new, already yours) and the cost; `/claim selection confirm` claims them all as one claim or nothing at all
  (claim limits, chunk limits, other claims, the buffer, GriefPrevention/WorldGuard overlap and money are checked for
  every chunk first; money is taken once and refunded if anything fails partway). The most chunks at once is
  `worldedit.max-chunks` (64). Read through WorldEdit's API by reflection, so NexusClaims runs without it.
- **DecentHolograms** (NexusCrates): with `holograms.provider: auto` (default) or `decentholograms`, crate holograms
  are DecentHolograms holograms (`nexuscrates_<world>_<x>_<y>_<z>`, never saved to its files, removed on reload and
  shutdown); without it, Nexus uses its own text displays. `decentholograms-extra-height` lifts them to match.
- **BlueMap** (NexusCore `maps()` + Warps, Spawn, Claims): marker sets "Warps", "Spawns" and "Claims" on every map.
  Claims are drawn as merged rectangles with the owner's name; markers follow changes every
  `maps.refresh-seconds` (30). Each plugin has a `bluemap` section to turn its markers off or change their look.
  Other plugins can add their own through `NexusAPI.maps()` (API 5).
- **Multiverse-Core**: NexusCore loads after Multiverse (soft dependency), so warps, homes and spawns in Multiverse
  worlds resolve after a restart. Checked by restarting the server and using a warp in a Multiverse world.
- **ExcellentCrates**: both run side by side with their own keys and blocks. When ExcellentCrates owns `/crate`,
  NexusCrates is `/ncrate` (the command-conflict rules).
- **AuraSkills, MythicMobs, Skript, DeluxeMenus, TAB**: see above; all checked live.
- **CoreProtect**: CoreProtect CE 24.1 (the newest on Modrinth) refuses to start on Minecraft 26.3 ("not supported").
  Nexus never places or breaks blocks for players, so CoreProtect's own logging covers everything and no hook is needed.

### Bedrock players

Tested with a scripted Bedrock client through Geyser 2.12.1 and Floodgate 2.2.5 (`testing/bedrock/b1.js`, 58 checks):

- Every player menu (warps, homes, spawns, shop, auction, kits, rewards, quests, claims, combat, cosmetics, crates,
  economy, skills, origins, jobs) opens as a Bedrock chest, and everything works with taps only: buying and selling,
  teleporting home, claiming kits, rewards and chunks, toggles, back and close. Menus never need right-click or
  shift-click on Bedrock (those are extra shortcuts for Java players).
- Chat prompts (naming a home or warp, prices) work from Bedrock chat.
- With `bedrock.forms: true` in NexusMenus, the same menus are native Bedrock forms: buttons, yes/no dialogs for
  confirmations and a text field instead of a chat prompt.
- Floodgate's name prefix (default `.`, so `.Steve`) works in every Nexus command.
- Geyser shows a 4- or 5-row chest as a 6-row Bedrock chest with "Unusable inventory space" in the extra slots. That
  is how Geyser draws them, not a Nexus item.

Two bugs were found and fixed by this test (see CHANGELOG). Geyser needs `client.discovery.minecraft-services.net`
and `authorization.franchise.minecraft-services.net` to be reachable from the server for Bedrock logins.
