# NexusBank

Savings accounts apart from wallets. Needs NexusCore, NexusMenus and NexusEconomy (without it the bank is closed).

`/bank` opens the menu; `/bank balance|deposit <amount|all>|withdraw <amount|all>|send <player> <amount>|history`. Amounts: `500`, `12.50`, `2k`, `1.5m`, `3b`. Admin: `/bank reconcile`, `/bank interest`, `/bank reload`.

The bank keeps money on a system account (the vault). Deposits and withdrawals run through the money journal, so a crash cannot lose or duplicate money. Interest is small and capped: `daily-rate` (never above 5 %), `max-per-account-per-day`, `max-total-per-day`, once per account per day, paid from nothing (new money) and recorded in the history. Set `interest.enabled: false` for no interest. Loans do not exist.

Known limits: the vault account shows up in NexusEconomy's balance top; Guild banks are unchanged.

The `max-balance` limit is checked inside the database update that credits the account (and, for deposits, by reserving room in the same transaction that opens the journal intent), so simultaneous transfers and deposits to one account, also from several servers, cannot pass it together. Interest is not limited by `max-balance`, as before.
Permissions: `nexusbank.use` (default true), `nexusbank.admin` (op).

## Admin permissions

`nexusbank.admin` includes these, which can also be given one by one (all op): `.reconcile`, `.interest`, `.reload`. `plugin.yml` says what each allows.
