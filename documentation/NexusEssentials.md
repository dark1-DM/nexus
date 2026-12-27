# NexusEssentials

Teleport requests, random teleport, `/back`, everyday commands and a cleanup of dropped items. Needs NexusCore and
NexusMenus. With NexusClaims installed, `/rtp` never lands in a claim.

## Commands

| Command | What it does | Permission |
|---|---|---|
| `/tpa [player]` | Ask to teleport to a player. Without a name a player picker opens. | `nexusessentials.command.tpa` |
| `/tpahere [player]` | Ask a player to teleport to you. | `nexusessentials.command.tpahere` |
| `/tpaccept [player]`, `/tpdeny [player]` | Answer the newest request, or the one from a player. | `nexusessentials.command.tpaccept`, `.tpdeny` |
| `/tptoggle` | Stop or allow requests to you (remembered). | `nexusessentials.command.tptoggle` |
| `/rtp` (`/wild`) | Teleport to a random safe place. | `nexusessentials.command.rtp` |
| `/back` | Return to where you were before your last teleport, or where you died. | `nexusessentials.command.back`, `nexusessentials.back.death` |
| `/rules` | Show the rules from `messages.yml` (`rules.lines`). | `nexusessentials.command.rules` |
| `/afk` | Mark yourself as away; also automatic after `afk.auto-after-seconds`. | `nexusessentials.command.afk` |
| `/seen <player>` | When a player was last online. | `nexusessentials.command.seen` |
| `/enderchest` (`/ec`), `/craft`, `/trash`, `/hat` | Ender chest, crafting table, bin, wear the held item. | `nexusessentials.command.<name>` |
| `/clearitems` | Remove dropped items now (staff). | `nexusessentials.command.clearitems` |

Everything except `/clearitems` is allowed for all players by default (`nexusessentials.player`).
`nexusessentials.bypass.cooldown` skips the `/tpa` and `/rtp` cooldowns. Each command can be renamed or disabled
under `commands:` in `config.yml`.

Teleports use NexusCore's warm-up, cancel-on-move, cancel-on-damage and safety settings. NexusCombat's command and
teleport blocking applies; its default list already includes `tpa`, `back`, `rtp`, `ec` and `enderchest`.

## Item cleanup

Every `item-cleanup.interval-minutes` (default 15, `0` turns it off) dropped items older than
`min-age-seconds` are removed, with warnings 60 and 10 seconds before. Kept:

- items with a custom name or enchantment, including enchanted books;
- shulker boxes, and bundles or container blocks with something inside;
- players' death drops, which despawn after the server's usual time;
- items carrying plugin data, display items and protected items.

Everything else is removed, also plain valuables such as diamonds or netherite ingots thrown on the ground.
