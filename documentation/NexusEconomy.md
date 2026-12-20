# NexusEconomy

Balances, payments, transaction history, a richest-players ranking and an economy menu. Requires **NexusCore** and
**NexusMenus**. Works with or without Vault, and next to another economy plugin such as EssentialsX.

## Installing

Put `NexusEconomy-1.0.0.jar` in `plugins/` next to `NexusCore` and `NexusMenus` and restart. It creates
`plugins/NexusEconomy/config.yml`, `messages.yml` and `menus.yml`, and two tables in the shared Nexus database:
`nexus_economy_accounts` (one row per player) and `nexus_economy_transactions` (the history).

## Which money is used (`provider`)

NexusEconomy never forces a server onto its own balances. `provider` in config.yml decides (restart after a change):

| `provider` | Another economy plugin installed (EssentialsX, CMI...) | No other economy plugin |
|---|---|---|
| `auto` (default) | The other plugin keeps the money. `/balance`, `/pay`, `/eco` and the menu work with its balances and NexusEconomy still records the history. | NexusEconomy holds the money and registers with Vault, so every Vault plugin uses it. |
| `nexus` | NexusEconomy holds the money and registers with Vault at the highest priority, so Vault plugins use it. A warning reminds you to import balances and turn the other economy off. | Same as `auto`. |
| `external` | Always the other plugin's money; NexusEconomy never registers its own balances. | No money until an economy plugin is installed. |

Without Vault, NexusEconomy gives money to the Nexus plugins directly (shop, kits, warps, auction...).
`/eco status` shows what is in use. **VaultUnlocked** works through its Vault-compatible API (tested on 2.20.3).

The ranking (`/baltop`, the Richest players menu, the `top_<n>` placeholders) needs NexusEconomy's own balances.
In `auto` mode next to EssentialsX it says so instead of showing a list that could be wrong.

### Moving from EssentialsX (or another Vault economy)

1. Set `provider: nexus` and restart.
2. Run `/eco import essentials` (reads `plugins/Essentials/userdata/*.yml`, off the main thread) or
   `/eco import vault` (asks the other Vault economy for every known player, 50 per tick).
3. Turn off the other plugin's economy (for EssentialsX, remove or disable its economy commands if you like).

An import never lowers money earned since: accounts that already hold a NexusEconomy balance different from the
starting balance are skipped unless you add `overwrite`. Every import is written to the admin log and to each
player's history ("imported from EssentialsX"). The Essentials files are only read, never changed.

## Coins

`currencies:` in `config.yml` defines extra currencies next to the main money. The default file defines `coins`, the
premium currency [NexusStore](NexusStore.md) sells for. Balances are kept in the same database; staff change them with
`/eco currency coins give|take|set <player> <amount>` or `/coins give|take|set` from NexusStore. Servers that already
had a `config.yml` keep their `currencies: {}`: add the `coins` block from the new default file by hand.

## For players

- `/balance` (`/bal`, `/money`) shows your balance; `/balance <player>` someone else's (permission).
- `/pay <player> <amount>` sends money. Amounts accept `1,250.50`, and `1.5k`, `2m`, `1b` when
  `currency.allow-suffixes` is on. Payments above `pay.confirm-above` ask for confirmation in chat, and the
  balance is checked again when you confirm. Offline players can be paid when `pay.allow-offline` is on.
- `/baltop [page]` lists the richest players with your rank.
- `/eco` opens the **economy menu**: your balance, Pay a player (pick a head, type the amount), Transaction history
  (newest first, money in green and out red), Richest players and, for staff, Manage accounts.

## For staff

- `/eco give|take|set <player> <amount>` and `/eco reset <player>` (back to the starting balance). They work from
  the console and for offline players, and are recorded in the admin log (`/nexus log`).
- `/eco manage <player>` opens the account menu: balance, give, take, set (typed in chat) and history.
- **Alerts:** a single transaction of `alerts.large-transaction` or more, or a player receiving more than
  `alerts.income-per-minute` within a minute, is written to the admin log and shown to online players with
  `nexuseconomy.admin.alerts`.
- `/eco history <player> [page]` shows anyone's transactions in chat.

## Safety

- All balances are kept in memory under one lock: a transfer takes from one account and adds to the other in a
  single step, so two payments at the same moment can never create or lose money.
- Balances are stored as whole numbers of 1/10,000 of a unit (no rounding drift). Amounts are rounded to
  `currency.decimals` (0 to 4).
- Changes are written to the database in batches `save-delay-ticks` after they happen, off the main thread, and
  everything left is written when the server stops.
- `max-balance` caps every balance (default 100 billion; the highest supported amount is 900 billion).
- Negative, zero, `NaN`, `Infinity` and scientific-notation amounts are refused.
- History older than `history.retention-days` is deleted a minute after startup and then once a day, off the main thread.

## Commands

| Command | Aliases | Permission | What it does |
|---|---|---|---|
| `/balance [player]` | `/bal`, `/money` | `nexuseconomy.balance` (`.others` for another player) | Shows a balance. |
| `/pay <player> <amount>` | | `nexuseconomy.pay` | Pays a player. |
| `/baltop [page]` | `/balancetop`, `/moneytop` | `nexuseconomy.baltop` | Richest players. |
| `/eco` / `/eco menu` | `/economy`, `/neco` | `nexuseconomy.menu` | Opens the economy menu. |
| `/eco history [player] [page]` | `log`, `transactions` | `nexuseconomy.history` (`.others`) | Transaction history (menu, or chat with a page/player). |
| `/eco give <player> <amount>` | | `nexuseconomy.admin.give` | Adds money. |
| `/eco take <player> <amount>` | | `nexuseconomy.admin.take` | Removes money (refused when the player has less). |
| `/eco set <player> <amount>` | | `nexuseconomy.admin.set` | Sets a balance. |
| `/eco reset <player>` | | `nexuseconomy.admin.set` | Back to the starting balance. |
| `/eco manage <player>` | `account` | `nexuseconomy.admin.set` | Staff account menu. |
| `/eco import <essentials\|vault> [overwrite]` | | `nexuseconomy.admin.import` | Imports balances. |
| `/eco status` | | `nexuseconomy.admin.reload` | Which economy is in use, accounts and total money. |
| `/eco reload` | | `nexuseconomy.admin.reload` | Reloads config, messages and menus (the provider changes on restart). |

Names and aliases are in config.yml under `commands`. When EssentialsX is installed, NexusCore gives `/balance`,
`/pay` and `/eco` to NexusEconomy (Essentials' versions stay available as `/essentials:balance` etc.); add a command
to `command-conflicts.leave-to-others` in NexusCore's config.yml to keep the other plugin's.

## Permissions

| Permission | Default | Meaning |
|---|---|---|
| `nexuseconomy.player` | true | balance, pay, baltop, menu, history |
| `nexuseconomy.balance.others` | op | See other players' balances |
| `nexuseconomy.history.others` | op | See other players' history |
| `nexuseconomy.bypass.pay-cooldown` | op | No wait between payments |
| `nexuseconomy.bypass.pay-tax` | op | Payments without tax |
| `nexuseconomy.admin` | op | All admin permissions below |
| `nexuseconomy.admin.give` / `.take` / `.set` | op | Change balances |
| `nexuseconomy.admin.import` | op | Import balances |
| `nexuseconomy.admin.alerts` | op | Receive large-transaction alerts |
| `nexuseconomy.admin.reload` | op | `/eco reload`, `/eco status` |

## Placeholders

PlaceholderAPI, as `%nexus_economy_<name>%`:
`balance`, `balance_formatted`, `balance_int`, `rank`, `provider`, `symbol`, `total`, `top_<n>_name`,
`top_<n>_balance`, `top_<n>_balance_formatted`.

## For developers

Use NexusCore's `nexus.economy()` facade (it works with any provider, rounds to the provider's decimals and reports
failures as `EconomyResult`), or Vault. Changes made through either appear in the player's history with the
calling plugin's name ("withdrawal by NexusShop").
