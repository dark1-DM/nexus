# NexusPlayerShops

Virtual player shops. Needs NexusCore, NexusMenus and NexusEconomy; honours the NexusFriends block list.

These are NOT chest or sign shops: the stock lives in the database, there is no block in the world. `/pshop` lists open shops, `/pshop open <player>`, `/pshop mine`.
Selling: hold the item, `/pshop sell <price per piece> [amount]` (the items leave your inventory and become stock). `/pshop restock <id>`, `/pshop price <id> <price>`, `/pshop take <id> [amount]` (back to you as a delivery), `/pshop rename`, `close`, `reopen`.
Buying: left click buys 1, right click a stack, shift click 8. Items arrive as a delivery and are handed over at once if they fit; the rest waits for `/pshop collect` (nothing is dropped or lost).

Money safety: each purchase is one journal move (buyer pays, seller gets the price minus `tax-percent`, the tax leaves the economy). Stock is taken with a guarded update first, so two buyers can never buy the same piece, and it is put back if the payment fails. Own listings cannot be bought, closed shops and blocked pairs are refused, the price the buyer saw must still be the price.
Rules: max listings per player, price range, banned items, no non-empty shulker boxes/bundles, item size limit.
Known limits: items are removed from the inventory before the listing is saved and a delivery row is deleted before the items are given, so a crash in that millisecond window can lose those items (never money).
Permissions: `nexusplayershops.use` (true), `nexusplayershops.admin` (op).
