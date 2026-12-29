# NexusDuels

1v1 matches in arenas with best-of rounds, wagers held in escrow and a ranked ladder.

## What it does
- `/duel <player> [wager] [best-of]` sends a challenge that expires after `request-expire-seconds`. The target accepts with `/duel accept` or the menu. A free arena is reserved when the challenge is accepted.
- A match teleports both players to the arena, freezes them for the countdown and then lets them fight. A hit that would kill ends the round instead, so nobody dies, drops items or loses experience. Rounds are best of 1, 3 or 5. Between rounds both are healed and effect-cleared.
- Players put back where they stood: the return point is stored with the match row, and used at match end, at the next join after a crash or disconnect, and for spectators.
- Outsiders cannot hurt duelists and duelists cannot hurt outsiders. Commands are blocked inside (`match.blocked-commands`, `*` means all except `/duel`). Leaving the server forfeits. A match past `time-limit-seconds` is a draw.
- Wagers: both stakes move to an escrow account in one ledger move together with the match row (journal intent). The payout (pot minus `tax-percent`) or the refund on a draw moves in one ledger move together with the guarded match update ACTIVE to DONE or VOID. A match can be settled only once. At start-up unfinished intents are recovered, then every match still ACTIVE is voided and its stakes returned.
- Ranked ladder: Elo with a configurable K factor. A match is friendly (no rating change) when both players share an address or the pair already played `pair-cap-per-day` ranked matches in the last day. A draw does not change ratings.
- Spectators: `/duel spectate <player>` puts you in spectator mode in the arena; `/duel leave` or the end of the match puts you back.
- With NexusCombat installed, duel hits never tag and a tag is cleared at the start of each round.

## Commands
`/duel` (menu), `/duel <player> [wager] [best-of]`, `accept`, `deny`, `spectate <player>`, `leave`, `stats [player]`, `top`, `arenas`, staff: `arena create|set|delete <id> [first|second|spectate]`, `reload`. Aliases `/duels`.

## Permissions
`nexusduels.use` (default true), `nexusduels.wager` (default true), `nexusduels.spectate` (default true), `nexusduels.admin` (op, also bypasses the command block).

`nexusduels.admin` includes these, which can also be given one by one (all op): `.arena` (Set up duel arenas), `.bypass` (Run any command during a duel), `.reload` (reload).

## API
`DuelService`, `DuelFinishedEvent` (winner, loser, wager, ranked). Each win fires the custom progress id `duels.win`. Placeholder `%nexus_duels_in_match%`. Capability `pvp.duels`.

## Known limits
One database per server group is assumed: a restart settles every ACTIVE match in the shared database. Kits and gear: players fight with their own gear; arena kits are not built. Claims and PvP-off flags are overridden inside the match for the two duelists.

## Not built
Arena kits, queue matchmaking, team duels, rating seasons, an arena boundary check.
