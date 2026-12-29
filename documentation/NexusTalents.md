# NexusTalents

Talent trees where points buy ranks of nodes with prerequisites, and effects apply to the player until a respec takes them away again.

## What it does
- Trees come from `trees.yml` or from other plugins (`TalentService.registerTree`). Every tree is checked at load: free grid slots (row 1-4, col 1-9), prerequisites that exist, ranks that are reachable, no loops. A tree that fails is skipped with the reason in the log.
- A pool names the points a tree spends (`talent` by default). Points are given with `/talents grant`, with reward commands or from other plugins through `TalentService.grant`. The balance never goes below zero.
- Buying a rank is one transaction: the points leave the balance and the rank row rises together, guarded against a stale balance. Purchases of one player are serialized; concurrent clicks cannot overspend.
- Effects: `attribute` (modifier keyed per tree, node and effect so it never stacks twice), `potion` (infinite, restored every 30 s if a milk bucket or death removed it) and `command` (runs when a rank is bought, not on login). Other plugins add effect types with `registerEffect`, named `plugin:type`.
- Respec resets one tree or all of them, gives every spent point back and removes the effects. The first `free-uses` are free, later ones cost `respec.cost` plus `cost-per-point` per spent point, with a cooldown. Staff (`nexustalents.bypass.respec` or `/talents reset`) skip cost and cooldown. The reset runs in one transaction with the refund.
- The menu shows each node as locked, affordable, owned or maxed; a tree has a respec button with a confirmation.

## Commands
`/talents` (menu), `tree <id>`, `points`, `spend <tree> <node>`, `respec [tree]`, staff: `grant <player> <amount> [pool]`, `reset <player> [tree]`, `reload`. Aliases `/talent`, `/tree`.

## Permissions
`nexustalents.use` (default true), `nexustalents.respec` (default true), `nexustalents.bypass.respec` (op), `nexustalents.admin` (op).

`nexustalents.admin` includes these, which can also be given one by one (all op): `.players` (Grant points and reset talent trees), `.bypass` (Respec without paying), `.reload` (reload).

## API
`TalentService`: `registerTree`, `registerEffect`, `grant`, `points`, `rank`, `respec`. Event `TalentChangedEvent`. Placeholders `%nexus_talents_points%`, `%nexus_talents_points_<pool>%`. Capability `rpg.talents`.

## Notes
Classes was a merge candidate. Talents stays separate: it does not touch class data, and a class plugin can register its own tree and effect types. Nothing awards points on its own; use level-up rewards, quests or commands.

## Not built
Class-locked trees, a point source tied to Skills levels, tree reset on class change, a tree editor in game.
