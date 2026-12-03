# NexusAuction

A player auction house with a full GUI. Requires **NexusCore**, plus **Vault** and an economy plugin.

## Installing

Put `NexusAuction-1.0.0.jar` in `plugins/` next to `NexusCore-1.0.0.jar` and restart. It creates
`plugins/NexusAuction/config.yml`, `menus.yml` and `messages.yml`. Listings, sales and the history are stored in
`nexus_auction_listings` in the shared Nexus database (SQLite or MySQL); items are saved in Paper's versioned item format, so they keep all
their data (enchantments, names, shulker contents) and survive Minecraft updates.

## For players

- `/ah` opens the **auction house**: listings with price, seller and time left, plus buttons for
  **Sort** (newest, lowest price, highest price, ending soon), **Search** (type in chat, matches item or seller),
  **Clear search**, **My listings**, **Collection box** and **Sell item in hand** (type the price in chat).
- Clicking someone else's listing opens a confirmation showing the item; confirming buys it.
  Clicking your own listing asks whether to cancel it.
- **Categories**: the category button cycles through Weapons, Armor, Tools, Enchanting & potions, Ores & resources,
  Food & farming, Blocks and Other (all configurable in config.yml); `/ah category <id>` opens one directly.
- **History** (`/ah history`): everything you sold, bought, cancelled or had returned, newest first, with price,
  tax, buyer or seller and date. **Recent sales** (`/ah sales [item]`) shows what items actually sold for.
- **Collection box**: expired listings, and cancelled ones that didn't fit in your inventory, wait here.
  Click an item to claim it or use **Claim all**.
- Sellers get the money right away, even while offline (minus the sales tax), and are told when they next join.
- Prices can be typed as `250`, `1.5k`, `2m` or `1b`.

## Safety (duplication and two buyers at once)

- Every change that moves an item or money (list, buy, cancel, expire, staff removal, claim from the box) is first
  written to the database as a **conditional update inside a transaction** ("set SOLD where id = ? and status =
  ACTIVE"). Only when the database confirms that exactly this change happened does the item or money move. This
  also holds when two servers share one MySQL database.
- While a change is being written the listing is marked busy, so it can't be bought, cancelled or claimed a second
  time in the meantime.
- The buyer is charged before the sale is recorded and refunded automatically when the sale can't be recorded
  (someone else was faster, the listing expired, the database failed). A lost race never costs anything.
- The buyer must have room for the item before anything is charged; items that don't fit go to the collection box.
- Database work runs off the main thread; menus and messages update when it finishes.
- Tested live with two players confirming the same listing at the same moment: one got the item and paid, the other
  kept their money, the seller was paid once.

## Moderation

- `/ah admin [search]` opens the **moderation view**: every listing with seller and id; clicking one removes it
  (with confirmation). The item goes back to the seller's collection box and the seller is told (now, or when they
  next join).
- `/ah cancel <id> [reason]` removes one listing, `/ah purge <player> [reason]` removes all of a player's listings.
  Both work from the console.
- Every staff removal is written to NexusCore's admin log (`/nexus log`) with the reason, and shows as "Removed by
  staff" in the seller's history.

## Commands

| Command | Aliases | Permission | What it does |
|---|---|---|---|
| `/ah` | `/auction`, `/auctionhouse`, `/nah` | `nexusauction.use` | Opens the auction house (console: help). |
| `/ah sell <price> [amount]` | `list`, `add` | `nexusauction.sell` | Lists the item in your hand (whole stack, or `amount`). |
| `/ah search <text>` | `find` | `nexusauction.use` | Opens the auction house filtered by item or seller. |
| `/ah category <id>` | `cat` | `nexusauction.use` | Opens the auction house showing one category. |
| `/ah history [player]` | `transactions`, `log` | `nexusauction.use` (+ `admin.manage` for others) | Your sales, purchases and returns. |
| `/ah sales [item]` | `recent`, `pricecheck` | `nexusauction.use` | Recent sales on the server, optionally for one item. |
| `/ah listings [player]` | `mine`, `my` | `nexusauction.use` (+ `admin.manage` for others) | Your (or a player's) active listings. |
| `/ah collect` | `claim`, `box` | `nexusauction.use` | Opens your collection box. |
| `/ah cancel <id> [reason]` | `remove` | own listings, or `nexusauction.admin.manage` | Cancels a listing (works from the console). |
| `/ah admin [search]` | `moderate`, `mod` | `nexusauction.admin.manage` | Moderation view of every listing. |
| `/ah purge <player> [reason]` | | `nexusauction.admin.manage` | Removes all of a player's listings. |
| `/ah info <id>` | | `nexusauction.use` | Shows a listing in chat. |
| `/ah reload` | | `nexusauction.admin.reload` | Reloads config, menus and messages. |

Listing ids are the 8-character ids shown to admins in the item lore and tab-completed by `/ah cancel`.
`/nexus reload auction` also reloads it.

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusauction.player` | everyone | `use`, `buy`, `sell`. |
| `nexusauction.use` / `.buy` / `.sell` | everyone | Browse and collect, buy, list items. |
| `nexusauction.limit.<n>` / `.unlimited` | – | Active listing limit (meta: `nexusauction-limit`). |
| `nexusauction.admin` | op | Every node below. |
| `nexusauction.admin.manage` | op | Moderation view, remove/purge any listing, see any player's listings and history. |
| `nexusauction.admin.reload` | op | `/ah reload`. |
| `nexusauction.bypass.fee` / `.blacklist` | op | No listing fee; list blacklisted items. |

## config.yml

```yaml
listings:
  duration: "2d"              # 12h, 2d, 1w ...
  default-limit: 5
  min-price: 1
  max-price: 1000000000
  blacklist: [BEDROCK, BARRIER, COMMAND_BLOCK, STRUCTURE_BLOCK, SPAWNER]
  allow-damaged-items: true
  broadcast-new: false
  expiry-check-seconds: 30
fees:
  listing-fee-percent: 0      # charged when listing, not refunded on cancel
  listing-fee-minimum: 0
  sales-tax-percent: 5        # taken from the seller's money
history:
  size: 90                    # rows in the history and recent-sales menus
categories:                   # first match wins; "All" is always there
  weapons:
    name: "<#FF5C7A>Weapons"
    icon: DIAMOND_SWORD
    match: ["*_SWORD", BOW, CROSSBOW, TRIDENT, MACE, ...]   # material names, * wildcards, @blocks @items @edible @records
  # armor, tools, enchanting, resources, food, blocks, other (match: ["*"]) ...
menu:
  default-sort: newest        # newest | cheapest | priciest | ending
commands:
  auction: { enabled: true, name: "ah", aliases: ["auction", "auctionhouse", "nah"] }
```

## Menus (`menus.yml`)

- `browse`: plugin actions `cycle-sort`, `cycle-category`, `search`, `clear-search`, `my-listings`, `collection`,
  `history`, `sell-item`. `K` shows the chosen category's icon.
- `moderation`: the staff view (`/ah admin`), same actions as browse.
- `history`: your history and recent sales.
  Listings show the real item with `listing-lines` plus `buy-lines`, `own-lines` and (for admins) `admin-lines`.
- `listings`: a seller's listings (`listing-lines`); clicking asks to cancel.
- `collection`: plugin action `claim-all`; items show `return-lines` (`<reason>`).
- Listing placeholders: `<id> <item> <amount> <price> <tax> <fee> <seller> <buyer> <category> <time_left> <date>
  <removed_by>`.

## Upgrading from 1.0 (Phase 2 and earlier)

The database is upgraded automatically (migration 2 adds the `fee`, `tax` and `removed_by` columns and history
indexes; existing listings are kept). Missing keys are added to your
`menus.yml` (the new `moderation` and `history` menus and the new button definitions), but your existing `layout`
lines are kept as they are, so the category icon (`K`), category button and History (`H`) buttons only show in the browse menu once you
add their letters to its layout, or delete `menus.yml` so a fresh one is written. New `config.yml` keys (`history`, `categories`) are added
automatically.

## PlaceholderAPI

| Placeholder | Value |
|---|---|
| `%nexus_auction_active%` | Active listings on the server |
| `%nexus_auction_listings%` | The player's active listings |
| `%nexus_auction_limit%` | The player's listing limit |
| `%nexus_auction_collect%` | Items waiting in the player's collection box |
