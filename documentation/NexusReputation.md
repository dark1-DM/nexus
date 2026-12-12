# NexusReputation

Reputation from ratings and finished deals. Needs NexusCore and NexusMenus. Money is not involved.

`/rep [player]` shows score, level, likes, dislikes, deals. `/rep like|dislike <player> [comment]`, `/rep unrate <player>`, `/rep top`.
Score = ratings received (+1/-1, one standing rating per rater and target) + deal points. Deals: every `DealCompletedEvent` (PlayerShops, Contracts, other plugins) gives both sides `deal.points` if the amount is at least `deal.min-amount`, at most `max-points-per-pair-per-day` per pair and `max-points-per-player-per-day` per player.
Anti-abuse: no self-rating, `min-playtime-minutes` before you may rate, `pair-cooldown-hours` before you may change your rating, optional `require-deal`, blocked players cannot rate the blocker, comments are stripped of tags and capped. Levels come from `levels:` in config.yml. Other plugins use the service `ReputationService` (`score(uuid)`, `level(score)`).
Permissions: `nexusreputation.use` (true), `nexusreputation.admin` (op).
