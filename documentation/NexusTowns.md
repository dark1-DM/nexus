# NexusTowns

Towns as governance over NexusClaims. Needs NexusCore, NexusMenus, NexusClaims and NexusEconomy (with the atomic ledger).

- Found a town with `/town create <name>` (`create-cost`). The chunk you stand in becomes the first claim. Roles: mayor, assistant, resident. `/town invite|join|leave|kick|promote|demote|mayor <player>`, `open|close` (who may join), `rename`, `disband` (asks for confirmation, pays the treasury to the mayor).
- Claims: `/town claim` and `unclaim`. New chunks must touch the town (`require-adjacent`), cost `claim-cost` from the treasury, and the limit is `base-chunks` plus `chunks-per-resident` per resident.
- Treasury: `/town deposit|withdraw <amount>`; the mayor and assistants can withdraw. Tax: `/town tax <amount>` per period (max `max-tax`), paid by every resident except the mayor into the treasury. A resident who misses `kick-after-missed-periods` periods in a row is removed.
- Plots: `/town plot price <amount>` puts the plot you stand in on sale, `buy`, `sell` (give it back), `assign <player>`, `clear`. A plot owner builds there; others can only walk through a private plot.
- Rights inside town land are given to NexusClaims through its access provider: residents build and open containers (`residents-build`), assistants can manage, outsiders get nothing.
- `/town` opens the menu: residents, treasury, plots, claim, unclaim, join mode, leave or disband. Admin: `/town admin tax`, `reconcile`, `disband <town>`.

Money safety: every money move (founding fee, deposits, withdrawals, claim costs, plot sales, tax, disband payout) runs through the money journal. The tax writes one row per (town, period, player) in the same step as the move, so running it twice, on two servers or after a crash, charges nobody twice. `/town admin reconcile` compares all treasuries with the treasury account.
Known limits: a town's state is cached in each server; a second server sees changes after its next restart (the money paths read the shared database, so tax stays exactly once). The founding chunk is re-claimed at startup if the server stopped between founding and claiming.
Permissions: `nexustowns.use` (true), `nexustowns.admin` (op).
