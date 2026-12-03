# In-game test bots

Headless Minecraft Java clients (Mineflayer) that play through every Nexus plugin on a real Paper server.

- `a1.js` – NexusCore admin panel, homes, warps, spawn (29 checks)
- `a2.js` – shop (buy, sell, sell all, /sell, /worth, editor), kits, daily rewards, quests, auction (27 checks)
- `a3.js` – claims and trust, spawn protection, PlaceholderAPI, LuckPerms limits, crates (key item, virtual key,
  preview, hologram), combat (tagging, blocked /spawn, combat logging, /pvp) (24 checks)
- `a4.js` – Phase 2: economy (`provider: auto` next to EssentialsX), warp categories and prices, per-world home rules,
  kit editor and timed kits, world spawns, onboarding, and every EssentialsX import (38 checks)
- `a6.js` – Phase 3: two players buying the same auction at the same moment, auction categories, history, staff
  purge and collection box; shop stock, per-player limit, purchase confirmation and `/shop log`; weekly reward and
  claim history; crate editor (create from chat, add held item), openings and statistics; claim blocks, staff
  bonus, transfer with confirmation, staff list, WorldGuard and GriefPrevention refusals, and the GriefPrevention
  import (preview, import, re-import) (37 checks)
- `a7.js` – Phase 4: origin selection on join, Dwarf attributes, locked/unlocked ability with effects and cooldown;
  skill and job XP and job pay from mining; story quest chain with accept, quest XP and levels, a level-locked
  quest, VISIT, the quest editor; custom item give, Blink ability, no vanilla use, cooldown, recipe menu; combat safe
  zone (config box and WorldGuard pvp-deny region), entry blocked while tagged, logout body (named, killable, drops
  the items, player told and emptied on rejoin) (41 checks). Run from a fresh state: `./reset.sh`,
  `python3 a7-setup.py`, `node a7.js`. The setup turns GriefPrevention's `ProtectFreshSpawns` and `PunishLogout` off,
  as NexusCombat.md recommends, and turns the origin selection on join on (a1–a6 expect it off).
- `a8.js` – Phase 5: NexusCosmetics (menu, free and bought cosmetics, particles seen by another player, hide, trail,
  preview, pet, victory effect), NexusDiscord with a local stand-in for Discord's webhook API on 127.0.0.1:18765
  (join, leave, chat, staff and admin log posts, auction and quest posts, status message edited in place and set
  offline on stop, webhook URLs never logged) and the NexusAdmin dashboard (permissions, sections, player tools,
  give money with confirmation, admin log, debug report without secrets) (51 checks). It writes NexusDiscord's
  config and stops the server at the end; run it after `./reset.sh`.
- `a9.js` – Phase 6: the real external plugins (30 checks): WorldEdit `/claim selection` (preview, confirm, too big),
  BlueMap markers for warps, spawns and claims (read from BlueMap's web server on 127.0.0.1:8100), DecentHolograms
  crate holograms, ExcellentCrates next to NexusCrates, AuraSkills hand-over (`/skills` stays AuraSkills'),
  a MythicMobs mob in a quest objective, Skript and DeluxeMenus running Nexus commands, TAB showing a Nexus
  placeholder, and a Multiverse world surviving a restart. Run: `./reset.sh && ./srv.sh stop && python3 a9-setup.py
  && ./srv.sh start && node a9.js`. The plugin jars (Modrinth) are listed in the Phase 6 changelog.
- `p1.js` – performance (9 checks): 40 bots use menus, the shop, `/pay`, homes, quests, kits and chat for 3 minutes
  while the main server thread is sampled with `jstack`. Checks TPS, tick time, that no database or network call is
  ever on the main thread and Nexus's share of it. Run: `./reset.sh && ./srv.sh stop && python3 p1-setup.py &&
  ./srv.sh start && node p1.js [bots] [seconds]`. Writes `perf-result.json`.
- `s1.js` – security (21 checks), as normal players: taking menu items with every click type, putting items into
  menus, two buyers on one auction listing, bursts of payments, shop buys, kit, reward and crate opens, MiniMessage and
  SQL in names and searches, 38 admin commands, a broken YAML file on reload and an invalid shop price. Run after
  `./reset.sh`.
- `../bedrock/b1.js` – Bedrock players through Geyser + Floodgate (58 checks); see `../bedrock/README.md`.
- `a5.js` – NexusEconomy as the server economy: set `provider: nexus` in `plugins/NexusEconomy/config.yml` and restart
  first; Essentials balance import, Vault routing through the shop, `/baltop`, history, placeholders (11 checks)

Setup used: Paper 26.3, MariaDB 10.11 (NexusCore `storage: MYSQL`), Vault 1.7.3, EssentialsX 2.22 (economy),
LuckPerms 5.5.71, PlaceholderAPI 2.12.3, ViaVersion + ViaBackwards 5.12.2 (Mineflayer speaks 26.1),
WorldGuard 7.0.21 + WorldEdit 7.4.6 and GriefPrevention 16.18.8 (for `a6.js`), `online-mode=false`, a superflat world with the main spawn at 0.5 -60 0.5 and a chest at 4 -60 0 as the vote crate.

```
npm install mineflayer minecraft-data vec3
./reset.sh          # empty database, fresh players, server started (paths inside are for the test machine)
node a1.js && node a2.js && node a3.js && node a4.js && node a6.js    # then a7, a8, a9, p1, s1 as described above
# then provider: nexus, restart, node a5.js
```

Paper 26.3 kicks clients that send two movement packets in one tick without a "client tick end" packet, which
Mineflayer doesn't send; `lib.js` sends one after each movement packet like the real client does.

EssentialsX replaces `/tp`, `/enchant` and others, so the scripts call `minecraft:tp` through
`execute in minecraft:overworld run ...`. LuckPerms needs its `event` library in `plugins/LuckPerms/libs`
(downloaded on first start).

`a6.js` needs, before the first start:

- a WorldGuard region `testregion` in `world` from x/z 480 to 495
  (`plugins/WorldGuard/worlds/world/regions.yml`);
- a GriefPrevention claim file `plugins/GriefPreventionData/ClaimData/1.yml` from x/z -520 to -490, owner Tester
  (`f3d28cb0-7225-3cb1-baeb-2dadd2be89ae` in offline mode) with Rival (`1b8419ba-47da-3467-a92b-802c73b64b23`) as
  builder;
- `GriefPrevention.Spam.LoginCooldownSeconds: 0` in GriefPrevention's config.yml, otherwise its 60-second login
  cooldown kicks the bots when the next script reconnects.

`a6.js` adds a crate `livecrate` to `plugins/NexusCrates/crates.yml`; delete it before running it again.
