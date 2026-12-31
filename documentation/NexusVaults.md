# NexusVaults

Private storage pages for players and a shared vault for each guild.

Needs NexusCore and NexusMenus. An economy is only needed to sell pages, NexusGuilds only for guild vaults.

## Commands

| Command | Permission | What it does |
|---|---|---|
| `/pv` (`/vault`, `/vaults`) | `nexusvaults.use` | Your pages; opens the vault at once when you have one page and buying is off. |
| `/pv <page>` | `nexusvaults.use` | Open a page. |
| `/pv buy` | `nexusvaults.use` | Buy another page. |
| `/guild vault [page]` | `nexusguilds.use` | The guild vault. |
| `/pv log` | `nexusvaults.use` | The latest 15 moves in your guild's vault. |
| `/pv recovered` | `nexusvaults.use` | Take items back from a disbanded guild's vault (for its leader). |
| `/pvadmin <player> [page]` | `nexusvaults.admin` | Look into a player's vault. |
| `/pvadmin guild <name> [page]` | `nexusvaults.admin` | Look into a guild's vault. |
| `/pv reload` | `nexusvaults.admin` | Reload the settings. |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusvaults.use` | everyone | Own vault and the commands above. |
| `nexusvaults.pages.<n>` | nobody | `<n>` pages (the highest one counts, up to `max-pages`). |
| `nexusvaults.admin` | op | Look into other vaults; also opens vaults in disabled worlds. |
| `nexusvaults.admin.edit` | op | Move items in other vaults. Every change is written to the audit log. |

## Pages

A player has `default-pages`, or the number from their `nexusvaults.pages.<n>` permission, plus the pages they bought, up to `max-pages`. A page that is no longer covered (a rank ran out) can still be opened to take items out, but nothing can be put in.

## Guild vaults

`guild.pages` pages, shared by the whole guild. Who may put items in and take them out is set in NexusGuilds (`ranks.vault-put`, default member, and `ranks.vault-take`, default officer). Every move is logged with the player, amount and item; items moved several times between two saves are logged as the net change.

When a guild is disbanded, its stored items are handed to the leader, who takes them out with `/pv recovered`, one page at a time.

## How items are kept safe

- A page is open for one viewer at a time.
- It is saved one tick after every click, when it is closed, every 10 seconds while open, and at shutdown.
- With a shared database, a page is locked to the server that has it open. After a server crash that lock runs out after 2 minutes.
- If a stored item can't be read (for example after a downgrade), the page stays closed and unchanged.
- After a hard crash, player inventories can roll back further than vaults, which can duplicate items put in just before the crash.

## Settings

`config.yml`: `rows`, `default-pages`, `max-pages`, `buy.price` / `buy.max-bought` (price 0 = off), `guild.enabled` / `guild.pages`, `blocked-items`, `disabled-worlds`. The blocked list does not look inside shulker boxes or bundles. Turn the whole feature off by removing the jar.
