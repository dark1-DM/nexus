# NexusCrates

Crates with weighted prizes, key items and virtual keys, three opening animations, a preview menu with chances,
holograms, a full in-game crate editor, opening statistics and crash-safe prize delivery.

Requires **NexusCore**. An economy (Vault) is only needed for money prizes.

## For players

- **Right-click** a crate block with its key to open it. **Left-click** shows the preview: every prize with its rarity
  and chance. Without a key you are told so and pushed back a little.
- `/crate` opens the crates menu: your virtual keys and key items for each crate. Left-click opens a crate (if the server
  allows opening away from the block), right-click previews.
- The prize is picked the moment the crate opens. Closing the animation, logging out or a server restart skips to the
  end and still gives the prize, exactly once. Sneak while opening to skip the animation.
- If the prize's items don't fit, the crate doesn't open and the key is not used.

## Duplicate-reward protection

Every opening is written to the `nexus_crate_openings` table (status `PENDING`) before the animation starts, and
marked `GIVEN` the moment the prize is handed over. The prize is given at most once per opening:

- closing the menu, logging out or `/stop` during the animation gives the prize immediately and marks it given;
- if the server stops hard (crash, `kill -9`) before that, the opening is still `PENDING`, and the player gets the
  prize on their next join (`opening.recover-delay-ticks` after joining, only for openings older than
  `opening.recover-after-seconds`, so one still running on another server sharing the database isn't touched);
- marking an opening `GIVEN` is a conditional database update, so two servers or two joins can never both deliver
  it;
- a player can only run one opening at a time.

## Admin editor

`/crate editor` lists every crate. **Create a crate** asks for an id in chat. Clicking a crate opens its editor:

- **Rename**, **Icon** (item in your hand), **Key mode** and **Animation** (click to cycle), **Preview** (on/off),
  **Permission** (type in chat, `none` to clear), **Get key**, **Statistics**, **Delete** (with confirmation).
- **Prizes**: every prize with its weight and chance. **Add held item** adds an exact copy of the item in your hand
  (weight `editor.default-weight`). Clicking a prize opens its editor: weight −10/−1/+1/+10 or typed, **rarity**
  (cycles through config.yml rarities), **broadcast** on/off, **icon** (item in hand), **rename**, **remove**.

Every change is written to `crates.yml` at once; comments and other crates stay as they were.

## Statistics

`/crate stats` (or the Statistics button) opens the statistics menu: every crate with its number of openings.
Clicking one shows each prize with **how often it was won next to its configured chance**, plus total openings,
unique players and the top openers. From the console `/crate stats [crate]` prints the same in chat. Openings
older than `statistics.keep-days` (default 365, 0 = forever) are removed once a day, off the main thread;
undelivered openings are always kept.

## Crate types

Each crate in `crates.yml` chooses:

| Setting | Values |
|---|---|
| `key-mode` | `physical` (key items), `virtual` (keys stored per player), `any` (key item first, then virtual) |
| `animation` | `roll` (a strip of prizes scrolls and slows down on the winner), `shuffle` (one slot flicks through prizes), `instant` |
| `permission` | node needed to open it, or `""` |
| `preview` | allow the preview menu |
| `hologram` | lines of floating text above each crate block |

Three examples ship: **vote** (any key, roll), **rare** (any key, shuffle) and **legendary** (key items only, roll).

## Commands

| Command | Permission | Description |
|---|---|---|
| `/crate` | `nexuscrates.use` | Crates menu |
| `/crate open <crate>` | `nexuscrates.use` | Open with a key (if `opening.allow-from-menu`) |
| `/crate preview <crate>` | `nexuscrates.use` | Prizes and chances |
| `/crate keys [player]` | `nexuscrates.use` (`admin.keys` for others) | Key counts, also for offline players |
| `/crate givekey <player\|*> <crate> [amount] [physical\|virtual]` | `nexuscrates.admin.keys` | Give keys (virtual keys work for offline players) |
| `/crate takekey <player> <crate> [amount]` | `nexuscrates.admin.keys` | Take virtual keys (never below 0) |
| `/crate create <id>` | `nexuscrates.admin.edit` | New crate with default settings |
| `/crate setblock <crate>` | `nexuscrates.admin.edit` | Turn the block you're looking at into the crate |
| `/crate removeblock` | `nexuscrates.admin.edit` | Turn it back into a normal block |
| `/crate addreward <crate> <id> [weight]` | `nexuscrates.admin.edit` | Add the item in your hand (exact copy) as a prize |
| `/crate removereward <crate> <id>` | `nexuscrates.admin.edit` | Remove a prize |
| `/crate setweight <crate> <id> <weight>` | `nexuscrates.admin.edit` | Change a prize's chance |
| `/crate editor [crate]` | `nexuscrates.admin.edit` | The crate editor menu |
| `/crate delete <crate> confirm` | `nexuscrates.admin.edit` | Delete a crate with its prizes and block locations (players' virtual keys stay saved) |
| `/crate stats [crate]` | `nexuscrates.admin.stats` | Statistics menu (chat from the console) |
| `/crate list` | `nexuscrates.use` | All crates |
| `/crate reload` | `nexuscrates.admin.reload` | Reload everything |

Aliases: `/crates`, `/ncrate`. Crate blocks can't be broken until removed with `/crate removeblock`. Key items can't be
placed or used in crafting.

## crates.yml

```yaml
crates:
  vote:
    name: "<#4F8CFF><bold>Vote Crate"
    icon: CHEST
    key-mode: any
    animation: roll
    permission: ""
    key:
      material: TRIPWIRE_HOOK
      name: "<#4F8CFF><bold>Vote Key"
      glow: true
    hologram: ["<#4F8CFF><bold>Vote Crate", "<gray>Right-click with a key"]
    blocks: ["world,10,64,-20"]
    rewards:
      diamonds:
        name: "<aqua>5 Diamonds"
        weight: 9            # chance = weight / total weight
        rarity: rare         # names in config.yml "rarities"
        broadcast: false     # tell the server
        items: [{ material: DIAMOND, amount: 5 }]
      money:
        name: "<#FFB86B>$500"
        weight: 20
        icon: { material: GOLD_INGOT, name: "<#FFB86B>$500" }
        money: 500
```

Prizes take the same reward keys as kits: `items`, `money`, `xp-levels`, `xp`, `commands`, `player-commands`,
`messages`, `broadcast`. `crates.yml` is a content file: prizes or crates you delete stay deleted after updates.

## Loot vaults

A loot vault is a crate with a per-player limit, usually on a vault block:

```yaml
crates:
  dungeon-vault:
    name: "<gold>Dungeon Vault"
    icon: VAULT
    key-mode: any
    limits:
      once: true             # one opening per player, ever
      # cooldown-minutes: 1440   # instead of once: again after a day
```

Create it with `/crate create dungeon-vault`, add prizes, look at a vault block and use `/crate setblock dungeon-vault`.
Limits are per crate, not per block, and count openings made before the limit was set. `nexuscrates.bypass.limit`
(default: op) ignores them, so test with a normal account.

To hand out keys, add a console command to an event prize (`config.yml` of NexusEvents) or to a boss reward:
`crate givekey %player% dungeon-vault 1 virtual`.

## config.yml

`opening.*` (menu opening, inventory-space rule, sneak to skip, animation speed, knockback, `recover-delay-ticks`,
`recover-after-seconds`), `statistics.keep-days`, `editor.default-weight`, `keys.*` (keys from
anywhere in the inventory, default key type for `givekey`), `holograms.*`, `rarities`, `sounds`, command name and
aliases.

### Holograms

`holograms.provider`: `auto` (default) uses DecentHolograms when it is installed and NexusCrates' own text displays
otherwise; `decentholograms` is the same as `auto`; `builtin` always uses the text displays. DecentHolograms
holograms are named `nexuscrates_<world>_<x>_<y>_<z>`, are never saved to DecentHolograms' files, and are replaced
on `/crate reload` and removed on shutdown, so they never pile up. `holograms.decentholograms-extra-height` (0.6)
lifts them to the same height as the built-in ones. Tested live with DecentHolograms 2.10.2.

## Placeholders

| Placeholder | Value |
|---|---|
| `%nexus_crates_keys_<crate>%` | virtual keys + key items in the inventory |

## Upgrading from 1.0 (Phase 2 and earlier)

Keys are kept; migration 2 adds the `nexus_crate_openings` table. Missing `config.yml`, `messages.yml` and
`menus.yml` keys (including the editor and statistics menus) are added automatically. `crates.yml` is not changed.
Openings from before the update are not in the statistics.

## ExcellentCrates

NexusCrates and ExcellentCrates can run on the same server. NexusCrates loads after ExcellentCrates (soft dependency),
so if both want `/crate`, ExcellentCrates keeps it and Nexus is reached with `/ncrate` (or `/nexuscrates:crate`).
Keys are tagged per plugin, so an ExcellentCrates key never opens a Nexus crate and the other way round. NexusCrates
does not read ExcellentCrates' crate files; to move a crate over, recreate it in `/crate editor`, or copy its prizes into `crates.yml`.

## For developers

```java
NexusCrates crates = (NexusCrates) Bukkit.getPluginManager().getPlugin("NexusCrates");
Crate vote = crates.catalog().get("vote");
crates.crates().giveVirtual(uuid, "vote", 3);          // completes on the main thread with the new amount
crates.crates().givePhysical(player, vote, 1);
crates.crates().keyCrate(itemStack);                   // crate id of a key item, or null
crates.crates().open(player, vote, null);              // STARTED, PENDING, NO_KEY, INVENTORY_FULL...
```
