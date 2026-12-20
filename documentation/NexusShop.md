# NexusShop

A server shop with categories, buying and selling through a GUI. Requires **NexusCore**, plus **Vault** and an
economy plugin (EssentialsX, CMI, …). Without an economy the shop opens but buying and selling are refused with a
clear message, and the console warns at start-up.

## Installing

Put `NexusShop-1.0.0.jar` in `plugins/` next to `NexusCore-1.0.0.jar` and restart. It creates
`plugins/NexusShop/config.yml`, `shop.yml` (categories and prices), `menus.yml` and `messages.yml`. Every purchase
and sale is logged to the `nexus_shop_log` table (turn off with `log-transactions: false`).

## For players

- `/shop` opens the main menu: one button per category, your balance, and **Sell all** (shows the total and asks
  for confirmation).
- A category lists its items with buy and sell prices. Clicking an item opens the **quantity menu**: −64/−16/−1 and
  +1/+16/+64 buttons, then **Buy**, **Sell** or **Sell all of this item**. Buttons that don't apply are hidden.
- Java shortcuts (`menu.quick-actions`): right-click an item to sell one unit, shift+right-click to sell all of it.
  Bedrock players use the quantity menu, which does everything with single taps.
- Prices are per **unit**: e.g. 16 cobblestone per unit. The shop only buys items that match exactly (same name,
  enchantments, damage), so renamed or damaged items are never bought by mistake.
- Purchases need room in your inventory first: you are never charged for items that wouldn't fit.
- Items with **limited stock** show their stock and when it refills and, with a personal limit, how many more you can buy. Sold-out items
  and reached limits are refused with a message saying when the stock refills.
- Purchases costing `confirm.buy-above` or more (default 1,000) open a **confirmation** showing the item, amount and
  total before any money is taken. Selling everything (`Sell all`) also asks first.

## Commands

| Command | Aliases | Permission | What it does |
|---|---|---|---|
| `/shop` | `/nshop`, `/market` | `nexusshop.use` | Opens the shop (console: help). |
| `/shop <category>` / `/shop open <category>` | | `nexusshop.use` | Opens a category directly. |
| `/shop sellall` | | `nexusshop.sell` | Sells everything the shop buys. |
| `/shop list` | | `nexusshop.admin.list` | Lists categories (works from the console). |
| `/shop reload` | | `nexusshop.admin.reload` | Reloads config, shop.yml, menus and messages. |
| `/shop editor` | `edit` | `nexusshop.admin.edit` | The admin editor (see below). |
| `/shop additem <category> <id> <buy\|off> <sell\|off>` | | `nexusshop.admin.edit` | Adds the item in your hand; its stack size is the units per sale. |
| `/shop setprice <category> <id> <buy\|off> <sell\|off>` | | `nexusshop.admin.edit` | Changes prices. |
| `/shop removeitem <category> <id>` | | `nexusshop.admin.edit` | Removes an item. |
| `/shop addcategory <id> [icon]` | | `nexusshop.admin.edit` | Adds an empty category. |
| `/shop removecategory <id>` | | `nexusshop.admin.edit` | Removes a category and its items. |
| `/shop restock <all\|category\|category item>` | | `nexusshop.admin.edit` | Refills stock now (written to the admin log). |
| `/shop log [player] [count]` | `transactions` | `nexusshop.admin.log` | The last purchases and sales (default 10, at most 100), from the console too. |
| `/sell` / `/sell hand` | `/nsell` | `nexusshop.sell` | Sells the item stack in your hand (whole units). |
| `/sell all` | `inventory`, `inv` | `nexusshop.sell` | Sells everything the shop buys. |
| `/worth` | `/price` | `nexusshop.worth` | Shows what the item in your hand sells for. |

`/nexus reload shop` also reloads it. Names and aliases are in `config.yml` under `commands`.

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusshop.player` | everyone | `use`, `buy`, `sell`, `worth`. |
| `nexusshop.use` / `.buy` / `.sell` / `.worth` | everyone | Open the shop, buy, sell, check prices. |
| `nexusshop.admin` | op | `admin.reload`, `admin.list`, `admin.edit` (the editor, restock) and `admin.log`. |
| `nexusshop.admin.log` | op | `/shop log`: the transaction log. |
| any node you set as `permission:` in shop.yml | – | Restricts a category or a single item. |

## Admin editor

`/shop editor` opens the shop with every category (also restricted ones). In the editor:

- Click a category to edit its items. **Shift+right-click** a category to use the item in your hand as its icon.
- Click an item to open its editor: **buy price** and **sell price** (click, then type the price in chat, or `off`),
  **units per sale** (left-click +1, right-click -1, shift for 16), **stock**, **restock time**, **per-player buy
  limit** and **per-player sell limit** (typed in chat, `off` removes the limit) and **delete** (asks to confirm).
- **Add held item** (bottom middle) adds the item in your hand. You type the buy and sell price in chat.

Items with a custom name, lore, enchantments or other data are saved exactly (`serialized:` in shop.yml) and only
match that exact item when players sell. Plain items are saved as `material:`. Every change is written to shop.yml
straight away; other entries and comments stay as they were, and items you delete stay deleted after updates.

## shop.yml

```yaml
categories:
  minerals:                       # id, used by /shop minerals
    name: "<#7F5AF0>Ores & Minerals"
    icon: DIAMOND
    slot: 22                      # main-menu slot (leave out = next free '.' slot)
    permission: ""                # optional: needed to see and use the category
    description: ["<gray>Sell what you mine"]
    items:
      iron:
        material: IRON_INGOT
        amount: 8                 # items per unit; prices are per unit
        buy: 80                   # leave out (or -1) = can't be bought
        sell: 24                  # leave out (or -1) = can't be sold
      starter_pick:
        item:                     # a full custom item instead of `material`
          material: IRON_PICKAXE
          name: "<gradient:#7F5AF0:#4F8CFF>Starter Pickaxe"
          lore: ["<gray>A trusty first pickaxe"]
          # custom-model-data, item-model, glow ... (same options as menu items)
        buy: 150
  special:
    items:
      elytra:
        material: ELYTRA
        buy: 25000
        stock:                    # optional; every key is optional, -1 / leave out = no limit
          amount: 3               # units the whole server can buy per restock period
          restock: 7d             # period length; "never" = only /shop restock refills
          per-player: 1           # units one player can buy per period
          per-player-sell: -1     # units one player can sell per period
          sell-adds-stock: false  # units players sell go back into the stock
```

Restock periods are fixed windows counted from midnight in the server's time zone, so `1d` refills every night
at 00:00 and `7d` once a week. The stock and per-player counts are kept in the `nexus_shop_stock` and
`nexus_shop_limits` tables, survive restarts and are written off the main thread.

The default file has 5 categories and 49 items. Invalid entries are skipped with a console warning naming
the path, and a warning is logged when an item's sell price is higher than its buy price.

## Dynamic prices and sell limits

`dynamic-pricing.enabled` is on by default: every unit sold lowers the price of that item by `step` (0.2 %) and every
unit bought raises it, within `min` and `max` (0.5 to 2.0 times the base price). The price recovers toward the base
price at `recovery` per hour. Items with `stock.per-player-sell` (diamonds and emeralds by default: 32 a day each) can
only be sold a limited amount per player per `restock` period, so one player cannot flood the market. Turn the
pricing off with `dynamic-pricing.enabled: false`.

## config.yml

```yaml
log-transactions: true
confirm:
  buy-above: 1000         # purchases costing this much or more ask for confirmation (0 = never)
menu:
  quick-actions: true     # right-click / shift+right-click selling for Java players
  max-units: 2304         # highest amount in the quantity menu
commands:
  shop: { enabled: true, name: "shop", aliases: ["nshop", "market"] }
  sell: { enabled: true, name: "sell", aliases: ["nsell"] }
  worth: { enabled: true, name: "worth", aliases: ["price"] }
```

## Menus (`menus.yml`)

- `main`: plugin action `sell-all`; `category-item` is the template for category buttons (`<category>`, `<items>`).
- `category`: `item-entry` plus `buy-lines`, `sell-lines` and `hint-lines` (only the lines that apply are added).
- `category` items also get `stock-lines` when the item has stock or a personal limit (`<stock> <stock_max>
  <buy_left> <sell_left> <restock>`); the same placeholders work in `transaction`.
- Purchase confirmations use the shared NexusMenus confirm menu.
- `transaction`: any button with `action: change:<n>` adds or removes units; plugin actions `buy`, `sell`,
  `sell-all`. Placeholders: `<item> <unit> <units> <amount> <owned> <buy> <sell> <total_buy> <total_sell> <balance>`.

## PlaceholderAPI

| Placeholder | Value |
|---|---|
| `%nexus_shop_categories%` | Number of categories |
| `%nexus_shop_items%` | Number of items |
| `%nexus_shop_worth_hand%` | What the item in hand sells for |

## Upgrading from 1.0 (Phase 2 and earlier)

Nothing is lost: the new `nexus_shop_stock` and `nexus_shop_limits` tables are created automatically and new
`config.yml`/`menus.yml` keys are added. `shop.yml` is your content and is **never** changed on update, so the new
default stock on the Elytra and Totem (in the default *Special* category) only appears on fresh installs. Add
`stock:` sections to your own items to use stock limits. The editor's new stock buttons appear once you add their
letters to the `item-editor` layout in `menus.yml` (or delete `menus.yml` so a fresh one is written).
