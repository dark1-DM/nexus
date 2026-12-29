# NexusMagic

Spells with mana, mastery, spellbooks, scrolls, summons and a crafting station.

## How it plays
A player learns spells by reading spellbooks (the book is used up, a spell can be learned once). Spells are cast with the wand (right click casts the selected slot, sneak and right click moves to the next slot) or with `/magic cast <spell>`. Every cast costs mana, starts a cooldown that survives relogs and restarts, and adds to the spell's mastery. Mastery levels (casts needed: 0, 20, 60, 150, 400) raise damage and healing by 8 percent a level, cut the mana cost by 4 percent a level (at most 50 percent in total) and add 2 to the mana pool per level.

Scrolls cast their spell once, without mana and without knowing it, and are returned to the player if the cast is refused (cooldown, region, world).

## Commands
| Command | What it does | Permission |
|---|---|---|
| `/magic` | Spell book menu. Left click casts, right click binds to the selected wand slot | nexusmagic.use |
| `/magic cast [spell]` | Cast the selected slot or a named spell | nexusmagic.use |
| `/magic bind <slot> <spell>` | Put a known spell in a wand slot (1 to 4) | nexusmagic.use |
| `/magic slot <n>` | Select a wand slot | nexusmagic.use |
| `/magic craft` | Spellbook station | nexusmagic.use |
| `/magic wand` | Get a wand | nexusmagic.use |
| `/magic mana` | Show mana | nexusmagic.use |
| `/magic give <player> book\|scroll <spell>` | Hand out a book or scroll | nexusmagic.admin |
| `/magic forget <player> <spell>` | Remove a spell | nexusmagic.admin |
| `/magic setmana <player> <n>` | Set mana | nexusmagic.admin |
| `/magic reload` | Reload | nexusmagic.admin |

Other permissions: `nexusmagic.school.<school>` (allowed unless a permission plugin sets it to false), `nexusmagic.bypass.cooldown`.

## Files
`config.yml` (mana, mastery, caps, summon limits, wand), `spells.yml` (the spells; a content file, updates do not overwrite it), `messages.yml`, `menus.yml`.

Spell types: PROJECTILE (line of sight, damages the first living thing hit through a normal damage event, so Combat, Party and Claims rules apply), AREA / BUFF / UTILITY (the shared ability actions of NexusCore), SUMMON (whitelisted mobs only, per-player and server-wide limits, no drops, removed after their time, when the owner quits or dies, and on shutdown). COMMAND actions need `allow-command: true` on the spell.

## Integration
- Region flag `magic-cast` (anti-magic zones), checked for spells and scrolls.
- Progress events `nexusmagic:cast` and `nexusmagic:<school>` for Skills, Jobs and Quests (a `type: CUSTOM` source in skills.yml with the target; skills.yml is an admin-edited file, so this plugin does not add the entry for you).
- Custom item ids `magic:book:<spell>` and `magic:scroll:<spell>` for crates, shops and kits.
- Mana bonus per class id in `config.yml` (needs NexusClasses), other plugins can add to the pool with `MagicService#setMaxModifier`.
- Placeholders `%nexus_magic_mana%`, `%nexus_magic_max%`, `%nexus_magic_known%`.
- Event `SpellCastEvent` (cancellable, before mana is taken).

## Limits
- Mana is saved on quit, every 120 seconds and on shutdown. After a crash it comes back as of the last save plus regeneration for the time away.
- Casts are counted in the database after every cast; learned spells are written at once.
- A projectile that misses still costs mana and starts the cooldown.

## Admin permissions

`nexusmagic.admin` includes these, which can also be given one by one (all op): `.give`, `.players`, `.reload`. `plugin.yml` says what each allows.
