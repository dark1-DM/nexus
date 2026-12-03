# NexusCosmetics

Particle effects, trails, join, kill and victory effects and pets, with menus, previews and three ways to unlock
them (permission, free, or bought with in-game money).

Requires **NexusCore** and **NexusMenus**. Optional: **NexusQuests** and **NexusCrates** (victory effects when a quest
is completed or a crate prize is won) and an economy (NexusEconomy or Vault) for bought cosmetics.

## Cosmetic types

| Type | When it shows |
|---|---|
| `particle` | Looping around the player (halo, aura, wings, ...) |
| `trail` | Behind a player who is moving (`trail.min-move`) |
| `join` | Once, where the player joins |
| `kill` | Where the player's victim dies (players; mobs too with `kill.include-mobs`) |
| `victory` | On the triggers in `victory.triggers`: PvP kill, quest completed, crate prize, advancement (`cooldown-seconds` between two) |
| `pet` | A mob that follows the player. It can't be hurt, targeted, leashed, ridden or traded with, drops nothing and is removed when the player leaves (left-over pets from a crash are removed on start) |

A player wears at most one cosmetic per type.

## cosmetics.yml

Every cosmetic is defined here (16 examples are included; the file is never changed by updates). Ids are stored per
player, so renaming an id takes it away from players who own it.

```yaml
flame-halo:
  type: particle
  name: "Flame Halo"
  icon: BLAZE_POWDER
  rarity: rare
  unlock: purchase          # permission (default) | free | purchase
  price: 2500
  effect: { particle: FLAME, shape: halo, points: 14, radius: 0.45, height: 2.15, interval: 2 }
```

- **Shapes:** `point ring halo helix sphere wings orbit cloud burst spiral fountain`, with `count`, `points`,
  `radius`, `height`, `speed`, `spread`, `interval`. Colours (`color`, `to-color`, `size`) for `DUST` style
  particles, `block` / `item` for block and item particles.
- **One-shot effects** (join, kill, victory): `duration` in ticks, `sound: "key|volume|pitch"`, a `firework` that does
  no damage, and `lightning: true` (no damage, no fire).
- **Pets:** `entity`, `baby`, `name` (`<owner>` = the player), `glow`, `variant`.
- **Rarities** (colour and name) are at the top of the file.

## Performance

The effect engine runs every `engine.tick-interval` ticks and only sends particles to players within
`engine.view-distance` who don't hide cosmetics (`/cosmetics hide`). `engine.max-particles-per-tick` caps the work
per update; when it is reached the remaining effects wait for the next update. Looping particles pause for players who are
AFK (`pause-when-afk-seconds`), and cosmetics are hidden for players who are invisible, vanished or spectating
(`hide-when-invisible`) and in `disabled-worlds`.
`/cosmetics stats` shows how many particles were drawn and skipped.

## Unlocking and buying

- `permission`: owned with `nexuscosmetics.cosmetic.<id>` (or the cosmetic's own `permission`).
- `free`: everyone owns it.
- `purchase`: bought in the menu for `price` (confirmation with `purchase.confirm`). If saving the purchase fails the
  money is refunded. Players with the permission own it without buying.
- `/cosmetics give` and `take` unlock or lock any cosmetic for a player (logged in the admin log).
- `nexuscosmetics.type.<type>` (granted by default) can take a whole type away from a group.

Every cosmetic can be **previewed** for `preview.seconds` before buying (pets too).

## Commands

| Command | Permission | Description |
|---|---|---|
| `/cosmetics [type]` | `nexuscosmetics.use` | Cosmetics menu |
| `/cosmetics list [type]` | `nexuscosmetics.use` | What exists and what you own |
| `/cosmetics equip <id> [player]` | `nexuscosmetics.use` (`.admin.equip` for others) | Wear a cosmetic |
| `/cosmetics unequip [type\|all] [player]` | `nexuscosmetics.use` (`.admin.equip` for others) | Take it off |
| `/cosmetics preview <id>` | `nexuscosmetics.use` | Try a cosmetic for a few seconds |
| `/cosmetics buy <id>` | `nexuscosmetics.use` | Buy a cosmetic |
| `/cosmetics hide` | `nexuscosmetics.use` | Hide or show other players' cosmetics |
| `/cosmetics give\|take <player> <id>` | `nexuscosmetics.admin.give` | Unlock or lock a cosmetic |
| `/cosmetics victory <player>` | `nexuscosmetics.admin.victory` | Play a victory effect (for scripts and other plugins) |
| `/cosmetics info <player>` | `nexuscosmetics.admin.info` | What a player owns and wears |
| `/cosmetics stats` | `nexuscosmetics.admin.info` | Effect engine statistics |
| `/cosmetics reload` | `nexuscosmetics.admin.reload` | Reload |

Aliases `/cosmetic`, `/ncosmetics`; name and aliases are in `config.yml`.

## Placeholders

`%nexus_cosmetics_<type>%` (name of the worn cosmetic), `%nexus_cosmetics_<type>_id%`, `%nexus_cosmetics_owned%`,
`%nexus_cosmetics_total%`, `%nexus_cosmetics_hidden%`.

## Data

Table `cosmetics_owned` (migration `cosmetics` v1) holds bought and given cosmetics. What a player wears and whether
they hide cosmetics is stored in the NexusCore player data (namespace `cosmetics`). Nothing is written on servers
that don't use cosmetics.

## API

`CosmeticService` is registered with Bukkit's services manager. Events: `CosmeticEquipEvent` (cancellable) and
`CosmeticUnlockEvent`.
