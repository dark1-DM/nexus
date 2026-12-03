# NexusItems

Custom items with rarities, categories, abilities, held and worn effects, attributes, restrictions and recipes, an
item browser, and an in-game editor. Custom items (from NexusItems, ItemsAdder, MMOItems or MythicMobs) can be used
by id everywhere in Nexus.

Requires **NexusCore** and **NexusMenus**.

## Items

Defined in `items.yml` (its header lists every key). The examples: Ruby (material), Ruby Blade, Storm Hammer, Swift
Boots, Miner's Charm, Blink Pearl, Healing Draught, and a disabled MythicMobs example (Cursed Tome).

- **Base**: material, name, lore, `rarity` and `category` (both from `config.yml`), `item-model` or
  `custom-model-data` for resource-pack models, glow, unbreakable, stack size, durability, enchantments.
- **Attributes**: `attack_damage: 6`, `movement_speed: "10%"`, `max_health: { amount: 4, slot: chest }`.
- **Abilities**: trigger (`RIGHT_CLICK`, `LEFT_CLICK`, `SNEAK_RIGHT_CLICK`, `SNEAK_LEFT_CLICK`, `HIT`, `KILL`,
  `BLOCK_BREAK`, `CONSUME`) + type (the same types as NexusOrigins: `DASH`, `LEAP`, `HEAL`, `EFFECTS`, `FIREBALL`,
  `BLINK`, `SHOCKWAVE`, `LIGHTNING`, `TARGET_EFFECTS`, `COMMAND`, `MYTHIC_SKILL`), cooldown and chance. Using an
  item ability never also does the vanilla action (an Eye of Ender with Blink isn't thrown). Other plugins can listen
  to and cancel `ItemAbilityEvent`.
- **Effects** while held (`hand`, `main_hand`, `off_hand`) or worn.
- **Restrictions**: permission, worlds, minimum level, origins (with NexusOrigins). Restricted items can't use their
  abilities or effects, and `restrictions.block-attacks` cancels melee hits with them.
- **Recipes**: shaped, shapeless or furnace; ingredients can be custom items (`nexus:ruby`,
  `itemsadder:ns:id`, `mmoitems:TYPE:ID`). Vanilla recipes can't use custom items as plain materials unless
  `vanilla-crafting: true`.
- **Updates**: items made from an older definition are refreshed when a player joins or holds them (amount, damage,
  extra enchantments and anvil names are kept).

Identity is stored in the item's data (`nexusitems:id` and `nexusitems:version`), never in its name, so renamed items
keep working.

## Custom items elsewhere in Nexus

NexusCore's `CustomItemService` resolves `nexus:<id>`, `itemsadder:<namespace>:<id>`, `mmoitems:<TYPE>:<ID>` and
`mythicmobs:<ItemName>`. Anywhere an item is configured (rewards, kits, crates, shop items, quest COLLECT objectives,
menu icons) you can write `item: nexus:ruby_blade`. When the item's plugin isn't installed the entry is reported once
and skipped. Reward items keep a reference and are created when given, so later item changes apply.

ItemsAdder support was checked against its API (3.6.1). MMOItems and MythicMobs are called through their documented
APIs by reflection but could not be tested here (their repositories are not reachable from the build machine); see
INTEGRATIONS.md. ModelEngine has no item API: use its resource-pack models through `item-model` or
`custom-model-data`.

## Commands

| Command | Permission | Description |
|---|---|---|
| `/nitems` / `/nitems browse [category]` | `nexusitems.browse` | Item browser |
| `/nitems recipe <item>` | `nexusitems.browse` | Recipe menu |
| `/nitems info` | `nexusitems.browse` | The custom item in your hand |
| `/nitems give <player> <item> [amount]` | `nexusitems.admin.give` | Give an item (also other plugins' ids) |
| `/nitems get <item> [amount]` | `nexusitems.admin.give` | Give yourself an item |
| `/nitems list [category]` | `nexusitems.admin.give` | All ids in chat |
| `/nitems create <id>` | `nexusitems.admin.edit` | New item from the one in your hand |
| `/nitems editor [item]` | `nexusitems.admin.edit` | In-game editor (name, lore, rarity, category, model data, glow, abilities, effects, recipe, on/off, delete) |
| `/nitems reload` | `nexusitems.admin.reload` | Reload |

Aliases `citems` and `customitems` (`/nitems` avoids clashing with other plugins' `/items`).

## Storage

None: items live in `items.yml`, players keep the item stacks.
