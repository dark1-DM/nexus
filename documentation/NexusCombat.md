# NexusCombat

Combat tagging, combat-log punishment (death or a stand-in body), safe zones (your own areas and WorldGuard regions),
per-player PvP toggles and new-player protection, without touching player movement in ways anti-cheat plugins flag.

Requires **NexusCore** and **NexusMenus**. WorldGuard is optional. Works with **NexusClaims**: hits that a claim blocks (PvP flag off) never tag anyone, because
NexusCombat tags at `MONITOR` priority and ignores cancelled hits.

## How it works

- **Tagging.** Hitting a player (directly, with a projectile, TNT you lit, a lingering potion or your tamed pet) tags
  you, and by default the victim too, for `combat.tag-seconds` (15). Every hit restarts the timer. A countdown shows
  in the action bar (or a boss bar, colour and style configurable). Fighting monsters can tag as well
  (`tag-on-mob-damage`, off by default) for `mob-tag-seconds`; a shorter tag never cuts a longer one.
- **While tagged:**
  - Commands in `while-tagged.commands` are blocked (`blacklist`), or only those are allowed (`whitelist`). An entry
    matches the command, its registered aliases and its namespaced form (`/plugin:home`), with or without arguments.
    `home` does not match `/homeless`; `kit claim` matches only that sub-command.
  - Nexus teleports (homes, warps, spawn, `/rtp`…) and `/tp`-style command teleports are refused. Ender pearls are
    allowed unless `allow-ender-pearls: false`.
  - Flying is switched off (`disable-flight`), elytra gliding optionally (`disable-elytra`).
  - Items in `blocked-items` can't be used (default: chorus fruit); `ender-pearl-cooldown-seconds` lengthens the pearl
    cooldown.
  - Safe zones can't be entered (see below).
  - Players can't turn their PvP off.
- **Combat logging.** Logging out while tagged kills the player where they stood (their items drop), tells the server
  and runs `combat-log.commands`. Kicks (staff, anti-cheat) are not punished unless `punish-when-kicked: true`, and
  nobody is punished while the server shuts down or restarts. Dying removes the tag.
- **Logout bodies** (`combat-log.npc.enabled`, off by default). Instead of dying at once, the player leaves a body: a
  mob (`npc.entity`, villager by default) with no AI, their name and their armour, for `npc.seconds`. Killing it drops
  the player's items and XP there, and on their next join their inventory and XP are cleared and they respawn. If the
  body survives, or the player comes back first, they keep everything. The kill is saved in NexusCore player data
  before the items drop, so it holds over a restart. Bodies are never saved with the world; on shutdown they are
  removed (players keep their items).
- **Safe zones.** Areas in `safe-zones.zones` (a box with `from`/`to` corners or a sphere with `radius`) and, with
  WorldGuard installed, every region whose `pvp` flag is deny (`worldguard.pvp-deny-is-safe`) plus the region ids in
  `worldguard.regions`. Inside, PvP is off (hits into or out of a safe zone are cancelled). Tagged players can't walk,
  ride or teleport (ender pearl, chorus fruit, commands) into one until the tag ends (`block-entry-while-tagged`;
  `nexuscombat.bypass.safezone` skips it). Leaving is always allowed.
- **PvP toggle.** `/pvp off` stops you hitting players and them hitting you, with a cooldown between toggles. The
  choice is saved and survives restarts.
- **New-player protection.** Players with less than `newbie-protection.minutes` (30) of playtime can't fight either
  way. They can end it early with `/pvp on` or the button in `/combat`.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/combat` | `nexuscombat.use` | Status menu: tag, PvP toggle button, protection button |
| `/combat status [player]` | `nexuscombat.use` (`admin.status` for others) | Status in chat; works from console |
| `/combat tag <player>` | `nexuscombat.admin.tag` | Tag a player |
| `/combat untag <player>` | `nexuscombat.admin.tag` | Remove a tag |
| `/combat zones` | `nexuscombat.admin.zones` | List safe zones and whether you stand in one |
| `/combat reload` | `nexuscombat.admin.reload` | Reload config, menus and messages |
| `/pvp` | `nexuscombat.pvp` | Toggle your PvP |
| `/pvp on` / `/pvp off` / `/pvp status` | `nexuscombat.pvp` | Set or show it. `on` also ends new-player protection |

Aliases: `/ct`, `/combattag`, `/togglepvp`. Names and aliases are set in `config.yml`; `/pvp` isn't registered when
`pvp-toggle.enabled: false`.

## Permissions

See [PERMISSIONS.md](PERMISSIONS.md#nexuscombat).

## config.yml

```yaml
combat:
  tag-seconds: 15
  tag-victim: true
  tag-on-projectiles: true
  tag-on-mob-damage: false
  disabled-worlds: []
while-tagged:
  block-commands: true
  command-mode: blacklist          # or whitelist
  commands: [spawn, home, warp, tpa, rtp, kit, ah, shop, fly]
  block-teleports: true
  allow-ender-pearls: true
  disable-flight: true
  disable-elytra: false
  blocked-items: [CHORUS_FRUIT]
  ender-pearl-cooldown-seconds: 0  # 0 = vanilla
combat-log:
  punish: true
  kill: true
  punish-when-kicked: false
  commands: ["eco take <player> 100"]   # console commands; <player>, <opponent>
  npc:
    enabled: false
    seconds: 30
    entity: VILLAGER
display:
  actionbar: true
  bossbar: false
  bossbar-color: RED               # PINK BLUE RED GREEN YELLOW PURPLE WHITE
  bossbar-style: PROGRESS          # PROGRESS NOTCHED_6 NOTCHED_10 NOTCHED_12 NOTCHED_20
safe-zones:
  enabled: true
  block-pvp: true
  block-entry-while-tagged: true
  zones:
    spawn: { world: world, from: [-50, -64, -50], to: [50, 320, 50] }
    market: { world: world, x: 200, y: 70, z: -40, radius: 25 }
  worldguard:
    enabled: true
    pvp-deny-is-safe: true
    regions: []
pvp-toggle:
  enabled: true
  cooldown-seconds: 60
newbie-protection:
  minutes: 30                      # 0 disables
```

## Placeholders

| Placeholder | Value |
|---|---|
| `%nexus_combat_tagged%` | `yes` / `no` (text from messages.yml `format`) |
| `%nexus_combat_time_left%` | seconds left on the tag |
| `%nexus_combat_time_left_formatted%` | e.g. `12s` |
| `%nexus_combat_opponent%` | name of the last opponent |
| `%nexus_combat_pvp%` | `on` / `off` |
| `%nexus_combat_protection%` | minutes of new-player protection left |
| `%nexus_combat_safezone%` | name of the safe zone the player stands in (empty outside) |
| `%nexus_combat_in_safezone%` | `yes` / `no` |

## Anti-cheat compatibility

NexusCombat never changes a player's velocity or position on its own. Walking into a safe zone while tagged cancels
that move the normal Bukkit way (the player stays where they were), which anti-cheat plugins handle like any other
cancelled move; riding in dismounts the player at the edge. Tagging happens at `MONITOR` priority and ignores hits that
another plugin (claims, an anti-cheat) cancelled, and anti-cheat kicks are not punished by default.

## Running next to GriefPrevention

GriefPrevention has its own PvP rules, and they apply before NexusCombat sees a hit:

- `PvP.ProtectFreshSpawns: true` protects a player who has just spawned with an empty inventory until they pick
  something up. Their hits are silently cancelled, so they are not tagged either. Nexus new-player protection
  (`newbie-protection.minutes`) covers the same need with a timer and `/pvp on`; turn one of the two off.
- `PvP.PunishLogout: true` makes GriefPrevention kill players who log out in its own combat timer. With NexusCombat
  logout bodies on, set it to `false`, or the player dies twice (once by GriefPrevention, once when the body is killed).

## For developers

```java
NexusCombat combat = (NexusCombat) Bukkit.getPluginManager().getPlugin("NexusCombat");
CombatService service = combat.combat();
service.isTagged(player.getUniqueId());
service.remainingMillis(player.getUniqueId());
service.canFight(attacker, victim);   // NONE, ATTACKER_PVP_OFF, VICTIM_PVP_OFF, ATTACKER_PROTECTED, VICTIM_PROTECTED
service.tag(player, opponent);            // or tag(player, opponent, seconds)
service.untag(player, true);
combat.zones().zoneAt(location);         // safe zone name or null
combat.zones().addSource(mySource);      // your own SafeZoneSource (another region plugin)
```

Events in `dev.nexus.combat.event`: `CombatTagEvent` (cancellable, change the length), `CombatUntagEvent` (reason:
EXPIRED, DEATH, LOGOUT, ADMIN, PLUGIN) and `CombatLogEvent` (cancellable: the player is not punished).

NexusCombat registers a NexusCore teleport blocker, so any plugin teleporting through `Nexus.api().teleports()` is
refused for tagged players automatically.
