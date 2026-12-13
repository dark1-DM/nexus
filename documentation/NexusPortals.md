# NexusPortals

Box-shaped portals that send players to a position, a world or a NexusSpawn spawn, with permissions, cooldowns, warm-ups, safe
destination checks, particles, sounds and commands.

Requires **NexusCore** and **NexusMenus**. Optional: **NexusSpawn** (spawn destinations), **NexusWorld** (make a portal from a region).

## Making a portal

```
/portal wand                       left click: first corner, right click: second corner
/portal create gate                from your selection
/portal create gate region arena   from a NexusWorld box region in your world
/portal setdest gate here          or: world <name> | spawn <name> | none
```

Walking into the box triggers it. Other subcommands: `redefine delete list edit info tp permission cooldown warmup safe enable
disable particle sound message addcommand delcommand clearcommands reload`. `/portal` opens the list, `/portal edit <name>` the editor.

A portal runs, in this order: permission check, cooldown, the teleport (through NexusCore's teleport service, so combat blocks and
warm-up cancel apply), then its commands. With the safe check on, a destination without solid ground and free space is refused and the
player stays. A player who just arrived is not sent back by the portal they landed in.

Commands run as the console; `{player}` or `%player%` is the user. At most 10 per portal, 500 portals, and a size limit set in the code.

## World and spawn destinations

`world <name>` sends players to that world's spawn point, `spawn <name>` to a NexusSpawn spawn (checked when set and again on use).
Without NexusSpawn or NexusWorld those destination types are unavailable and the commands say so.

## Config

`config.yml`: `wand.material` and the particle outline (`interval-ticks`, `spacing`, `max-points`, `view-range`). Only players within
`view-range` get particles and no portal draws more than `max-points` per step.

## Permissions

| Permission | Default |
|---|---|
| `nexusportals.use` | true, walk through portals |
| `nexusportals.bypass.cooldown`, `.bypass.warmup` | op |
| `nexusportals.admin` | op, includes the five below |
| `.admin.create .edit .delete .teleport .commands .reload` | op |

Each portal can also demand its own permission node.

## Checked on a live server

Paper 26.3 with a Mineflayer bot: the wand sets both corners, a portal made from them teleports a walking player to a stored position, shows the
message, runs the console command, sends particles, and the cooldown refuses the second use. Players with `nexusportals.bypass.cooldown` (ops by
default) skip the cooldown.

## Not verified yet

World and spawn destinations on a live server (unit-tested with NexusSpawn only), the warm-up being cancelled by moving, the safe-destination
check against unsafe ground, and the sound.
