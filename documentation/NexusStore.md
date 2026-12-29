# NexusStore

A store paid in **coins**, a premium currency that is kept apart from normal money. It sells ranks, crate keys, items
and anything a console command can do. Owners build the catalogue in game. Requires **NexusCore** and **NexusMenus**;
the coins themselves come from **NexusEconomy** (or any plugin that registers a currency with NexusCore).

## Installing

1. Put `NexusStore-<version>.jar` in `plugins/` next to NexusCore, NexusMenus and NexusEconomy and restart.
2. NexusEconomy's `config.yml` defines the currency under `currencies:` (`coins` is in the default file). If you
   updated an existing server, add it by hand, see [NexusEconomy](NexusEconomy.md). A different currency id can be set
   in the store's `config.yml` (`currency:`).
3. Until that currency exists the store stays closed and the console says why.

Purchases are written to the `store_purchases` table. `log-purchases: false` keeps them out of `/store history` and
`/store log` and stores no product name or price; a row per purchase is still written so per-player limits hold.

## For players

- `/store` (`/coinstore`, `/cstore`) opens the main menu with one button per category and your balance.
- A category lists its products with price, a purchase limit if there is one, and whether you can afford them.
- Clicking a product opens a confirmation with the product and its price. Nothing is charged before you confirm.
  Purchases below `confirm-above` skip the confirmation (the default asks every time).
- Items are delivered straight to your inventory. A product with an item is refused, without charging, when it does
  not fit. If the delivery still fails, the coins are given back (`refund-on-failure`).
- `/coins` shows your balance. `/store history` lists your latest purchases.
- Every click is a normal left click, so Bedrock players can use all of it.

## For owners

`/store editor` (permission `nexusstore.admin.edit`) opens the same menus in edit mode.

- **Main menu:** *New category* asks for an id in chat. Click a category to edit its products.
- **Category:** *New product* asks for an id and a price. The item in your hand becomes the icon and the item that is
  given. *Category icon* uses the item in your hand. *Delete category* asks first.
- **Product:** name, price, purchase limit per player, permission needed to see it, description lines, commands to
  run after payment, a message for the buyer, icon, and the given item (use the item in your hand, or remove it).
  *Preview* shows the product as a player sees it. *Delete* asks first. Every change is saved to `store.yml` at once.

Typing `clear` removes all description lines or commands. `none` removes a permission or message.

### Selling a rank or role

Give the product a command. `{player}` and `{uuid}` are replaced:

```yaml
vip:
  name: "<#FFB86B><bold>VIP</bold>"
  price: 500
  limit: 1
  commands:
    - "perms user {player} parent add vip"
```

For a timed rank use `perms user {player} parent addtemp vip 30d`. Crate keys work the same way
(`crate givekey {player} starter 1`). The commands run as the console after the coins were taken.

### store.yml

The format is described at the top of the file. A product has `name`, `icon`, `price`, `description`, `permission`,
`limit` (0 = unlimited), `item` (an exact item, written by the editor), `amount`, `commands` and `message`. The file is
read as content: entries you delete stay deleted after an update.

## Commands

| Command | Permission | What it does |
|---|---|---|
| `/store` | `nexusstore.use` | Opens the store. |
| `/store open <category>` | `nexusstore.use` | Opens a category. |
| `/store history` | `nexusstore.history` | Your latest purchases. |
| `/store editor` | `nexusstore.admin.edit` | Edit categories and products. |
| `/store addcategory <id> [icon]` | `nexusstore.admin.edit` | Adds a category. |
| `/store removecategory <id>` | `nexusstore.admin.edit` | Removes a category and its products. |
| `/store addproduct <category> <id> <price>` | `nexusstore.admin.edit` | Adds a product; the item in your hand is its icon and what is given. |
| `/store removeproduct <category> <id>` | `nexusstore.admin.edit` | Removes a product. |
| `/store setprice <category> <id> <price>` | `nexusstore.admin.edit` | Changes a price. |
| `/store list` | `nexusstore.admin.edit` | Lists categories. |
| `/store log [player] [count]` | `nexusstore.admin.log` | Latest purchases of everyone or one player (at most 50). |
| `/store reload` | `nexusstore.admin.reload` | Reloads config, store.yml, menus and messages. |
| `/coins [player]` | `nexusstore.coins` | Your balance (other players with `nexusstore.admin.coins`). |
| `/coins give\|take\|set <player> <amount>` | `nexusstore.admin.coins` | Changes a balance; written to the admin log. |

`/nexus reload store` also reloads it. Names and aliases are in `config.yml` under `commands`. The dashboard
(`/nexus admin`) has a Coin store tile and the economy section gives and takes coins.

## Permissions

See [PERMISSIONS.md](PERMISSIONS.md#nexusstore).

## Placeholders

`%nexus_store_balance%` (the player's coins), `%nexus_store_categories%`, `%nexus_store_products%`.

## Status

Tests: 12 unit tests (buying, limits, permissions, full inventory, closed currency, the editor and its reload, the menu
flow through the confirmation, history, chat prompts of the product editor, `/coins`). The results of the live run on
Paper are in the release report. Not tested: Bedrock forms, MySQL with several servers sharing one currency, a
currency plugin other than NexusEconomy.

Not built: selling for real money (payment providers), gifting products to other players, sales or discount codes.
