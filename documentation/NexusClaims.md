# NexusClaims

Chunk-based land claims for NexusCore: claim the chunk you stand in, trust friends at four levels, toggle flags
and manage everything from menus that work for Java and Bedrock players.

Requires **NexusCore**. An economy (Vault) is only needed if `claims.cost-per-chunk` is above 0.

## How claims work

- A claim is a group of chunks in one world with one owner. `/claim` claims the chunk you stand in.
- Claiming a chunk next to (north, south, east or west of) one of your claims adds it to that claim. Otherwise
  a new claim is started. If a chunk touches two of your claims it joins the first one found; claims are not merged.
- Unclaiming a chunk in the middle of a claim leaves the rest of the claim as it is, even if it is no longer in one
  piece. Unclaiming the last chunk deletes the claim.
- Players have a **chunk limit** (all claims together) and a **claim limit** (separate claims), see
  [Claim blocks](#claim-blocks-chunk-limit).
- `claims.buffer-chunks` keeps wilderness between claims of different players (default 1 chunk).
- Server claims (`/claim admin`) have no owner, no limits and no cost, and are shown as owned by "Server".

## Claim blocks (chunk limit)

A player's chunk limit is the sum of four parts, shown by `/claim blocks` and in the claims menu:

| Part | Where it comes from |
|---|---|
| **Base** | `nexusclaims.chunks.<n>` permission, `nexusclaims-chunks` LuckPerms meta, or `claims.default-chunk-limit` |
| **Playtime** | `claim-blocks.chunks-per-hour` for every hour of NexusCore playtime, up to `claim-blocks.max-earned` |
| **Bonus** | Given or taken by staff: `/claim bonus <player> add\|take\|set <chunks>` (works offline and from the console, written to the admin log) |
| **Bought** | `/claim buy <chunks>` at `claim-blocks.buy-price` each, up to `claim-blocks.max-bought` (off while the price is 0) |

Bonus and bought chunks are stored per player in `nexus_claim_players`. `nexusclaims.chunks.unlimited` removes the
limit.

## Transferring claims

`/claim transfer <player> [claim]` (or **Transfer** in the claim menu) gives the claim you stand in, or one by name,
to another online player after a confirmation menu. The new owner's chunk and claim limits are checked first;
trusted players are kept. With `claims.transfer-keep-old-owner: true` the old owner stays as a manager. Both
players are told, and the transfer is written to the admin log. Staff with `nexusclaims.admin.manage` can transfer
any claim, also to or from a server claim.

## Staff tools

- `/claim all [player]` opens a menu of **every claim on the server** (or one player's), with owner, world,
  location, size and trusted count, sortable by owner, size or newest. Left-click opens the claim's menu to manage
  it; right-click teleports there (`nexusclaims.admin.teleport`, through NexusCore's safe teleport).
- `/claim tp <claim-id>` teleports to a claim; the id is shown in the menu lore.
- `/claim blocks <player>` shows another player's limit parts.

## WorldGuard and GriefPrevention

NexusClaims runs next to both and never replaces them:

- **WorldGuard**: a chunk that overlaps a WorldGuard region (except `__global__`) can't be claimed
  (`compatibility.worldguard.respect-regions`). Regions listed in `allowed-regions` may be claimed inside anyway.
  WorldGuard keeps protecting its regions as before.
- **GriefPrevention**: a chunk that overlaps a GriefPrevention claim can't be claimed
  (`compatibility.griefprevention.respect-claims`). The message names the region or the claim's owner.
- Staff in `/claim bypass` and server claims (`/claim admin`) skip these checks.
- **Commands**: when GriefPrevention is installed it also wants `/claim`, `/trust` and `/untrust`. NexusCore gives
  them to NexusClaims and logs this at start-up; GriefPrevention's stay available as `/griefprevention:claim` etc.
  To keep GriefPrevention's, add the command to `command-conflicts.leave-to-others` in NexusCore's config.yml (and
  use `/nclaim`, `/nexusclaims:trust`).
- The hooks are optional (soft dependencies, read through reflection), so neither plugin is required.

### Moving from GriefPrevention

1. Run `/claim import griefprevention`: a **preview** that changes nothing. It reads GriefPrevention's claim files
   (`compatibility.griefprevention.claim-data-folder`, off the main thread) and lists how many claims and chunks
   would be imported and why others are skipped.
2. Run `/claim import griefprevention confirm` to import. Each GriefPrevention claim becomes one NexusClaims claim
   covering every chunk it touches, with the same owner. Builders become `build`, container trust `container`,
   access trust `access` and managers `manager`; public (`public`) trust turns on the public flags. Admin claims
   become server claims.
3. Running it again only imports claims that weren't imported yet (`nexus_claim_imports` remembers them).

Skipped and reported: subdivisions (the parent claim is imported), claims over `max-chunks-per-claim`, chunks that
are already claimed in NexusClaims (left out; a claim with no free chunk is skipped), claims in worlds that aren't loaded, and unreadable files. Only GriefPrevention's
**file storage** is supported (not its MySQL mode). GriefPrevention's files are only read, never changed; remove
GriefPrevention yourself once you are happy with the result. Imported chunks don't count against or cost the owner
anything.

## WorldEdit selections

With WorldEdit or FastAsyncWorldEdit installed, select an area with the wand (`//pos1`, `//pos2`) and run
`/claim selection`. Nexus shows how many chunks the selection touches (new ones and ones you already own) and the
cost. `/claim selection confirm` claims them as one claim, or nothing at all: every chunk is checked first (disabled
worlds, other claims, the buffer, GriefPrevention claims and WorldGuard regions, your chunk and claim limits, money).
The money is taken once, in one transaction with the chunk rows; if the payment fails nothing is stored. Chunks touching a claim of yours join it. The most
chunks at once is `worldedit.max-chunks` (64); `worldedit.enabled: false` turns the command off.

## Easier claiming

- **Claim tool** (`/claim tool`, a stick by default): right-click a block to claim its chunk. When the chunk costs money a second right-click within 10 seconds confirms (`tool.confirm-when-paid`). While the tool is in hand, claim borders are drawn and a free chunk you stand in is outlined.
- **Radius** (`/claim radius <n>`, then `confirm`): the square of chunks around you, `(2n+1)²` chunks, all or nothing like a WorldEdit selection. `radius.max` is 3 by default.
- **Auto-claim** (`/claim auto`): claims the chunks you walk into when they touch your land, so wandering off starts no new claims. The chunk you switch it on in is claimed too. Each chunk is paid without asking. It stops at your chunk or claim limit, when you can't pay, when you change world and when you leave. It follows walking, not teleports or riding.
- **New players** with no claim and little playtime get a hint on join (`starter`).

## Web map (BlueMap)

With BlueMap installed, every claim appears on the web map in a "Claims" marker set: neighbouring chunks are merged
into rectangles, labelled with the claim and owner name, and the map follows new, changed and removed claims within
NexusCore's `maps.refresh-seconds`. Change or turn it off in the `bluemap` section of `config.yml` (`enabled`,
`label`, `default-hidden`, `label-format`, colours).

## Trust levels

Each level includes the ones before it.

| Level | Can |
|---|---|
| `access` | Doors, trapdoors, gates, buttons, levers, pressure plates, beds, bells, ride minecarts |
| `container` | + chests, barrels, furnaces, hoppers and every other block with an inventory, lecterns, anvils, beacons; animals (hurt, shear, milk, breed, leash, bucket), villagers (trade, hurt) |
| `build` | + break and place blocks, buckets, redstone settings (repeaters, comparators), signs, flower pots, item frames, armor stands, paintings, boats, spawn eggs, bone meal, hoes/axes/shovels on blocks |
| `manager` | + trust and untrust players (up to `build`) and change player-editable flags. Only the owner (or an admin) can make someone a manager. |

`/trust <player>` without a level gives `build`. Trusted players are told when they get trust (if online).

Which blocks and items need which level is set in `config.yml` under `protection`. Entries are material names and
may use `*` as a wildcard (`"*_SIGN"`, `"*_SPAWN_EGG"`). Crafting tables, ender chests, enchanting tables and the
other "personal" workstations are in `always-allowed-blocks`.

## Flags

| Flag | Default | Players may change | What it does |
|---|---|---|---|
| `pvp` | off | yes | Players can hurt each other. Off if either the attacker or the victim stands in a claim with PvP off. |
| `explosions` | off | no | Creepers, TNT, beds, withers etc. break blocks, item frames and armor stands. |
| `fire-spread` | off | no | Fire spreads and burns blocks; lava and fireballs can light blocks. |
| `mob-spawning` | on | yes | Monsters spawn naturally (natural spawns, patrols, reinforcements; spawners and eggs still work). |
| `mob-griefing` | off | no | Endermen, ravagers, silverfish, trampling mobs etc. change blocks or break hanging items. |
| `public-access` | off | yes | Everyone gets `access`. |
| `public-containers` | off | yes | Everyone gets `container` (and `access`). |

Defaults for new claims are in `flags.defaults`; the "players may change" column is `flags.player-editable`.
Staff need `nexusclaims.flag.<flag>` or `nexusclaims.admin.manage` for the others.

## Always protected

- Water and lava can't flow, and pistons can't push or pull blocks, from outside a claim into it or between
  claims of different owners (`protection.block-liquids-across-borders`, `block-pistons-across-borders`).
- Dispensers can't dispense (water, lava, fire...) across a claim border.
- Farmland and turtle/sniffer eggs can't be trampled by untrusted players.
- Damage from projectiles, thrown potions, lingering clouds and TNT lit by a player is counted as that player.

Monsters can always be hurt. Wilderness is not protected.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/claim` | `nexusclaims.command.claim` | Claim the chunk you stand in (or open the menu, see `commands-behaviour`) |
| `/claim here` | `nexusclaims.command.claim` | Claim the chunk you stand in |
| `/claim selection [confirm]` (`worldedit`, `we`, `sel`) | `nexusclaims.command.selection` | Claim every chunk under your WorldEdit selection: first a preview (chunks, cost), then `confirm`. See below |
| `/claim menu`, `/claims` | `nexusclaims.use` | Your claims menu |
| `/claim map` | `nexusclaims.command.map` | Map of the chunks around you |
| `/claim info` | `nexusclaims.command.info` | Owner, trusted players, flags of the chunk you stand in |
| `/claim list [player]` | `nexusclaims.command.list` (`nexusclaims.admin.others` for others) | List claims in chat; works from the console |
| `/claim unclaim`, `/unclaim` | `nexusclaims.command.unclaim` | Unclaim the chunk you stand in |
| `/claim delete [claim]` | `nexusclaims.command.delete` | Delete the claim you stand in (or one by name) after a confirmation menu |
| `/claim rename <name>` | `nexusclaims.command.rename` | Rename the claim you stand in |
| `/claim trust <player> [level]`, `/trust` | `nexusclaims.command.trust` | Trust a player in the claim you stand in |
| `/claim untrust <player>`, `/untrust` | `nexusclaims.command.trust` | Remove a trusted player |
| `/claim flag [flag] [true\|false]` | `nexusclaims.command.flags` | No arguments: flags menu. With a flag and no value: toggle it |
| `/claim show` | `nexusclaims.command.show` | Show claim borders with particles |
| `/claim radius <n> [confirm]` (`r`) | `nexusclaims.command.radius` | Claim the chunks around you |
| `/claim tool` (`wand`) | `nexusclaims.command.tool` | Get the claim tool |
| `/claim auto` (`autoclaim`) | `nexusclaims.command.auto` | Claim while walking |
| `/claim upkeep` | everyone | Daily upkeep, what is overdue and when the next charge is due |
| `/claim blocks [player]` (`chunks`, `limit`) | everyone (`nexusclaims.admin.others` for others) | Chunk limit: base, playtime, bonus, bought |
| `/claim buy <chunks>` | `nexusclaims.command.buy` | Buy extra chunks |
| `/claim transfer <player> [claim]` (`give`) | `nexusclaims.command.transfer` | Give a claim to another player (with confirmation) |
| `/claim all [player]` | `nexusclaims.admin.list` | Every claim on the server in a menu |
| `/claim tp <claim-id>` | `nexusclaims.admin.teleport` | Teleport to a claim |
| `/claim bonus <player> <add\|take\|set> <chunks>` | `nexusclaims.admin.bonus` | Change a player's bonus chunks |
| `/claim import griefprevention [confirm]` | `nexusclaims.admin.import` | Preview / import GriefPrevention claims |
| `/claim bypass` | `nexusclaims.admin.bypass` | Toggle admin bypass (build and open everything) |
| `/claim admin` | `nexusclaims.admin.server` | Claim the chunk as a server claim |
| `/claim reload` | `nexusclaims.admin.reload` | Reload config, messages and menus |
| `/claim help` | `nexusclaims.use` | Commands you can use |

Command names and aliases (`land`, `nclaim`, `lands`, `abandonclaim`) are set in `config.yml` under `commands`, and
each command can be turned off. All arguments tab-complete.

## Menus

All menus are in `menus.yml` and use NexusCore's presets and theme. Every menu uses single clicks, so they work for
Bedrock players through Geyser.

- **Claims** (`/claims`): your claims, your limits and the price per chunk, plus buttons to claim the current chunk,
  open the map, show borders and see claims you are trusted in.
- **Claim**: info, trusted players, flags, rename (chat prompt), transfer (chat prompt, then confirmation),
  teleport (staff), show borders, unclaim the chunk you stand in, delete
  (with confirmation; unclaiming the last chunk also asks).
- **Trusted players**: members as player heads; "Trust a player" asks for a name in chat. Click a member to set
  their level (the current one glows) or remove them.
- **Flags**: one toggle per flag; flags you can't change say so when clicked.
- **Map** (`/claim map`): 9×5 chunks around you, north up. Grey is wilderness (click to claim), green is yours,
  light blue is a claim you are trusted in, red is someone else's, purple is the server's. Arrows move the view by
  `menu.map-radius` chunks; the compass returns to you. Clicking a claim you can manage opens it.

## Limits and permissions

| Node | Meaning |
|---|---|
| `nexusclaims.chunks.<n>` / `nexusclaims.chunks.unlimited` | Total chunks (meta `nexusclaims-chunks`, default `claims.default-chunk-limit`) |
| `nexusclaims.claims.<n>` / `nexusclaims.claims.unlimited` | Separate claims (meta `nexusclaims-claims`, default `claims.default-claim-limit`) |

The full list is in [PERMISSIONS.md](PERMISSIONS.md#nexusclaims).

## Economy

With `claims.cost-per-chunk` above 0 each chunk is paid when claimed. Unclaiming or deleting pays back
`refund-percent` of the price to the owner (also if an admin did it). Server claims are free. If the price is above
0 and no economy is installed, claiming is refused with a clear message.

Purchases (chunks, claim blocks) and refunds run through the money journal and are recorded in the table
`claim_transactions` under a durable transaction id (kind `PURCHASE`, `REFUND` or `BLOCKS`, state `PENDING`, `DONE` or
`CANCELLED`). The claim rows change in the same database transaction as the journal intent, and a refund is only paid when
that transaction deleted the chunk rows, so unclaiming can never be refunded twice, also not after a crash. After a crash the
next start keeps the rows when the money move was stored and puts them back (purchase: removes them) when it was not. A
`PENDING` row that stays for more than a minute means the economy could not tell what happened: see `/nexus journal`.

## Placeholders (PlaceholderAPI)

| Placeholder | Value |
|---|---|
| `%nexus_claims_count%` | Number of claims |
| `%nexus_claims_chunks%` | Claimed chunks |
| `%nexus_claims_chunk_limit%` | Chunk limit (online players) |
| `%nexus_claims_claim_limit%` | Claim limit (online players) |
| `%nexus_claims_here_owner%` | Owner of the chunk the player stands in, or "Wilderness" |
| `%nexus_claims_here_name%` | Name of the claim the player stands in, or "Wilderness" |
| `%nexus_claims_chunks_left%` | Chunks the player can still claim |
| `%nexus_claims_earned_chunks%` / `bonus_chunks` / `bought_chunks` | The playtime, bonus and bought parts of the limit |

## Upkeep

Claims cost a daily fee, charged once a day per player from their balance:
`(claimed chunks - upkeep.free-chunks) x upkeep.cost-per-chunk-per-day` (defaults 4 free chunks, 3 per chunk). The first
charge happens a day after the player's first claim is seen. If the balance does not cover it the player is marked
overdue, the fee of the next day is added on top (a second missed day is charged twice) and `/claim upkeep` and the join
message tell them what they owe. After `upkeep.grace-days` (default 7) overdue days all the player's claims are released
without a refund. Server claims and players who have never been online are skipped. With no economy, or
`upkeep.enabled: false`, nothing is charged and nothing is released. `/claim upkeep` shows the daily cost and when
the next charge is due.

The default `claims.cost-per-chunk` is 100 and `claim-blocks.buy-price` is 300.

## Configuration

See the comments in `config.yml`. The main sections:

```yaml
claims:
  default-chunk-limit: 64
  default-claim-limit: 3
  cost-per-chunk: 100
  refund-percent: 50
  disabled-worlds: []
  buffer-chunks: 1
  transfer-keep-old-owner: false
claim-blocks:
  chunks-per-hour: 1      # 0 = off
  max-earned: 32
  buy-price: 0            # 0 = /claim buy is off
  max-bought: 64          # 0 = no limit
compatibility:
  worldguard: { respect-regions: true, allowed-regions: [] }
  griefprevention:
    respect-claims: true
    claim-data-folder: "plugins/GriefPreventionData/ClaimData"
    max-chunks-per-claim: 1024
flags:
  defaults: { pvp: false, explosions: false, fire-spread: false, mob-spawning: true,
              mob-griefing: false, public-access: false, public-containers: false }
  player-editable: [pvp, mob-spawning, public-access, public-containers]
protection:
  always-allowed-blocks: [CRAFTING_TABLE, ENDER_CHEST, ...]
  build-blocks: [REPEATER, COMPARATOR, "*_SIGN", ...]
  container-blocks: [LECTERN, "*ANVIL", ...]
  build-items: ["*_HOE", BONE_MEAL, "*_SPAWN_EGG", ...]
worldedit: { enabled: true, max-chunks: 64 }
bluemap: { enabled: true, label: "Claims", default-hidden: false, label-format: "<claim> (<owner>)" }
visuals:
  enter-leave-messages: true
  enter-leave-display: actionbar   # or chat
  particle: HAPPY_VILLAGER
  show-seconds: 15
```

## Storage

Tables `nexus_claims`, `nexus_claim_chunks`, `nexus_claim_members`, `nexus_claim_players` (bonus and bought
chunks) and `nexus_claim_imports` (imported GriefPrevention claim ids), prefix from NexusCore. All claims are
loaded into memory on start-up, so protection checks never touch the database; changes are written in the
background.

## For developers

```java
NexusClaims claims = (NexusClaims) Bukkit.getPluginManager().getPlugin("NexusClaims");
Claim c = claims.claims().claimAt(location);              // null = wilderness
boolean ok = claims.claims().canDo(player, location, TrustLevel.BUILD);
boolean pvp = c == null || c.flag(ClaimFlag.PVP);
```

Call these on the main thread. NexusCombat (stage 7) will use them to respect PvP flags.

## Upgrading from 1.0 (Phase 2 and earlier)

Existing claims are kept; migration 2 adds `nexus_claim_players` and `nexus_claim_imports`. Missing `config.yml`
keys are added. **Behaviour change:** players now also earn chunks from playtime (`claim-blocks.chunks-per-hour: 1`,
up to 32), on top of their old limit. Set `chunks-per-hour: 0` to keep the old limits exactly. The existing `claim`
menu layout is kept; add the Transfer (`T`) and Teleport (`X`) letters to it (default
`"#T#U#D#X#"`), or delete `menus.yml` for a fresh one.

## Known limits

- Protection is per chunk and covers the full height of the world.
- Not every modded or future block is classified: blocks not listed are treated as "access" if Minecraft marks them
  interactable, otherwise free. Add new blocks to the `protection` lists.
- Claims are not split or merged automatically when chunks are removed or a chunk touches two claims.
