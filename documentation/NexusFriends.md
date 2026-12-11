# NexusFriends

Friend list, friend requests and the network's block list. Needs NexusCore and NexusMenus.

## Friends
`/friends add <player>` sends a request; asking someone who already asked you accepts at once. `accept`, `deny`, `remove`, `list`, `requests`. Friends are told when you join or leave (`notify-join`). Limits: `max-friends` (100), `max-pending-requests` (20), requests expire after `request-expire-days` (7). `/friends toggle` turns incoming requests off. Menus: friends (right click removes), requests (click accepts, right click denies), blocked (click unblocks).

## Block list
`/friends block <player>` removes the friendship and requests and blocks that player everywhere: Chat hides their messages and refuses whispers in both directions, Mail refuses their mail (also when the blocker is offline), Trade refuses requests either way, friend requests are refused, and Profiles will not open the blocker's profile for them.
NexusFriends provides the service `dev.nexus.core.social.BlockList` (`blocked`, `blockedAsync`, `block`, `unblock`), which other plugins read through the Bukkit ServicesManager. `blocked(owner, other)` is cached and exact for online owners; use `blockedAsync` for offline ones.

## Mail migration
The first time NexusFriends starts it copies all rows of NexusMail's old `mail_blocks` table into the shared list (once, tracked by a migration). The old table is left in place. `/mail block` now also writes to the shared list. NexusMail's own block menu lists only its table, so blocks made with `/friends block` are not listed there.

## Permissions
`nexusfriends.use` (default true), `nexusfriends.admin.reload`.
