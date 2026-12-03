# NexusKits

Kits with cooldowns, one-time kits, timed kits, prices, permissions, first-join kits, a preview menu, an in-game
kit editor and an EssentialsX kit import.

Requires **NexusCore**. An economy (Vault) is only needed for kits with a `cost`.

## For players

- `/kit` opens the kits menu. Each kit shows whether it is ready, on cooldown (with the time left), already claimed
  (one-time kits) or locked.
- Clicking a kit opens its preview: the items (they can't be taken), money, experience and a **Claim kit** button.
  With `menu.click-action: claim` a click claims straight away and right/shift-click previews. Bedrock players
  always get the preview, which has the claim button.
- `/kit <name>` claims a kit directly.

## Kit editor (staff)

`/kit editor` lists every kit with its items, cooldown, price, permission and flags. **New kit** asks for an id in
chat (the item in your hand becomes the icon). Clicking a kit (or `/kit edit <kit>`) opens its editor:

| Button | What it does |
|---|---|
| Edit items | Opens a chest with the kit's items. Move items in and out like a normal chest; closing it saves. Money, XP and commands of the kit are kept. |
| Display name, Description | Typed in chat (MiniMessage colours; description lines separated by `\|`, `clear` empties it). |
| Icon | Icon picker. |
| Cooldown | `30m`, `12h`, `7d`, `0` for none. |
| Price | `0` = free. |
| Permission | A node, `default` (`nexuskits.kit.<id>`) or `none` (everyone). |
| One time / First-join kit | Toggles. |
| Available from / until | Timed kits (see below), `none` removes the date. |
| Preview | The kit as players see it. |
| Delete kit | Asks first. |

Every change is written to kits.yml at once (no reload needed). If a kit is deleted while someone has its item chest
open, the items go back to that person instead of being lost. Open chests are saved when the server stops.

## Timed kits

`available-from` and `available-until` (`2026-12-24` or `2026-12-24 18:00`) make a kit claimable only in that
window, for events and holidays. A plain end date includes that whole day. Times use `kits.time-zone` from
config.yml (`server` = the server's zone, or e.g. `Europe/Amsterdam`). Outside the window the menu shows when the
kit starts (or that it ended), claiming says so, and first-join kits outside their window aren't given.
`nexuskits.bypass.schedule` claims them anyway. A date that can't be read is ignored with a console warning.

## Importing from EssentialsX

`/kit import essentials` copies the kits from `plugins/Essentials/kits.yml` (or the `kits:` section of Essentials'
config.yml on old versions) into kits.yml:

- `delay` becomes the cooldown, `-1` (once) a one-time kit.
- Each kit keeps the permission `essentials.kits.<name>`, so players keep their access.
- Items: `/createkit` lines (`slot:0 iron_sword 1 sharpness:3`), serialized `@...` items, Minecraft names and
  Essentials' own aliases (`dpickaxe`, `stonesword`, read from Essentials' items.json and custom_items.yml), with
  `name:`, `lore:`, enchantments (also short names like `sharp`, `eff`, `unb`), `unbreakable:` and leather `color:`.
- `/command` lines become console commands (`{USERNAME}` becomes `{player}`), `$100` becomes money.
- Numeric item ids can't be read and are listed. Item details that aren't supported (firework effects, book pages,
  player-head owners, potion data) are listed too; the item itself is imported without them.
- Kits whose id already exists in NexusKits are skipped; add `overwrite` to replace them.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/kit` | `nexuskits.use` | Kits menu |
| `/kit <kit>` or `/kit claim <kit>` | `nexuskits.use` + the kit's permission | Claim a kit |
| `/kit preview <kit>` | `nexuskits.use` | Preview a kit |
| `/kit list` | `nexuskits.use` | Kits in chat with their status (console shows permissions) |
| `/kit give <player> <kit>` | `nexuskits.admin.give` | Give a kit ignoring permission, cooldown and price |
| `/kit editor` | `nexuskits.admin.edit` | In-game kit editor |
| `/kit edit <kit>` | `nexuskits.admin.edit` | Edit one kit |
| `/kit import essentials [overwrite]` | `nexuskits.admin.import` | Copy EssentialsX kits |
| `/kit create <id>` | `nexuskits.admin.edit` | Save your whole inventory as a new kit (exact items, names, enchantments) |
| `/kit setitems <kit>` | `nexuskits.admin.edit` | Replace a kit's items with your inventory |
| `/kit setcooldown <kit> <time>` | `nexuskits.admin.edit` | e.g. `30m`, `12h`, `7d`, `0` |
| `/kit delete <kit>` | `nexuskits.admin.edit` | Remove a kit from kits.yml |
| `/kit reset <player> [kit]` | `nexuskits.admin.reset` | Clear cooldowns (one kit or all), online or offline |
| `/kit reload` | `nexuskits.admin.reload` | Reload config, kits, menus and messages |

The command name and aliases (`kits`, `nkit`) are set in `config.yml`. Everything tab-completes.

## Permissions

| Node | Default | |
|---|---|---|
| `nexuskits.use` | everyone | `/kit` and the menus |
| `nexuskits.kit.<id>` | op (`nexuskits.kit.*`) | Claim that kit. A kit can set its own node with `permission:`, or `""` for everyone |
| `nexuskits.bypass.cooldown` | op | Ignore cooldowns and the one-time rule |
| `nexuskits.bypass.cost` | op | Free kits |
| `nexuskits.bypass.schedule` | op | Claim timed kits outside their window |
| `nexuskits.admin` | op | give, edit (incl. the editor), reset, reload, import |
| `nexuskits.admin.import` | op | `/kit import essentials` |

## kits.yml

```yaml
kits:
  daily:
    name: "<#4F8CFF><bold>Daily"
    icon: COOKED_BEEF
    description: ["<gray>Food, once a day."]
    permission: ""            # everyone
    cooldown-seconds: 86400
    one-time: false
    cost: 0
    first-join: false
    order: 2
    available-from: ""        # timed kit: "2026-12-24" or "2026-12-24 18:00"
    available-until: ""       # a plain date includes that whole day
    rewards:
      items:
        - { material: COOKED_BEEF, amount: 16 }
        - { material: IRON_PICKAXE, enchantments: { efficiency: 2 }, name: "<aqua>Miner" }
      money: 0
      xp-levels: 0
      commands: []            # console, {player} is replaced
```

The `rewards` format is shared with NexusRewards, NexusQuests and NexusCrates (see the developer guide).
Kits made with `/kit create` store their items as `serialized:` entries in Paper's own format, so custom names,
lore, enchantments and other data come back exactly.

`config.yml`: `kits.time-zone` (timed kits), `kits.when-inventory-full` is `refuse` (nothing is given and no cooldown starts) or `drop`;
`menu.show-locked-kits` hides kits a player can't use from the menu, `/kit list` and tab completion.

## Storage

Table `nexus_kit_claims` (player, kit, last claim, number of claims). A player's data is loaded when they join.

## Menus

`kits`, `preview`, `editor`, `edit-kit` and `icon-picker` in menus.yml. Status lines exist for `available`,
`cooldown`, `claimed`, `locked`, `loading`, `not_started` and `ended`. Extra kit placeholders: `<available_from>`,
`<available_until>`, `<starts_in>`, `<ends_in>`, `<permission>`, `<one_time>`, `<first_join>`, `<item_count>`.
On a server upgraded from Phase 1 the new menus and status lines are added to your menus.yml automatically.

## Placeholders

`%nexus_kits_available%` (kits ready now), `%nexus_kits_cooldown_<kit>%` (time left or "ready").
