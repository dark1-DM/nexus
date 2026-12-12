# NexusBank

Savings accounts apart from wallets. Needs NexusCore, NexusMenus and NexusEconomy (without it the bank is closed).

`/bank` opens the menu; `/bank balance|deposit <amount|all>|withdraw <amount|all>|send <player> <amount>|history`. Amounts: `500`, `12.50`, `2k`, `1.5m`, `3b`. Admin: `/bank reconcile`, `/bank interest`, `/bank reload`.

The bank keeps money on a system account (the vault). Deposits and withdrawals run through the money journal, so a crash cannot lose or duplicate money. Interest is small and capped: `daily-rate` (never above 5 %), `max-per-account-per-day`, `max-total-per-day`, once per account per day, paid from nothing (new money) and recorded in the history. Set `interest.enabled: false` for no interest. Loans do not exist.

Known limits: the vault account shows up in NexusEconomy's balance top; `max-balance` is checked per server, not across servers at the same instant; Guild banks are unchanged.
Permissions: `nexusbank.use` (default true), `nexusbank.admin` (op).
