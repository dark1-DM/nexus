package dev.nexus.loot;

import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;

import java.util.Map;

/**
 * Everything a roll may look at. Built on the main thread ({@link #of}) so the roll itself needs no Bukkit access
 * except the permission and level checks of the player, which is why rolling is done on the main thread.
 *
 * @param player    the player the loot is for (may be null for world loot)
 * @param world     world name
 * @param biome     biome key such as {@code minecraft:plains}
 * @param dayTime   world time of day in ticks (0-23999)
 * @param season    current season id or null
 * @param partySize players in the party or group (1 when alone)
 * @param luck      luck value, 0 = none (the player's LUCK attribute by default)
 * @param regions   ids of the admin regions at the location
 */
public record LootContext(Player player, String world, String biome, long dayTime, String season, int partySize,
                          double luck, java.util.Set<String> regions) {

    public static LootContext of(Player player) {
        Location l = player.getLocation();
        double luck = player.getAttribute(Attribute.LUCK) == null ? 0 : player.getAttribute(Attribute.LUCK).getValue();
        return new LootContext(player, l.getWorld().getName(), l.getBlock().getBiome().getKey().toString(),
                l.getWorld().getTime() % 24000L, null, 1, luck, java.util.Set.of());
    }

    public LootContext withSeason(String season) {
        return new LootContext(player, world, biome, dayTime, season, partySize, luck, regions);
    }

    public LootContext withPartySize(int size) {
        return new LootContext(player, world, biome, dayTime, season, Math.max(1, size), luck, regions);
    }

    public LootContext withLuck(double luck) {
        return new LootContext(player, world, biome, dayTime, season, partySize, luck, regions);
    }

    public LootContext withRegions(java.util.Set<String> regions) {
        return new LootContext(player, world, biome, dayTime, season, partySize, luck, java.util.Set.copyOf(regions));
    }

    /** A context for tests and simulations. */
    public static LootContext plain(String world, double luck) {
        return new LootContext(null, world, "minecraft:plains", 6000, null, 1, luck, Map.<String, String>of().keySet());
    }
}
