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

## Several servers on one database

Every open intent carries a lease (`lease_owner`, `lease_until`, 30 seconds). The server that starts a move owns the lease while it works and renews it before the money moves and before the commit. `recover(scope)` on any server only takes an intent whose lease has run out, with one conditional UPDATE (`... WHERE state = 'OPEN' AND (lease_until <= now OR lease_owner = me)`), so exactly one server settles it. Committing and failing an intent are conditional on the row still being open and owned by the caller; the intent is claimed before the plugin's `commit` runs, in the same transaction, so the handler's work is rolled back if another server won. The `rollback` handler therefore runs at most once per intent.

A background sweep (every 30 seconds) runs recovery for every scope with registered handlers, so intents of a crashed server, or of this server before its restart, are settled without waiting for another restart.

If a server stalls past its own lease between taking the intent and moving the money, another server may cancel the intent. The first server notices when it renews the lease before the ledger call and stops. If it was stalled inside the ledger call itself, it reverses its money move under the key `<key>:undo` and logs it; if the receiver already spent the money the reversal fails and the console asks for a manual fix.

`shutdown()` waits up to 10 seconds for moves that are already running before it stops the pool.
