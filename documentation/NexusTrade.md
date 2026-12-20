# NexusTrade

Safe player-to-player trading in a shared window with a confirmation countdown, optional money, a trade log and a
full GUI. Requires **NexusCore** and **NexusMenus** (API version 9); money uses Vault or NexusEconomy.

## Installing

Put `NexusTrade-2.0.0-SNAPSHOT.jar` in `plugins/` next to NexusCore and NexusMenus and restart. NexusTrade creates
`plugins/NexusTrade/config.yml`, `messages.yml` and `menus.yml`. Running trades live in memory only; finished trades are
written to the shared Nexus database (table `nexus_trade_log`; SQLite or MySQL as configured in NexusCore) and
removed after `history.retention-days`.

## For players

1. `/trade <player>` (or **Ask a player** in `/trade`) sends a request. The other player gets clickable
   **[Accept]** / **[Decline]**; the request expires after `trade.request-expire-seconds`. If both ask each other, the
   trade starts at once. `/trade toggle` stops others from asking you.
2. Both players get the **trade window**: your offer on the left, theirs on the right.
3. Put items on offer by **clicking them in your own inventory** (left click: the whole stack, right click: one more of
   that stack). Click an offered item to take it back. Click the money button and type an amount in chat to offer money.
4. Press **Accept**. When both accepted, a short countdown (`trade.countdown-seconds`) runs. **Any change of an offer
   takes both accepts back** and stops the countdown, so nobody can swap an item at the last moment.
5. When the countdown ends everything changes hands in one step. Closing the window, `/trade cancel`, quitting, dying,
   moving too far apart (`trade.max-distance`) or doing nothing for `trade.session-timeout-seconds` cancels the trade.

**Nothing is taken from anyone until the very last step.** At the end both inventories and wallets are checked again.
From there the trade runs through a stored escrow row (table `trade_escrow`, one row per trade): the money of both players
goes to an escrow account through the money journal, the offered items are taken and both players' data is saved, and only
then is the outcome decided. Completing pays out and hands over the items; if anything fails on the way (not enough room,
the economy refuses a payment, an item moved) everybody gets their own money and items back and the trade is cancelled with
a message. Each step is written down as it happens, so after a crash or restart the next start finishes or undoes exactly
the steps that were still open: nothing is given twice and nothing is lost. A player who is offline gets their items when
they join; items that do not fit stay in escrow until there is room (they are never dropped on the floor).
Offered items or money that are no longer available are removed from the offer and both players have to accept again.

Needs NexusEconomy for the money part to be crash-safe (the same rule as the bank); with another economy the items stay
protected but a crash in the middle of a money move has to be checked by hand, and the console says so at start-up.

Items offered must stay in the same inventory slot with at least the offered amount; the window shows what is on
offer and what the other player offers, and clicking the partner's items does nothing.

## Commands

Names and aliases are set under `commands.trade` (`/trade`, `/ntrade`, `/tr`).

| Command | Permission | What it does |
|---|---|---|
| `/trade` (`menu`, `gui`) | `nexustrade.use` | Opens the trade menu (or your running trade). |
| `/trade <player>` or `/trade request <player>` | `nexustrade.use` | Asks a player to trade. |
| `/trade accept [player]`, `deny [player]` | `nexustrade.use` | Answers a request. |
| `/trade cancel` | `nexustrade.use` | Cancels your trade, or your open request. |
| `/trade toggle` | `nexustrade.use` | Turns receiving requests on or off. |
| `/trade requests` | `nexustrade.use` | Opens the requests waiting for you. |
| `/trade history [player]` | `nexustrade.use` (`nexustrade.admin.history` for others) | Your last trades (menu). |
| `/trade forcecancel <player>` | `nexustrade.admin.cancel` | Cancels a player's running trade (audited). |
| `/trade reload` | `nexustrade.admin.reload` | Reloads config, messages and menus (running trades are cancelled, nothing is lost). |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexustrade.player` | everyone | Everything a normal player needs. |
| `nexustrade.use` | everyone | Ask, answer and trade. Both players need it. |
| `nexustrade.money` | everyone | Offer money. |
| `nexustrade.admin` | op | All admin permissions: `.history`, `.cancel`, `.reload`. |
| `nexustrade.bypass.distance` | op | Trade from any distance. |
| `nexustrade.bypass.cooldown` | op | No cooldown between requests. |
| `nexustrade.bypass.fee` | op | No `costs.fee`. |

## Configuration

`trade.*` (request expiry and cooldown, countdown, session timeout, max distance (0 = any), disabled worlds),
`items.*` (max stacks 1-16, blocked materials), `money.*` (enabled, max, tax percent of the money a player receives),
`costs.fee` (per player, taken out of the economy), `history.retention-days`, `commands.trade`. Every key is used.
Texts: `messages.yml`; layouts: `menus.yml`.

## Developers

`NexusTrade.trade()` returns the `TradeService` (`isTrading(UUID)`, `sessionOf(UUID)`, `cancel(...)`). `TradeStartEvent`
is cancellable (for example to block trading in combat); `TradeCompleteEvent` fires after a finished trade. Placeholders
(PlaceholderAPI): `%nexus_trade_requests%`, `_active`, `_enabled`. The window uses the NexusMenus bottom-click hook
and `InventoryUtil.holdsSlots/takeSlots` (API 9).

## Tested

- 28 unit tests (MockBukkit): requests (accept, deny, mutual, rules, preference saved, cooldown), distance and world
  rules, another plugin cancelling the start, items and money changing hands after the countdown, changed offers
  resetting the accepts, closing/quitting/dying cancelling without loss, moved items dropped from the offer, a swapped
  stack caught before anything moves, not enough room rolling everything back (items and money), money checks, tax and
  fee, a failing payment undoing the trade, blocked items and stack limit, the log, reload, the window by bottom click,
  Accept/Cancel buttons, commands, start/picker/requests menus, no raw placeholders in any menu.
- Live on Paper 26.3 with MariaDB (`s6.js`): request and accept, both get the window, offering keeps the items,
  partner sees the offer, partner's offer can't be taken, one accept alone does nothing, a change takes the other
  accept back, countdown, gold and iron changed hands, windows closed, money offer through chat and payment, closing
  the window cancels for both with nothing lost, history menu; after a server restart the trade log is still there.
- Found live and fixed: the window showed raw `<money-mine>`/`<items-mine>` texts and the status line showed raw colour
  tags (placeholder names with `-`, status text not parsed).
- Not covered live: tax and fee, distance limit, death/quit during a trade, the failure paths (no room, economy
  refusing), two trades at once. Those are unit-tested only. Bedrock clients were not used in this run; the window is
  kept a chest menu on Bedrock (`bedrockForm(false)`).
