# Nexus developer guide

All Nexus plugins (and your own add-ons) build on NexusCore's API. Plugins with menus also use **NexusMenus**.

## Breaking changes in Phase 1 (API version 2)

| Before | Now |
|---|---|
| `dev.nexus.core.gui.*` (Menu, PaginatedMenu, MenuTemplate, ConfirmMenu, IconPickerMenu, MenuItem, MenuClick) | `dev.nexus.menus.*` in the NexusMenus JAR (artifact `nexus-menus`) |
| `dev.nexus.core.gui.ItemBuilder`, `ItemParser` | `dev.nexus.core.item.ItemBuilder`, `ItemParser` (still in NexusCore) |
| `nexus.menus().refreshMenus(...)` | `NexusMenus.service().refreshMenus(...)` |
| `nexus.menus().closeMenus(plugin)` | `NexusMenus.closeMenusOf(plugin)` (safe in `onDisable`, even after NexusMenus stopped) |
| `plugin.yml depend: [NexusCore]` | `depend: [NexusCore, NexusMenus]` when the plugin has menus |
| `new TeleportService(...)` | takes a `SoundService` too (only relevant if you construct it yourself) |

Require a minimum API version with `nexus.versions().require(this, 2)` (disables your plugin with a clear message on
an older NexusCore).

## Social plugins additions (API version 9)

- `InventoryUtil.holdsSlots(inventory, Map<Integer, ItemStack>)` is true when every inventory storage slot still holds
  a similar stack with at least the expected amount; `InventoryUtil.takeSlots(inventory, map)` takes those stacks, all or
  nothing. NexusMail and NexusTrade use them to take exactly what the player put on offer and to notice items that moved.
- `Menu.onBottomClick(MenuClick)` (protected, empty by default) runs when the player clicks their own inventory while a
  menu is open (`click.slot()` is the inventory slot). The click is still cancelled; use it to read the clicked stack,
  never to move it.
- Placeholder names are stored lower-case with `-` replaced by `_`: `Placeholders.add("max-items", 9)` is used as
  `<max_items>` in templates.
- `nexus.versions().require(this, 9)` for plugins that need these.

## Phase 6 additions (API version 5)

API 5 only adds; nothing from API 4 changed. Require it with `nexus.versions().require(this, 5)` when you use them.

| Class / method | Use |
|---|---|
| `NexusAPI.maps()` → `integration.MapMarkerService` | Web map markers (BlueMap today). `register(plugin, setId, label, defaultHidden, supplier)` with a supplier of `MapMarkerService.Marker.point(...)` / `.area(...)`; the service calls it every `maps.refresh-seconds` and only rewrites sets that changed. Call `unregisterAll(plugin)` in `onDisable`. Nothing happens without BlueMap. `MapMarkerService.color("#7F5AF0")` parses `#rgb`, `#rrggbb`, `#rrggbbaa` and `rgba(...)`. |
| `MessageBundle.text(key, fallback, viewer)` | A message as MiniMessage text in the viewer's language with `<prefix>` filled in, for APIs that take text (chat prompts). Use it instead of `messages.file().getString(...)`. |
| `TextFormatter.toBedrock(component)` | Legacy text without hex colours (rounded to the 16 named colours) for Bedrock text that skips Geyser's translation, such as Floodgate forms. |
| `ConfigFile.error()` / `ConfigService.errors(plugin)` | The YAML problem of the last load (null / empty when fine). On a reload with a broken file the previous settings are kept. |

Every Nexus plugin now stops itself with one clear line when NexusCore isn't running (instead of a
`NoClassDefFoundError`); copy the `dependenciesMissing` guard at the top of `onEnable` in any Nexus plugin's main
class for your own add-ons.

## Phase 5 additions (API version 4)

API 4 only adds; nothing from API 3 changed, so plugins built for API 3 keep working. Require it with
`nexus.versions().require(this, 4)` when you use the additions.

| Class / event | Use |
|---|---|
| `core.event.NexusAuditEvent` | Fired (on the main thread) for every admin log entry: actor, actor name, plugin, action, target, details (secrets already masked). NexusDiscord posts these to the staff channel. |
| `auction.event.AuctionListedEvent` / `AuctionSoldEvent` | A listing was put up / bought (`getListing()`, `getSellerReceived()`). |
| `crates.event.CrateWinEvent` | A player won a crate prize (`getCrate()`, `getReward()`, `getChance()` in percent). |
| `cosmetics.event.CosmeticEquipEvent` (cancellable) / `CosmeticUnlockEvent` | NexusCosmetics. `CosmeticService` is in the Bukkit services manager. |
| `discord.DiscordService` | `NexusDiscord.discord()`: `send(channel, DiscordMessage)`, `post(event, Formats.Values)` to post your own messages through the configured transport. |
| `admin` placeholders | `%nexus_admin_<name>%` server statistics (NexusAdmin). |

Add your own buttons to the admin dashboard in NexusAdmin's `menus.yml` with `action: "run:<your command>"`.

## Phase 4 additions (API version 3)

Require them with `nexus.versions().require(this, 3)`.

| Class | Use |
|---|---|
| `core.util.Formula` | Safe maths expressions from config (`100 + 25 * (level - 1) ^ 1.5`; + - * / % ^, min max floor ceil round sqrt abs log pow). `Formula.parse(text, Set.of("level"))`, `eval("level", 5)`. |
| `core.progress.KeyFilter` | Material/entity name lists with `*` wildcards and `@groups`. |
| `core.progress.ProgressSource` | One "this action gives X" line (`{ type, targets, money, xp }`), as used by Skills, Jobs and Origins. |
| `core.reward.LevelRewards` | `"10"` and `every-5` reward keys for levelled systems. |
| `core.util.ProgressBar` | Text progress bars from config. |
| `core.command.PlayerArgs` | Online/offline player arguments with tab completion. |
| `core.util.Area` | A box or sphere from config; `Area.parse(section, defaultRadius, log, where)`, `contains(location)`. |
| `core.util.Experience` | Vanilla XP maths (`total(player)`, `forLevel(level)`). |
| `core.ability.AbilityAction` | Configurable abilities (`DASH`, `LEAP`, `HEAL`, `EFFECTS`, `FIREBALL`, `BLINK`, `SHOCKWAVE`, `LIGHTNING`, `TARGET_EFFECTS`, `COMMAND`, `MYTHIC_SKILL`): `AbilityAction.parse(section, log, where)`, `run(player, target)`. |
| `core.item.CustomItemService` (`nexus.customItems()`) | Items by id from NexusItems, ItemsAdder, MMOItems, MythicMobs: `create("itemsadder:ns:id", 1)`, `identify(stack)`. Register your own `CustomItemProvider` for a new namespace. |
| `IntegrationService.npcId(entity)` / `mythicMobType(entity)` | Citizens NPC id and MythicMobs mob type, or null. |

`RewardBundle` gained `permissions` (granted through LuckPerms); construct bundles with `RewardBundle.parse` rather than
the record constructor. Reward and kit item lists accept `item: <namespace:id>`.

Events from the Phase 4 plugins:

| Plugin | Events |
|---|---|
| NexusQuests | `QuestAcceptEvent` (cancellable), `QuestCompleteEvent` |
| NexusCombat | `CombatTagEvent` (cancellable, `setSeconds`), `CombatUntagEvent` (reason), `CombatLogEvent` (cancellable) |
| NexusItems | `ItemAbilityEvent` (cancellable) |
| NexusSkills | `SkillXpGainEvent`, `SkillLevelUpEvent` |
| NexusJobs | `JobPaymentEvent`, `JobLevelUpEvent`, `JobChangeEvent` |
| NexusOrigins | `OriginChangeEvent`, `OriginLevelUpEvent`, `OriginAbilityEvent` |

Services: `OriginService` (Bukkit services manager) for a player's origin; `CombatService` through
`NexusCombat.combat()`, safe zones through `NexusCombat.zones()` (add your own `SafeZoneSource` for another region
plugin).

## Setup

`plugin.yml`:

```yaml
depend: [NexusCore, NexusMenus]   # NexusMenus only if you open menus
```

Maven (after `mvn install` in this repository):

```xml
<dependency>
  <groupId>dev.nexus</groupId>
  <artifactId>nexus-core</artifactId>
  <version>1.0.0</version>
  <scope>provided</scope>
</dependency>
<dependency>                      <!-- only if you open menus -->
  <groupId>dev.nexus</groupId>
  <artifactId>nexus-menus</artifactId>
  <version>1.0.0</version>
  <scope>provided</scope>
</dependency>
```

```java
NexusAPI nexus = Nexus.api();               // throws if NexusCore isn't enabled
// or: getServer().getServicesManager().load(NexusAPI.class)
```

## Registering a module

```java
@Override
public void onEnable() {
    NexusAPI nexus = Nexus.api();
    config = nexus.configs().load(this, "config.yml");
    messages = nexus.messages().load(this, "messages.yml");
    nexus.modules().register(this, "homes", this::reloadSettings);  // /nexus reload homes
}
```

Bundle `config.yml` / `messages.yml` in your JAR; they become the defaults and new keys are merged into
existing files automatically. Modules are unregistered automatically when your plugin disables.

## Commands

```java
NexusCommand cmd = nexus.commands().create(this, config, "homes", "homes", List.of("h"),
        "nexushomes.command", messages);          // null if disabled in config (commands.homes.enabled)
if (cmd != null) {
    cmd.defaultAction(ctx -> {                     // /homes with no arguments
        if (ctx.isPlayer()) new HomesMenu(...).open(ctx.player()); else ctx.reply("commands.homes.console");
    });
    cmd.addSub(SubCommand.of("set").permission("nexushomes.set").playerOnly().minArgs(1)
            .executes(ctx -> setHome(ctx.player(), ctx.arg(0)))
            .completes((sender, args) -> List.of()));
    cmd.addSub(SubCommand.of("give").permission("nexushomes.admin.give").minArgs(2).executes(ctx ->
            ctx.onlinePlayerArg(0).ifPresent(target ->
                    ctx.intArg(1, 1, 100).ifPresent(n -> give(target, n)))));
    nexus.commands().register(cmd);                // removed automatically when the plugin disables
}
```

Usage and help text come from the plugin's messages: `commands.homes.set.usage`, `commands.homes.set.description`,
`commands.homes.help-header`. Permission, player-only, usage and number errors use NexusCore's shared messages.

## Sounds

```java
nexus.sounds().play(player, "success");           // named sound from NexusCore config.yml
nexus.sounds().play(player, "block.anvil.use|1|1"); // or a raw sound
```

## Messages

```java
messages.send(player, "home.teleported", Placeholders.of("home", homeName));
Component c = messages.get("home.list-header", Placeholders.of("count", 3), player);
```

`Placeholders.add` inserts plain text (safe for player input). Use `Placeholders.parsed` for trusted formatted
text, or pass a `Component`. `TextFormatter.parse(...)` / `parseItem(...)` convert any config string.

## Database

```java
DatabaseService db = nexus.database();
String homes = db.table("homes");           // -> nexus_homes

db.migrate("homes", List.of(
    Migration.of(1, "create homes", db, d -> List.of(
        "CREATE TABLE IF NOT EXISTS " + homes + " (id " + d.type().autoIncrementPrimaryKey()
            + ", owner CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL)"))
));                                         // blocking: call in onEnable

db.selectAsync("SELECT name FROM " + homes + " WHERE owner = ?", rs -> rs.getString(1), uuid)
  .thenAccept(names -> getServer().getScheduler().runTask(this, () -> show(player, names)));

String upsert = db.type().upsert(homes, List.of("id"), List.of("id", "owner", "name"));
```

Async futures complete on the database thread; hop back to the main thread before touching Bukkit.
Inside `queryAsync`/`runAsync` use the connection you are given: never call `db.select`, `db.update` or another
blocking helper there, because that asks the pool for a second connection and SQLite only has one.

## Player data

```java
nexus.players().get(player).ifPresent(p -> p.playtimeSeconds());
nexus.players().lookup("Notch");            // CompletableFuture<Optional<PlayerRecord>>, offline too
nexus.players().setData(uuid, "kits", "starter-last-claim", String.valueOf(now));

@EventHandler
public void onLoaded(NexusPlayerLoadedEvent e) {
    if (e.isFirstJoin()) { /* first time on the server */ }
}
```

## Teleports

```java
TeleportRequest req = nexus.teleports().defaults().withDelay(config.getInt("teleport-delay", 3)).withReason("home");
nexus.teleports().teleport(player, location, req).thenAccept(result -> {
    if (result == TeleportResult.SUCCESS) messages.send(player, "home.teleported", ...);
});

// e.g. in NexusCombat:
nexus.teleports().registerBlocker((player, dest, request) ->
    tagged(player) ? "<red>You can't teleport in combat." : null);
```

`NexusTeleportEvent` (cancellable, destination changeable) fires right before every Nexus teleport.

## Menus

Menus that wait for the database (history, statistics) show the shared `loading` preset from NexusMenus' menus.yml
while the data is read, and the `empty` preset when there is nothing to show.

All menu classes are in `dev.nexus.menus` (NexusMenus JAR).

```java
MenuTemplate template = MenuTemplate.from(config.getSection("menus.homes"));

class HomesMenu extends PaginatedMenu {
    HomesMenu(Plugin plugin) { super(plugin, template.title(null), template.rows()); }
    protected List<Integer> contentSlots() { return template.slots('.'); }
    protected List<MenuItem> entries() { /* build items */ }
    protected void renderFrame() {
        template.apply(this, placeholders, Map.of("create-home", click -> promptName(click.player())));
    }
}
new HomesMenu(this).open(player);
```

Items: `ItemParser.parse(section, placeholders)` or `ItemBuilder.of(Material.DIAMOND).name("<aqua>Hi").glow(true).build()`.
Clicks and drags in a `Menu` are always cancelled; only the clicked slot's action runs.

```java
MenuTemplate.from(section).configure(menu);       // applies permission: and open-sound: from YAML
new EditMenu(...).parent(this).open(player);      // submenu: the back preset returns to `this`
menu.refresh();                                   // redraw after data changes
NexusMenus.service().refreshMenus(m -> m instanceof HomesMenu);  // redraw every open HomesMenu

ConfirmMenu.builder(plugin)                       // shared yes/no menu (NexusMenus menus.yml menus.confirm)
        .question("Delete home <home>?").placeholders(Placeholders.of("home", name))
        .parent(this)                             // cancel returns here
        .onConfirm(p -> deleteHome(p, name))
        .open(player);
```

Data-driven icons and shared pickers:

```java
// Keep the YAML name/lore but use the home's icon (works for chests, banners, heads...)
ItemStack stack = ItemBuilder.retype(template.item("home-item", ph), home.icon());

// Paginated icon chooser; pass your own section or null for NexusMenus' menus.yml menus.icon-picker
IconPickerMenu.create(plugin, menus.getSection("icon-picker"), current, Placeholders.of("home", name),
        (player, material) -> setIcon(player, material)).parent(this).open(player);

// A command whose first argument is a value instead of a sub-command (/home <name>)
command.fallback(ctx -> teleport(ctx.player(), ctx.arg(0)), (sender, args) -> homeNames(sender));
```

Locations are stored with `StoredLocation.of(location)` / `stored.toLocation()` (null when the world is gone).

NexusHomes and NexusWarps are complete examples of a module: repository + service + `menu/` + `command/` packages,
`config.yml`, `messages.yml`, `menus.yml`, and MockBukkit tests that load NexusCore and the module together.

Follow [DESIGN.md](DESIGN.md): presets for buttons, a back button on every submenu, confirmation for destructive
actions, and single-tap actions so Bedrock players can use every menu.

### Bedrock forms

With `bedrock.forms: true` in NexusMenus, the same `Menu` is shown to Floodgate players as a form: items with an
action become buttons, items without one become text, `ConfirmMenu` becomes a yes/no dialog. Nothing extra is needed
in your menu. Opt a menu out with `menu.bedrockForm(false)` (or admins list its `formId()` in `bedrock.chest-only`).
A form button calls `menu.performClick(player, slot)`, so `MenuClick.event()` is null for form clicks: don't rely on
the inventory event in a click handler, use `click.player()`, `click.isRight()`, `click.isShift()` etc.

## Other services

| Service | Use |
|---|---|
| `permissions().getLimit(player, "nexushomes.limit.", "nexushomes-limit", 3)` | Highest numeric permission / LuckPerms meta |
| `economy().withdraw(player, 100)` | Returns `EconomyResult`; safe without Vault |
| `placeholders().register("homes", (player, params) -> ...)` | Adds `%nexus_homes_<params>%` |
| `chatInput().request(player, "<gray>New name?")` | `CompletableFuture<Optional<String>>` on the main thread |
| `cooldowns().set(uuid, "homes:tp", 5000)` / `remaining(...)` | In-memory cooldowns |
| `cooldowns().setPersistent(uuid, "kits:daily", ms)` | Cooldown stored in the database, survives restarts |
| `audit().record(sender, plugin, "warp.delete", target, details)` | Admin log (`/nexus log`), text masked and clipped |
| `logger(plugin).debug(...)` | Logger whose debug output follows `/nexus debug <plugin>`; masks secrets |
| `database().transaction(conn -> ...)` / `transactionAsync(...)` | Several statements, rolled back together on error (blocking version only off the main thread) |
| `versions().require(plugin, 2)` | Minimum NexusCore API version |
| `placedBlocks().isPlaced(block)` | True for blocks a player placed (no XP/progress for them) |
| `integrations().info("WorldGuard")` | `Optional<IntegrationInfo>`: state (ACTIVE, DISABLED, OUTDATED, MISSING) and version |
| `reloadAll()` | Same as `/nexus reload all` |
| `time().formatSeconds(3700)` / `TimeFormatter.parseSeconds("1h30m")` | Durations using configured unit labels |
| `integrations().isBedrock(uuid)` | Floodgate check |
| `coreMessages()` | Shared texts such as `general.no-permission` |
| `InventoryUtil.count/remove/space/fits/give(inv, item, n)` | All-or-nothing item removal and capacity checks (storage slots only) |
| `EssentialsData.folder(plugin)` / `users(dir)` / `location(section)` | Read EssentialsX userdata and locations for importers (call off the main thread) |
| `economy().provider().fractionalDigits()` | Decimals of the active economy (Vault's value, or NexusEconomy's `currency.decimals`) |
| `ItemSerializer.toBase64(item)` / `fromBase64(text)` | Store items in SQL text columns (Paper's versioned format) |
| `MaterialPatterns.expand(List.of("*_SWORD", "@edible"), log, "categories.weapons")` | Material lists with `*` wildcards and the groups `@blocks`, `@items`, `@edible`, `@records`; unknown entries are logged with the given context. Use this instead of parsing material lists yourself. |
| `time().formatDate(millis)` / `formatDateTime(millis)` | Dates in NexusCore's `formats.date` / `formats.date-time` (for history menus) |

## Using another Nexus plugin's API

Plugins that build on another Nexus plugin add it to `depend` or `softdepend` in `plugin.yml` and get it from the
plugin manager. For example, claims (NexusClaims 1.0.0):

```java
NexusClaims claims = (NexusClaims) Bukkit.getPluginManager().getPlugin("NexusClaims");
Claim c = claims.claims().claimAt(location);                       // null = wilderness
boolean canBuild = claims.claims().canDo(player, location, TrustLevel.BUILD);
boolean pvpAllowed = c == null || c.flag(ClaimFlag.PVP);
List<Claim> owned = claims.claims().claimsOf(player.getUniqueId());
```

Claims live in memory; call these on the main thread.

Another land plugin (or your own protected areas) can stop players claiming over its land with
`ExternalProtection` (Phase 3). NexusClaims registers its WorldGuard and GriefPrevention hooks this way:

```java
claims.claims().addProtection(new ExternalProtection() {
    public String name() { return "MyPlugin"; }
    public String overlap(World world, ChunkPos chunk) {   // main thread, must be fast (no database calls)
        return myAreas.overlaps(world, chunk) ? "arena " + id : null;
    }
});
```

Crate openings are logged by `OpeningLog` in NexusCrates: each opening is inserted as
`PENDING` before the animation and settled to `GIVEN` with a conditional update, so prizes are delivered exactly
once even after a crash. Code that gives crate prizes itself should go through `crates().open(player, crate, location)` so it is
logged and counted in the statistics.

The other plugins work the same way:

```java
CombatService combat = ((NexusCombat) pm.getPlugin("NexusCombat")).combat();
combat.isTagged(uuid); combat.canFight(attacker, victim); combat.tag(player, opponent);

CrateService crates = ((NexusCrates) pm.getPlugin("NexusCrates")).crates();
crates.giveVirtual(uuid, "vote", 1); crates.givePhysical(player, crate, 1); crates.keyCrate(item);

SpawnService spawns = ((NexusSpawn) pm.getPlugin("NexusSpawn")).spawns();
Location to = spawns.target(player); spawns.teleport(player, null, true);

ShopEditor editor = ((NexusShop) pm.getPlugin("NexusShop")).editor();
editor.addItem("tools", "excalibur", item, 1, 500, -1);
```

## Progress events (for Skills, Jobs, Quests and add-ons)

Listen to `NexusProgressEvent` instead of raw Bukkit events:

```java
@EventHandler
void onProgress(NexusProgressEvent e) {
    if (e.type() == ProgressType.BLOCK_BREAK && !e.playerPlaced()) {
        addXp(e.player(), "mining", e.key(), e.amount());   // key = material or entity type name
    }
}
```

Fired at MONITOR priority after the original event, and never for cancelled events, so anything a claim, region or
spawn protection blocked doesn't count. Types: BLOCK_BREAK, BLOCK_PLACE, HARVEST (fully grown crops), MOB_KILL,
PLAYER_KILL, CRAFT (shift-click counts the real amount), FISH, SMELT, ENCHANT, BREED, TAME, CONSUME, DAMAGE_DEALT,
DAMAGE_TAKEN, PROJECTILE_HIT. `e.source()` is the original Bukkit event. `e.playerPlaced()` comes from NexusCore's
placed-block tracker, shared by every plugin.

## Translations

`nexus.messages().load(this, "messages.yml")` also reads `lang/messages_<code>.yml` for the server language
(`language:` in NexusCore) and, with `per-player-language: true`, each player's client language. Use
`messages.send(player, key, ...)` as before; the right language is picked per receiver.

## Config and content files

`nexus.configs().load(plugin, "config.yml")` copies the bundled file and adds new default keys on every load, which
suits settings and messages. For files whose entries players or admins add and delete (kits, quests, crates, shop
items, spawns) use `nexus.configs().loadContent(plugin, "kits.yml")`: the bundled file is only copied when missing,
so deleted entries stay deleted.

## Rewards (shared by Kits, Rewards, Quests and Crates)

`RewardBundle.parse(section, logger)` reads the shared reward format (`items`, `money`, `xp-levels`, `xp`,
`commands`, `player-commands`, `messages`, `broadcast`). `bundle.give(nexus, player, Overflow.DROP | FAIL, placeholders)`
hands it out on the main thread; `fits(player)` checks the items fit together. `RewardItems.parseList/writeList`
read and write item lists, including `serialized:` items saved from an inventory, and
`InventoryUtil.fitsAll(inventory, stacks)` checks several stacks at once.
