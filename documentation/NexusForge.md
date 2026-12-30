# NexusForge

Item upgrades, reforging, gems, sets, salvage and repair at one forge menu (`/forge`).

## What it does
- First look at an item rolls a quality (Rough, Fine, Masterwork, Flawless), up to that many sockets (Rough has none) and rolled modifiers.
- Upgrade: pay money and iron per step, chance falls with the level (`config.yml`), pity raises it after failures. Failure from level 5 drops a level, from 8 breaks the item, unless a protection charm is used.
- Reforge re-rolls the modifiers, sockets take gems held in the off hand, extract returns a gem with a chance, salvage gives materials back (asks first), repair costs money per percent missing.
- Sets (`forge.yml`) give bonuses while enough pieces are worn; they are transient attribute modifiers, removed on quit.
- Everything the forge adds to an attribute is capped (`caps`, `caps-set-total`). Vanilla attributes of the item are kept; the forge only adds to them.

## Safety
Each item carries a revision token. A menu drawn before the item changed is refused ("the item changed since this menu was drawn"), so a second click or a second session cannot repeat an action. Money and item change happen in the same tick.

Crash behaviour: the item change and the materials are saved first, the fee is taken and made durable right after. In twelve forced kill -9 rounds during an upgrade (two runs of six) the player never lost anything; in one of the twelve the item was saved but the fee not collected. The window is a few milliseconds and cannot be closed while the item (player data) and the money (ledger) live in different stores.

## Commands
`/forge` (menu), `info`, `upgrade [protect]`, `reforge`, `socket`, `extract`, `salvage`, `repair`; admin: `gem <player> <id>`, `charm <player>`, `log <player>`, `reload`. Permissions `nexusforge.use`, `.upgrade`, `.reforge`, `.admin`. Optional smithing table requirement in `config.yml`.

## Admin permissions

`nexusforge.admin` includes these, which can also be given one by one (all op): `.give`, `.log`, `.reload`. `plugin.yml` says what each allows.
