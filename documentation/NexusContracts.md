# NexusContracts

Item commissions, deliveries and bounties paid from escrow. Needs NexusCore, NexusMenus and NexusEconomy. Absorbs the planned NexusDelivery.

- Commission: `/contract commission <amount> <reward> [days]` with the wanted item in hand. Anyone with the items hands them in (menu click or `/contract fulfill <id>`) and gets the reward minus `tax-percent`; the items go to the creator as a delivery.
- Delivery: `/contract deliver <player> <amount> <reward> [days]`: the same, but the items go to the named player.
- Bounty: `/contract bounty <player> <reward> [days]`: whoever kills the target collects it. Not the creator, not the target; the same killer cannot collect on the same victim again within `bounty.same-victim-cooldown-minutes`.
`/contract` opens the board, `/contract mine`, `cancel <id>` (full refund), `collect`, admin `reconcile`, `reload`. Expired contracts are refunded in full.

Money safety: the reward is moved to a system escrow account when the contract is made and leaves it only once, by a guarded state change (OPEN to DONE/CANCELLED/EXPIRED) inside a journal move. `/contract reconcile` compares the escrow balance with the sum of open rewards.
Known limits: the bounty cooldown is kept in memory (restarts reset it); the items a taker hands in are removed before the payout is journaled and given back on failure, so a crash in that window loses those items (never money); the escrow account shows in NexusEconomy's balance top; "delivery" does not move items through the world, it hands items from the courier to the recipient.
Permissions: `nexuscontracts.use` (true), `nexuscontracts.admin` (op).

## Admin permissions

`nexuscontracts.admin` includes these, which can also be given one by one (all op): `.cancel`, `.reconcile`, `.reload`. `plugin.yml` says what each allows.
