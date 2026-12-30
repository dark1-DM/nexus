# Nexus permissions

Nodes checked through NexusCore (all `/nexus` nodes and the sub-command and menu-button nodes of every Nexus plugin) can be renamed in `plugins/NexusCore/config.yml` under `permission-overrides`:

```yaml
permission-overrides:
  nexus.command.info: "myserver.staff.info"
```

## NexusCore

| Permission | Default | Description |
|---|---|---|
| `nexus.admin` | op | All NexusCore permissions below. |
| `nexus.command.help` | everyone | `/nexus help`. |
| `nexus.command.menu` | op | `/nexus` / `/nexus menu` – the admin panel GUI. |
| `nexus.command.info` | op | `/nexus info` – version, storage, economy and integration status. |
| `nexus.command.reload` | op | `/nexus reload [module\|all]`, and the reload buttons in the admin panel. |
| `nexus.command.modules` | op | `/nexus modules` (GUI for players, list for console; `/nexus modules list` for chat). |
| `nexus.command.player` | op | `/nexus player <name>` – stored profile and playtime. |
| `nexus.command.debug` | op | `/nexus debug [plugin] [on\|off]` and the debug button in the admin panel. |
| `nexus.command.integrations` | op | `/nexus integrations [all]` – detected plugins, versions and states. |
| `nexus.command.log` | op | `/nexus log [player] [count]` – recent admin actions. |
| `nexus.command.health` | op | `/nexus health` – speed, memory, worlds, database and config problems. |
| `nexus.teleport.bypass-delay` | false | Skip the warm-up on every Nexus teleport (homes, warps, spawn). The node itself is set by `teleport.bypass-delay-permission`. |

## NexusMenus

| Permission | Default | Description |
|---|---|---|
| `nexus.menus.bedrock-chest` | false | Bedrock players with it always get chest menus instead of forms. |

The admin panel itself uses `nexus.command.menu` (and the matching `nexus.command.*` node per button).

## NexusHub

| Permission | Default | Description |
|---|---|---|
| `nexushub.player` | everyone | Parent of `nexushub.use` and `nexushub.guide`. |
| `nexushub.use` | everyone | `/menu`, the main menu. |
| `nexushub.guide` | everyone | `/guide` and the guide pages. |
| `nexushub.admin` | op | Parent of the admin nodes below. |
| `nexushub.admin.reload` | op | `/menu reload`. |
| `nexushub.admin.npc` | op | `/menu npc`. |

A plugin appears in the menu only for players who have that plugin's own permission (from `catalog.yml`).

## NexusEssentials

| Permission | Default | Description |
|---|---|---|
| `nexusessentials.player` | everyone | Parent of all player nodes below. |
| `nexusessentials.command.tpa` | everyone | `/tpa`. |
| `nexusessentials.command.tpahere` | everyone | `/tpahere`. |
| `nexusessentials.command.tpaccept` | everyone | `/tpaccept`. |
| `nexusessentials.command.tpdeny` | everyone | `/tpdeny`. |
| `nexusessentials.command.tptoggle` | everyone | `/tptoggle`. |
| `nexusessentials.command.rtp` | everyone | `/rtp`. |
| `nexusessentials.command.back` | everyone | `/back`. |
| `nexusessentials.command.rules` | everyone | `/rules`. |
| `nexusessentials.command.afk` | everyone | `/afk`. |
| `nexusessentials.command.seen` | everyone | `/seen`. |
| `nexusessentials.command.enderchest` | everyone | `/enderchest`. |
| `nexusessentials.command.trash` | everyone | `/trash`. |
| `nexusessentials.command.craft` | everyone | `/craft`. |
| `nexusessentials.command.hat` | everyone | `/hat`. |
| `nexusessentials.back.death` | everyone | `/back` also returns to where you died. |
| `nexusessentials.command.clearitems` | op | `/clearitems`. |
| `nexusessentials.bypass.cooldown` | op | No cooldown on `/tpa` and `/rtp`. |
| `nexusessentials.admin` | op | Everything above. |

## NexusHomes

| Permission | Default | Description |
|---|---|---|
| `nexushomes.player` | everyone | Parent of all player nodes below. |
| `nexushomes.use` | everyone | `/homes`, `/home`, the homes menu. |
| `nexushomes.command.set` | everyone | Set and move your homes (`/sethome`, menu button). |
| `nexushomes.command.delete` | everyone | Delete your homes. |
| `nexushomes.command.rename` | everyone | Rename your homes. |
| `nexushomes.command.tp` | everyone | Teleport to your homes. |
| `nexushomes.command.icon` | everyone | Change home icons. |
| `nexushomes.command.list` | everyone | `/homes list`. |
| `nexushomes.command.buy` | everyone | `/homes buy`: buy another home slot. |
| `nexushomes.limit.<n>` / `nexushomes.limit.unlimited` | – | Home limit (meta: `nexushomes-limit`). |
| `nexushomes.admin` | op | Every admin node below. |
| `nexushomes.admin.others` | op | View/list/teleport to other players' homes. |
| `nexushomes.admin.manage` | op | Edit and delete other players' homes. |
| `nexushomes.admin.reload` | op | `/homes reload`. |
| `nexushomes.admin.import` | op | `/homes import essentials`. |
| `nexushomes.bypass.cooldown` / `.delay` / `.disabled-worlds` | op | Skip cooldown, warm-up, disabled worlds. |
| `nexushomes.bypass.cost` | op | No teleport fee for `/home`. |
| `nexushomes.bypass.world-limits` | op | Ignore per-world home limits (`homes.world-limits`). |
| `nexushomes.bypass.blocked-worlds` | op | Use `/home` in `teleport.blocked-from-worlds`. |

## NexusEconomy

| Permission | Default | Description |
|---|---|---|
| `nexuseconomy.player` | everyone | `balance`, `pay`, `baltop`, `menu`, `history`. |
| `nexuseconomy.balance.others` | op | `/balance <player>`. |
| `nexuseconomy.history.others` | op | Other players' history. |
| `nexuseconomy.bypass.pay-cooldown` / `.pay-tax` | op | Pay without the cooldown / tax. |
| `nexuseconomy.admin` | op | Every admin node below. |
| `nexuseconomy.admin.give` / `.take` / `.set` | op | Change balances (`/eco give|take|set|reset`, account menu). |
| `nexuseconomy.admin.import` | op | `/eco import essentials|vault`. |
| `nexuseconomy.admin.alerts` | op | Receive large-transaction alerts. |
| `nexuseconomy.admin.reload` | op | `/eco reload`, `/eco status`. |

## NexusWarps

| Permission | Default | Description |
|---|---|---|
| `nexuswarps.player` | everyone | Parent of `use`, `command.create`, `command.edit`, `command.delete`. |
| `nexuswarps.use` | everyone | `/warps`, `/warp`, the warps menu, warps you can see. |
| `nexuswarps.command.create` | everyone | Create player warps. |
| `nexuswarps.command.buy` | everyone | `/warps buy`: buy another warp slot. |
| `nexuswarps.command.edit` | everyone | Edit your own warps. |
| `nexuswarps.command.delete` | everyone | Delete your own warps. |
| `nexuswarps.limit.<n>` / `nexuswarps.limit.unlimited` | – | Player warp limit (meta: `nexuswarps-limit`). |
| `nexuswarps.warp.<name>` | – | Use a restricted server warp (with `per-warp-permissions`). `nexuswarps.warp.*` is op. |
| `nexuswarps.admin` | op | Every admin node below. |
| `nexuswarps.admin.server` | op | Manage server warps and their permissions. |
| `nexuswarps.admin.others` | op | See private player warps. |
| `nexuswarps.admin.manage` | op | Edit and delete any player warp. |
| `nexuswarps.admin.reload` | op | `/warps reload`. |
| `nexuswarps.admin.import` | op | `/warps import essentials`. |
| `nexuswarps.bypass.cooldown` / `.delay` | op | Skip cooldown, warm-up. |
| `nexuswarps.bypass.cost` | op | Free player-warp creation and free visits to priced warps. |
| `nexuswarps.bypass.disabled-worlds` | op | Create player warps in disabled worlds; warp out of `teleport.blocked-from-worlds`. |
| category `permission:` (config.yml) | – | See and use the warps of a category that sets one. |

## NexusShop

| Permission | Default | Description |
|---|---|---|
| `nexusshop.player` | everyone | Parent of `use`, `buy`, `sell`, `worth`. |
| `nexusshop.use` | everyone | `/shop` and the shop menus. |
| `nexusshop.buy` | everyone | Buy items. |
| `nexusshop.sell` | everyone | `/sell`, sell buttons, sell all. |
| `nexusshop.worth` | everyone | `/worth`. |
| `nexusshop.admin` | op | `admin.reload` (`/shop reload`), `admin.list` (`/shop list`), `admin.edit` (`/shop editor`, the edit commands, stock settings and `/shop restock`) and `admin.log`. |
| `nexusshop.admin.log` | op | `/shop log [player] [count]`: the purchase and sale log. |
| `permission:` in shop.yml | – | Any node you choose, restricting a category or item. |

## NexusStore

| Permission | Default | Description |
|---|---|---|
| `nexusstore.player` | everyone | Parent of `use`, `buy`, `history`, `coins`. |
| `nexusstore.use` | everyone | `/store` and the store menus. |
| `nexusstore.buy` | everyone | Buy products. |
| `nexusstore.history` | everyone | `/store history`. |
| `nexusstore.coins` | everyone | `/coins`. |
| `nexusstore.admin` | op | `admin.edit`, `admin.reload`, `admin.log`, `admin.coins`. |
| `nexusstore.admin.edit` | op | `/store editor` and the add, remove and set subcommands. |
| `nexusstore.admin.reload` | op | `/store reload`. |
| `nexusstore.admin.log` | op | `/store log`: everyone's purchases. |
| `nexusstore.admin.coins` | op | `/coins give`, `take`, `set` and looking at other players' balances. |
| `nexusstore.bypass.limit` | – | Ignore the per-player purchase limit. |
| `nexusstore.bypass.permission` | – | Buy products and see categories whose permission you do not have. |
| `permission:` in store.yml | – | Any node you choose, restricting a category or a product. |

## NexusAuction

| Permission | Default | Description |
|---|---|---|
| `nexusauction.player` | everyone | Parent of `use`, `buy`, `sell`. |
| `nexusauction.use` | everyone | `/ah`, search, categories, your history, recent sales, collection box. |
| `nexusauction.buy` | everyone | Buy listings. |
| `nexusauction.sell` | everyone | List items. |
| `nexusauction.limit.<n>` / `nexusauction.limit.unlimited` | – | Active listing limit (meta: `nexusauction-limit`). |
| `nexusauction.admin` | op | Every admin node below. |
| `nexusauction.admin.manage` | op | `/ah admin` moderation view, `/ah cancel <id> [reason]` on any listing, `/ah purge <player>`, any player's listings and history. |
| `nexusauction.admin.reload` | op | `/ah reload`. |
| `nexusauction.bypass.fee` / `.blacklist` | op | Skip the listing fee or the item blacklist. |

`permission-overrides` in NexusCore's config can rename the sub-command and menu-button nodes above. The base `use`, `bypass` and `limit` nodes are checked directly and keep their names.

## NexusClaims

| Permission | Default | Description |
|---|---|---|
| `nexusclaims.player` | everyone | Parent of `use` and every `command.*` node below. |
| `nexusclaims.use` | everyone | `/claim`, `/claims` and the claims menu. |
| `nexusclaims.command.claim` | everyone | Claim chunks (`/claim`, `/claim here`, the map). |
| `nexusclaims.command.selection` | everyone | `/claim selection [confirm]`: claim every chunk under your WorldEdit selection. |
| `nexusclaims.command.unclaim` | everyone | Unclaim chunks of your claims. |
| `nexusclaims.command.delete` | everyone | Delete a whole claim of yours. |
| `nexusclaims.command.rename` | everyone | Rename your claims. |
| `nexusclaims.command.trust` | everyone | `/trust`, `/untrust`, the members menu. |
| `nexusclaims.command.flags` | everyone | Change player-editable flags. |
| `nexusclaims.command.info` / `.list` / `.map` / `.show` | everyone | `/claim info`, `list`, `map`, `show`. |
| `nexusclaims.command.buy` | everyone | `/claim buy <chunks>` (only when `claim-blocks.buy-price` is above 0). |
| `nexusclaims.command.transfer` | everyone | `/claim transfer`: give your claims to another online player. |
| `nexusclaims.chunks.<n>` / `nexusclaims.chunks.unlimited` | – | Total chunk limit (meta: `nexusclaims-chunks`). |
| `nexusclaims.claims.<n>` / `nexusclaims.claims.unlimited` | – | Separate claim limit (meta: `nexusclaims-claims`). |
| `nexusclaims.flag.<flag>` | op | Change a flag that isn't in `flags.player-editable`. |
| `nexusclaims.admin` | op | Every admin node below plus unlimited chunks and claims. |
| `nexusclaims.admin.manage` | op | Manage, rename, unclaim and delete any claim; ignore the buffer; change any flag. |
| `nexusclaims.admin.bypass` | op | `/claim bypass` (build and open everything while on). |
| `nexusclaims.admin.server` | op | `/claim admin` server claims. |
| `nexusclaims.admin.others` | op | `/claim list <player>`, `/claim blocks <player>`. |
| `nexusclaims.admin.list` | op | `/claim all [player]`: every claim in a menu. |
| `nexusclaims.admin.teleport` | op | `/claim tp`, teleport from `/claim all` and the claim menu. |
| `nexusclaims.admin.bonus` | op | `/claim bonus <player> add\|take\|set <chunks>`. |
| `nexusclaims.admin.import` | op | `/claim import griefprevention [confirm]`. |
| `nexusclaims.admin.reload` | op | `/claim reload`. |

Being op does not skip claim protection: staff use `/claim bypass`.

## NexusKits

| Permission | Default | Description |
|---|---|---|
| `nexuskits.use` | everyone | `/kit` and the kits menus. |
| `nexuskits.kit.<id>` | op (via `nexuskits.kit.*`) | Claim a kit. Kits can set their own node, or `""` for everyone. |
| `nexuskits.bypass.cooldown` | op | Ignore cooldowns and one-time kits. |
| `nexuskits.bypass.cost` | op | Claim paid kits for free. |
| `nexuskits.bypass.schedule` | op | Claim timed kits outside their available-from/until window. |
| `nexuskits.admin` | op | `admin.give`, `admin.edit` (editor, create/setitems/setcooldown/delete), `admin.reset`, `admin.reload`, `admin.import`. |
| `essentials.kits.<name>` | – | Kits imported from EssentialsX keep their Essentials permission. |

## NexusRewards

| Permission | Default | Description |
|---|---|---|
| `nexusrewards.use` | everyone | `/rewards` and its menus. |
| `nexusrewards.daily` | everyone | Claim daily rewards. |
| `permission:` in rewards.yml | – | Needed for that playtime or rank reward (e.g. `nexusrewards.rank.vip`). |
| `nexusrewards.bypass.ip-limit` | op | Not limited by `anti-exploit.max-daily-claims-per-ip`. |
| `nexusrewards.admin` | op | `admin.others` (`/rewards streak <player>`, `/rewards history <player>`), `admin.reset` (reset, setstreak), `admin.reload`, `bypass.ip-limit`. |

## NexusQuests

| Permission | Default | Description |
|---|---|---|
| `nexusquests.use` | everyone | Use /quests, the quest menus and claim quest rewards. |
| `nexusquests.admin` | op | All NexusQuests admin permissions. |
| `nexusquests.admin.complete` | op | Complete a quest for a player (/quests complete). |
| `nexusquests.admin.reroll` | op | Give a player new daily and weekly quests (/quests reroll). |
| `nexusquests.admin.reset` | op | Reset a player's quest progress (/quests reset). |
| `nexusquests.admin.xp` | op | Give quest XP (/quests xp). |
| `nexusquests.admin.edit` | op | Create, change and delete quests in-game and bind NPCs (/quests editor, /quests npc). |
| `nexusquests.admin.reload` | op | Reload NexusQuests. |

A quest's own `permission:` in quests.yml is needed to get or see it.

## NexusCombat

| Permission | Default | Description |
|---|---|---|
| `nexuscombat.use` | everyone | Use /combat to see your combat status. |
| `nexuscombat.pvp` | everyone | Turn your own PvP on or off with /pvp. |
| `nexuscombat.bypass.tag` | false | Never get combat-tagged. |
| `nexuscombat.bypass.commands` | op | Use any command while tagged. |
| `nexuscombat.bypass.teleport` | op | Teleport while tagged. |
| `nexuscombat.bypass.flight` | op | Keep flying / gliding while tagged. |
| `nexuscombat.bypass.safezone` | op | Enter safe zones while tagged. |
| `nexuscombat.bypass.items` | op | Use while-tagged.blocked-items while tagged. |
| `nexuscombat.bypass.logout` | false | Not punished for logging out while tagged. |
| `nexuscombat.bypass.protection` | false | Never get new-player protection. |
| `nexuscombat.bypass.toggle-cooldown` | op | Toggle PvP without waiting for the cooldown. |
| `nexuscombat.admin` | op | All NexusCombat admin permissions. |
| `nexuscombat.admin.status` | op | See another player's combat status (/combat status <player>). |
| `nexuscombat.admin.tag` | op | Tag or untag a player (/combat tag\|untag <player>). |
| `nexuscombat.admin.zones` | op | List safe zones (/combat zones). |
| `nexuscombat.admin.reload` | op | Reload NexusCombat. |

## NexusCrates

| Permission | Default | Description |
|---|---|---|
| `nexuscrates.use` | everyone | `/crate`, the crates menu, previews, opening crates. |
| `permission:` on a crate | – | Needed to open that crate (empty = everyone). |
| `nexuscrates.bypass.permission` | op | Open crates that have their own permission. |
| `nexuscrates.admin` | op | `admin.keys` (givekey, takekey, keys of others), `admin.edit` (`/crate editor`, delete, create, setblock, removeblock, addreward, removereward, setweight), `admin.stats` (`/crate stats`), `admin.reload`. |

## NexusSpawn

| Permission | Default | Description |
|---|---|---|
| `nexusspawn.use` | everyone | `/spawn`, `/spawn <name>`, `/spawns`. |
| `permission:` on a spawn | – | Needed to use that spawn, e.g. `nexusspawn.spawn.vip`. |
| `nexusspawn.spawn.*` | op | Use every spawn. |
| `nexusspawn.silent` | nobody | No join/quit message. |
| `nexusspawn.bypass.protection` | op | Build inside spawn protection. |
| `nexusspawn.bypass.delay` / `.cooldown` | op | No warm-up / cooldown for `/spawn`. |
| `nexusspawn.bypass.join-teleport` | nobody | Not sent to spawn on join (when `join.teleport-to-spawn` is on). |
| `nexusspawn.bypass.onboarding` | nobody | Skip the new-player onboarding. |
| `nexusspawn.admin` | op | `admin.set` (`/setspawn`, `/delspawn`, `/spawns world(s)`), `admin.send` (`/spawn send`), `admin.reload`, `admin.onboarding`, `admin.import`. |
| `group.<name>` | – | Group spawns imported from EssentialsSpawn require the group (LuckPerms grants it to members). |

## NexusNPC

| Permission | Default | Description |
|---|---|---|
| `nexusnpc.admin` | op | List and info; grants all admin permissions below. |
| `nexusnpc.admin.create` / `.edit` / `.delete` | op | Create, change (and use the editor), delete NPCs. |
| `nexusnpc.admin.actions` | op | Add click actions. Console actions run with full power. |
| `nexusnpc.admin.import` / `.reload` | op | Citizens import, reload. |
| `permission:` on an NPC | – | Needed to use that NPC. |

## NexusHolograms

| Permission | Default | Description |
|---|---|---|
| `nexusholograms.admin` | op | List and info; grants the admin permissions below. |
| `nexusholograms.admin.create` / `.edit` / `.delete` / `.teleport` | op | Create, change (and use the editor), delete, teleport to holograms. |
| `nexusholograms.admin.import` / `.reload` | op | DecentHolograms import, reload. |
| `permission:` on a hologram | – | Needed to see that hologram. |

## NexusPortals

| Permission | Default | Description |
|---|---|---|
| `nexusportals.use` | everyone | Walk through portals. |
| `nexusportals.bypass.cooldown` / `.bypass.warmup` | op | Ignore portal cooldowns and warm-ups. |
| `nexusportals.admin` | op | List and info; grants the admin permissions below. |
| `nexusportals.admin.create` / `.edit` / `.delete` / `.teleport` | op | Wand and create, change (and editor), delete, teleport to portals. |
| `nexusportals.admin.commands` | op | Add portal commands (run as the console). |
| `nexusportals.admin.reload` | op | Reload. |
| `permission:` on a portal | – | Needed to use that portal. |

## NexusLeaderboards

| Permission | Default | Description |
|---|---|---|
| `nexusleaderboards.use` | everyone | `/lb`, rankings, stats. |
| `nexusleaderboards.admin` | op | Grants `admin.refresh`, `admin.reset`, `admin.hologram`, `admin.reload`. |

## NexusScoreboard

| Permission | Default | Description |
|---|---|---|
| `nexusscoreboard.use` | everyone | `/sb`, switch your own sidebar and tab text. |
| `nexusscoreboard.admin` | op | Grants `admin.reload`, `admin.layouts`, `admin.others` (switch for other players). |
| permission of a layout | – | Whatever node a layout names in layouts.yml. |

## NexusOrigins

| Permission | Default | Description |
|---|---|---|
| `nexusorigins.use` | everyone | Pick an origin, use its abilities, see origin menus and your own statistics. |
| `nexusorigins.switch` | everyone | Switch to another origin after the first pick (cooldown and cost from config.yml). |
| `nexusorigins.stats.others` | op | See other players' origins and statistics (/origin info <player>, /origin stats <player>). |
| `nexusorigins.bypass.cooldown` | op | Switch origin without waiting for the switch cooldown. |
| `nexusorigins.bypass.ability-cooldown` | false | Use abilities without cooldowns. |
| `nexusorigins.admin` | op | Every NexusOrigins admin permission. |
| `nexusorigins.admin.set` | op | Set a player's origin, ignoring cost, cooldown and permissions (/origin set). |
| `nexusorigins.admin.reset` | op | Remove a player's origin and progress so they pick again (/origin reset). |
| `nexusorigins.admin.level` | op | Set origin levels and give origin XP (/origin setlevel, /origin xp). |
| `nexusorigins.admin.stats` | op | Server-wide origin statistics (/origin server). |
| `nexusorigins.admin.edit` | op | Create, change and delete origins in-game (/origin editor). |
| `nexusorigins.admin.reload` | op | Reload NexusOrigins (/origin reload). |

An origin's own `permission:` in origins.yml is needed to pick it.

## NexusSkills

| Permission | Default | Description |
|---|---|---|
| `nexusskills.use` | everyone | Open /skills, skill menus, leaderboards and your own statistics. |
| `nexusskills.stats.others` | op | See other players' skills and statistics (/skills info <player>, /skills stats <player>). |
| `nexusskills.admin` | op | Every NexusSkills admin permission. |
| `nexusskills.admin.xp` | op | Give or take skill XP and set levels (/skills xp, /skills setlevel). |
| `nexusskills.admin.reset` | op | Reset a player's skills (/skills reset). |
| `nexusskills.admin.stats` | op | Server-wide skill statistics (/skills server). |
| `nexusskills.admin.reload` | op | Reload NexusSkills (/skills reload). |

XP boosts: `nexusskills.boost.<N>` (+N %), or the LuckPerms meta `nexusskills-boost`; the highest applies.

## NexusJobs

| Permission | Default | Description |
|---|---|---|
| `nexusjobs.use` | everyone | Open /jobs, join and leave jobs, see job details, leaderboards and your own statistics. |
| `nexusjobs.stats.others` | op | See other players' jobs and statistics (/jobs info <player>, /jobs stats <player>). |
| `nexusjobs.bypass.cooldown` | op | Join and leave jobs without waiting for the switching cooldowns. |
| `nexusjobs.admin` | op | Every NexusJobs admin permission. |
| `nexusjobs.admin.xp` | op | Give or take job XP and set job levels (/jobs xp, /jobs setlevel). |
| `nexusjobs.admin.manage` | op | Put players into jobs or take them out, ignoring limits and cooldowns (/jobs hire, /jobs fire). |
| `nexusjobs.admin.reset` | op | Reset a player's jobs (/jobs reset). |
| `nexusjobs.admin.stats` | op | Server-wide job statistics (/jobs server). |
| `nexusjobs.admin.edit` | op | Create, change and delete jobs in-game (/jobs editor). |
| `nexusjobs.admin.import` | op | Import job levels from Jobs Reborn (/jobs import jobsreborn). |
| `nexusjobs.admin.reload` | op | Reload NexusJobs (/jobs reload). |

More jobs: `nexusjobs.max.<n>` or `nexusjobs.max.unlimited`, or the LuckPerms meta `nexusjobs-max`. Boosts: `nexusjobs.boost.<N>` or the meta `nexusjobs-boost`. A job's own `permission:` in jobs.yml is needed to join it.

## NexusItems

| Permission | Default | Description |
|---|---|---|
| `nexusitems.browse` | everyone | Browse custom items and their recipes (/nitems, /nitems recipe). |
| `nexusitems.bypass.cooldown` | false | Use custom item abilities without cooldowns. |
| `nexusitems.bypass.restrictions` | false | Use items whatever their world, level and origin limits (not their own permission). |
| `nexusitems.admin` | op | Every NexusItems admin permission. |
| `nexusitems.admin.give` | op | Give, get and list items, including other plugins' items by id (/nitems give, get, list). |
| `nexusitems.admin.edit` | op | Create, change and delete custom items in-game (/nitems editor, /nitems create). |
| `nexusitems.admin.reload` | op | Reload NexusItems (/nitems reload). |

An item's own `restrictions.permission` and a recipe's `permission` apply on top.

## NexusCosmetics

| Permission | Default | Description |
|---|---|---|
| `nexuscosmetics.use` | everyone | Open /cosmetics, equip cosmetics you own, preview and buy cosmetics, hide other players' cosmetics. |
| `nexuscosmetics.cosmetic.*` | op | Own every cosmetic (single ones are nexuscosmetics.cosmetic.<id>). |
| `nexuscosmetics.type.*` | everyone | Use every cosmetic type. Without nexuscosmetics.type.<type> a player can't equip that type (granted by default). |
| `nexuscosmetics.admin` | op | Every NexusCosmetics admin permission. |
| `nexuscosmetics.admin.give` | op | Give or take cosmetics (/cosmetics give, /cosmetics take). |
| `nexuscosmetics.admin.equip` | op | Equip or unequip cosmetics for other players (/cosmetics equip <id> <player>). |
| `nexuscosmetics.admin.victory` | op | Play a player's victory effect (/cosmetics victory <player>), for other plugins and scripts. |
| `nexuscosmetics.admin.info` | op | See what another player owns and wears, and the effect engine statistics (/cosmetics info, /cosmetics stats). |
| `nexuscosmetics.admin.reload` | op | Reload NexusCosmetics (/cosmetics reload). |

A cosmetic's own `permission:` in cosmetics.yml replaces `nexuscosmetics.cosmetic.<id>` for it.

## NexusDiscord

| Permission | Default | Description |
|---|---|---|
| `nexusdiscord.use` | everyone | See whether your Discord account is linked (/ndiscord). |
| `nexusdiscord.staff` | op | Send a note to the staff channel (/ndiscord staff <message>). |
| `nexusdiscord.admin` | op | Every NexusDiscord admin permission. |
| `nexusdiscord.admin.status` | op | See the bridge status: transport, channels, queue and errors (/ndiscord status). |
| `nexusdiscord.admin.test` | op | Send a test message to a channel (/ndiscord test <channel>). |
| `nexusdiscord.admin.reload` | op | Reload NexusDiscord (/ndiscord reload). |
| `nexusdiscord.silent-join` | false | Joining and leaving are not posted to Discord. |

Discord commands (`!status`, `!profile`...) are limited by Discord roles in config.yml, not by permissions.

## NexusAdmin

| Permission | Default | Description |
|---|---|---|
| `nexusadmin.admin` | op | Every NexusAdmin permission. |
| `nexusadmin.use` | op | Open the admin dashboard (/nexus admin, /nadmin). |
| `nexusadmin.players` | op | See online players and look players up, with their statistics. |
| `nexusadmin.player.teleport` | op | Teleport to a player from the dashboard (logged). |
| `nexusadmin.player.bring` | op | Teleport a player to you from the dashboard (logged). |
| `nexusadmin.player.inventory` | op | Look at a player's inventory (a read-only copy). |
| `nexusadmin.player.inventory.edit` | op | Change a player's inventory (opens the live inventory; logged). |
| `nexusadmin.player.enderchest` | op | Look at a player's ender chest (a read-only copy). |
| `nexusadmin.player.enderchest.edit` | op | Change a player's ender chest (opens the live ender chest; logged). |
| `nexusadmin.player.heal` | op | Heal and feed a player (logged). |
| `nexusadmin.player.kick` | op | Kick a player from the dashboard (logged). |
| `nexusadmin.section.economy` | op | Open the economy section. |
| `nexusadmin.section.warps` | op | Open the warps section. |
| `nexusadmin.section.crates` | op | Open the crates section. |
| `nexusadmin.section.quests` | op | Open the quests section. |
| `nexusadmin.section.origins` | op | Open the origins section. |
| `nexusadmin.section.jobs` | op | Open the jobs section. |
| `nexusadmin.section.claims` | op | Open the claims section. |
| `nexusadmin.section.rewards` | op | Open the rewards section. |
| `nexusadmin.section.store` | op | The Coin store tile of the dashboard. |
| `nexusadmin.section.roles` | op | The Roles tile of the dashboard. |
| `nexusadmin.section.pluginmanager` | op | The Plugin manager tile of the dashboard. |
| `nexusadmin.section.studio` | op | The Menu studio tile of the dashboard. |
| `nexusadmin.plugins` | op | See which Nexus plugins are installed and running. |
| `nexusadmin.plugins.reload` | op | Reload one Nexus plugin from the plugin list (logged). |
| `nexusadmin.integrations` | op | See the status of integrations (Vault, LuckPerms, DiscordSRV, ...). |
| `nexusadmin.database` | op | See the database status (type, response time, schema versions). |
| `nexusadmin.reload` | op | Reload every Nexus plugin from the dashboard (logged). |
| `nexusadmin.debug` | op | Debug tools (debug logging, server performance, debug report; logged). |
| `nexusadmin.log` | op | Read the admin log (who did what). |

Buttons that run another plugin's command also need that plugin's permission (for example `nexuseconomy.admin.give` to give money).

## NexusParty

| Permission | Default | Description |
|---|---|---|
| `nexusparty.player` | everyone | Everything a normal player needs. |
| `nexusparty.use` | everyone | `/party`, the menus, accept, leave, leader actions in your own party. |
| `nexusparty.command.create` / `invite` / `join` / `chat` / `tp` | everyone | The matching sub-commands. |
| `nexusparty.size.<n>`, `nexusparty.size.unlimited` | nobody | Party size a leader may have (numeric limit, meta key `nexusparty-size`). |
| `nexusparty.admin` | op | All of: `nexusparty.admin.list`, `.info`, `.spy`, `.disband`, `.reload`. |
| `nexusparty.bypass.cooldown`, `.delay`, `.invites-off`, `.invite-range`, `.closed` | op | Skip teleport cooldown / warm-up, invite players with invitations off, ignore the invite range, join closed parties. |

## NexusGuilds

| Permission | Default | Description |
|---|---|---|
| `nexusguilds.player` | everyone | Everything a normal player needs. |
| `nexusguilds.use` | everyone | `/guild`, the menus, invitations and the rank-based actions (ranks are set in `config.yml`). |
| `nexusguilds.command.create` / `join` / `chat` / `home` | everyone | The matching sub-commands. |
| `nexusguilds.admin` | op | All of: `nexusguilds.admin.spy`, `.disband`, `.reload`. |
| `nexusguilds.bypass.cooldown`, `.delay`, `.cost`, `.closed` | op | Skip home cooldown / warm-up, skip creation/rename/tag fees (never bank deposits), join guilds that are not open. |

## NexusVaults

| Permission | Default | Description |
|---|---|---|
| `nexusvaults.use` | everyone | `/pv`, buying pages, the guild vault log, recovered items. |
| `nexusvaults.pages.<n>` | nobody | Vault pages a player has (highest one counts). |
| `nexusvaults.admin` | op | `/pvadmin`, `/pv reload`, vaults in disabled worlds. |
| `nexusvaults.admin.edit` | op | Move items in other players' and guilds' vaults (audited). |

## NexusMail

| Permission | Default | Description |
|---|---|---|
| `nexusmail.player` | everyone | Everything a normal player needs. |
| `nexusmail.use` | everyone | Mailbox, read, collect, delete. |
| `nexusmail.command.send` / `block` | everyone | Write and send mail / block list. |
| `nexusmail.attach.items`, `nexusmail.attach.money` | everyone | Attach items / money to mail. |
| `nexusmail.limit.<n>` | nobody | Largest mailbox (numeric limit, meta key `nexusmail-limit`). |
| `nexusmail.admin` | op | All of: `nexusmail.admin.sendall`, `.purge`, `.reload`. |
| `nexusmail.bypass.postage`, `.cooldown` | op | Send without postage / without waiting. |

## NexusTrade

| Permission | Default | Description |
|---|---|---|
| `nexustrade.player` | everyone | Everything a normal player needs. |
| `nexustrade.use` | everyone | Ask, answer and trade (both players need it). |
| `nexustrade.money` | everyone | Offer money in a trade. |
| `nexustrade.admin` | op | All of: `nexustrade.admin.history`, `.cancel`, `.reload`. |
| `nexustrade.bypass.distance`, `.cooldown`, `.fee` | op | Trade from any distance, skip the request cooldown, skip `costs.fee`. |

## Numeric limits

Limits such as "how many homes" are granted with numbered nodes, and the highest one wins:

```
nexushomes.limit.3
nexushomes.limit.10
nexushomes.limit.unlimited
```

With LuckPerms, a meta key can be used instead (for example `/lp group vip meta set nexushomes-limit 10`).
Other numbered nodes: `nexusparty.size.<n>` (party size) and `nexusmail.limit.<n>` (mailbox size).
Each plugin's documentation lists its exact nodes and meta keys.
