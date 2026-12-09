# NexusMail

Offline mail with money and item attachments, a mailbox menu, a compose menu and a block list.
Requires **NexusCore** and **NexusMenus** (API version 9); money and postage use Vault or NexusEconomy.

## Installing

Put `NexusMail-2.0.0-SNAPSHOT.jar` in `plugins/` next to NexusCore and NexusMenus and restart. NexusMail creates
`plugins/NexusMail/config.yml`, `messages.yml` and `menus.yml` and stores mail in the shared Nexus database (tables
`nexus_mail` and `nexus_mail_blocks`; SQLite or MySQL as configured in NexusCore). Players' mailboxes are cached while
they are online and reloaded from the database when they join and when they open the mailbox menu (so mail written
by another server that shares the database shows up then; this cross-server case was not tested).

## For players

- `/mail` opens the **mailbox**: newest first, unread mail and mail with a gift are marked, search, and buttons to write
  a mail, collect all gifts, clean up, and open the block list. Left click opens a mail, right click on a gift collects it.
- **Reading** a mail shows the text, the attached items and money and buttons to collect, reply and delete.
- **Writing** (`/mail compose [player]` or the Write button): choose a recipient from the online players or type any
  name (offline players work), type the message and an optional amount of money in chat, then attach items by
  **clicking them in your own inventory** while the compose menu is open (left click: the whole stack, right click: one
  more of that stack). Click an attached item in the menu to detach it. Nothing leaves your inventory or wallet until you
  press **Send**; if storing the mail fails, everything is given back. Items that moved in the meantime are not sent.
- `/mail send <player> <message>` sends a short text mail without a menu.
- **Gifts** are collected once (even with two clicks in the same tick), need room in the inventory, and money needs an
  economy. Mail with an uncollected gift can't be deleted unless `mail.allow-delete-unclaimed` is on.
- **Expiry:** mail expires after `mail.expire-days`; an expired gift goes back to its sender as a mail from the server
  (`mail.return-expired-attachments`) and is never returned twice.
- **Block list:** blocked players can't mail you (they are told, and nothing is taken from them).
- On join you get a notice about unread mail and waiting gifts.

## Commands

Names and aliases are set under `commands.mail` (`/mail`, `/nmail`, `/post`).

| Command | Permission | What it does |
|---|---|---|
| `/mail` (`inbox`, `menu`, `gui`) | `nexusmail.use` | Opens the mailbox. |
| `/mail compose [player]` | `nexusmail.command.send` | Opens the compose menu. |
| `/mail send <player> <message>` | `nexusmail.command.send` | Sends a text mail. |
| `/mail list` | `nexusmail.use` | Lists your mail in chat. |
| `/mail read <id>` | `nexusmail.use` | Reads a mail in chat. |
| `/mail claim <id\|all>` | `nexusmail.use` | Collects the gift of a mail or of all mail. |
| `/mail delete <id>`, `clear` | `nexusmail.use` | Deletes a mail, or all read mail with nothing left to collect. |
| `/mail block <player>`, `unblock <player>`, `blocks` | `nexusmail.command.block` | Block list (chat and menu). |
| `/mail sendall <message>` | `nexusmail.admin.sendall` | Announcement to every player who ever joined (audited). |
| `/mail purge` | `nexusmail.admin.purge` | Removes expired mail now. |
| `/mail reload` | `nexusmail.admin.reload` | Reloads config, messages and menus. |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `nexusmail.player` | everyone | Everything a normal player needs. |
| `nexusmail.use` | everyone | Mailbox, read, collect, delete. |
| `nexusmail.command.send` | everyone | Write and send mail. |
| `nexusmail.command.block` | everyone | Block list. |
| `nexusmail.attach.items` / `nexusmail.attach.money` | everyone | Attach items / money. |
| `nexusmail.limit.<n>` | nobody | Largest mailbox (meta key `nexusmail-limit` works too); default `mail.inbox-limit`. |
| `nexusmail.admin` | op | All admin permissions: `.sendall`, `.purge`, `.reload`. |
| `nexusmail.bypass.postage` / `cooldown` | op | Send without postage / without waiting. |

## Configuration

`mail.*` (message length, inbox limit, expiry, sendall expiry, return of expired gifts, send cooldown, mailing yourself,
deleting unclaimed gifts, server sender name, join notice delay, purge interval), `costs.postage` and
`costs.postage-per-item`, `attachments.*` (items, money, max items (up to 21, what the compose menu shows), max money,
blocked materials, `max-item-bytes` to protect the database from huge shulker boxes), `commands.mail`. Every key is
used. Texts: `messages.yml`; layouts: `menus.yml`.

## Developers

`NexusMail.mail()` returns the `MailService`: `sendSystem(UUID, message, money, items, expireDays)` sends mail from the
server (no limits, nothing taken from anyone), `inbox(UUID)`, `unread(UUID)`, `claim`, `delete`, `block`. `MailReceivedEvent`
fires for every delivered mail. Placeholders (PlaceholderAPI): `%nexus_mail_unread%`, `_total`, `_unclaimed`, `_limit`.
The compose menu uses the NexusMenus bottom-click hook and `InventoryUtil.holdsSlots/takeSlots` (API 9).

## Tested

- 28 unit tests (MockBukkit): delivery, validation, cooldown, items and money taken once and collected once (also
  two claims in the same tick), postage and bypass, items that moved, blocked materials, permissions, full inventory
  keeps the gift, block list, full inbox gives items back, delete rules, expiry and return to sender, sendall, join
  notice, commands, mailbox/view/compose/block menus (attach by bottom click, nothing can be taken out of a menu), no
  raw placeholders in any menu.
- Live on Paper 26.3 with MariaDB (`s6.js`): short mail with notice, mailbox and mail view, compose with message,
  attaching by clicking the own inventory (items stay until Send, then are taken), collect through the gift view
  (20 diamonds, 1 emerald), second collect refused, mail to an offline player, join notice, block list; after a server
  restart the mailbox is still there.
- Found live and fixed: the compose menu lore showed the raw text `<max-items>` (placeholder names with `-` don't match;
  use `_` in templates).
- Not covered live: postage, expiry/return, sendall, mail from another server. Bedrock clients were not used in this
  run; the compose menu is kept a chest menu on Bedrock (`bedrockForm(false)`) because attaching items needs clicks in
  the own inventory.
