# NexusBusinesses

Player businesses with employees and payroll. Needs NexusCore, NexusMenus and NexusBank: the money of a business is an account in the Bank.

- `/business create <name>` costs `create-cost` from your Bank balance (`/bank deposit` first). Aliases `/biz`, `/company`.
- Staff: `invite <player>`, `join`, `leave`, `fire <player>`, `salary <player> <amount>`, `hiring on|off` (lets players join without an invite), up to `max-employees`.
- Money: `fund <amount>` moves Bank money from you into the business, `withdraw <amount>` back (owner only). Deals reported through `DealCompletedEvent` (player shops, for example) add to the turnover shown in `/business info`.
- `rename`, `disband` (asks for confirmation, pays the account to the owner's Bank balance), `list`, `info`. Admin: `/business payroll` runs payroll now.
- Payroll runs every `payroll-period-hours`: each employee with a salary gets it from the business account into their Bank account. New employees are paid from the next period. If the account is short, that salary is skipped and tried again on the next run of the same period.
- The menu shows owner buttons (employees, account, hiring, close) only to the owner; employees see the business and a Leave button.

Money safety: a payment and its pay row (business, period, player) are written in one database transaction, so a salary is paid once even with two servers or a crash in between.
Known limits: this is payroll, not a tax system; business data is cached per server (money paths use the shared database).
Permissions: `nexusbusinesses.use` (true), `nexusbusinesses.admin` (op).
