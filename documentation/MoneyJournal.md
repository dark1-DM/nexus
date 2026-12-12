# Money journal (NexusCore)

Plugins that must change their own rows and move money together (bank balance, shop stock, contract state) use `nexus.journal()`.
The order for one move is fixed:

1. In ONE database transaction: the plugin's guarded change (`Prepare`, for example "take 5 pieces from stock if at least 5 are there") and an OPEN intent row. If the guard says no, nothing is written.
2. The money move through `LedgerService.apply(key, ...)`. A failure marks the intent FAILED and runs the plugin's `rollback`.
3. `LedgerService.sync()` makes the move durable (NexusEconomy flushes its in-memory balances and transaction rows).
4. In ONE transaction: the plugin's `commit` (delivery row, history row, state change) and the intent marked DONE.

If the server dies, `recover(scope)` runs at the next start: for each OPEN intent it asks `LedgerService.applied(key)`. TRUE means the money moved, so `commit` runs now. FALSE means it never moved, so the intent is cancelled and `rollback` runs. `null` (no answer) leaves the intent open and logs a warning; nothing is guessed. Intents of moves this JVM is still working on are never touched by `recover`.

Needs NexusEconomy (`durable()` is true). Without it the plugins refuse to move money (`require-atomic-economy`).

Limits: the check "did the money move" relies on the note of the transaction row (VARCHAR 128, key first). Keys are `scope:` plus 24 hex characters.
