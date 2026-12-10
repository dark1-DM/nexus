package dev.nexus.loot;

import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Locale;

/**
 * Conditions of an entry; all given conditions must hold. Empty lists mean "any".
 *
 * @param time {@code day}, {@code night} or null
 */
public record Conditions(List<String> worlds, List<String> biomes, List<String> seasons, List<String> regions,
                         String permission, int minLevel, String time, int minParty) {

    public static final Conditions NONE = new Conditions(List.of(), List.of(), List.of(), List.of(), null, 0, null, 0);

    public static Conditions parse(ConfigurationSection s) {
        if (s == null) {
            return NONE;
        }
        return new Conditions(lower(s.getStringList("worlds")), lower(s.getStringList("biomes")), lower(s.getStringList("seasons")),
                lower(s.getStringList("regions")), s.getString("permission"), s.getInt("min-level", 0),
                s.getString("time") == null ? null : s.getString("time").toLowerCase(Locale.ROOT), s.getInt("min-party", 0));
    }

    private static List<String> lower(List<String> in) {
        return in.stream().map(x -> x.toLowerCase(Locale.ROOT)).toList();
    }

    public boolean test(LootContext ctx) {
        if (!worlds.isEmpty() && !worlds.contains(ctx.world().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (!biomes.isEmpty()) {
            String b = ctx.biome().toLowerCase(Locale.ROOT);
            String bare = b.contains(":") ? b.substring(b.indexOf(':') + 1) : b;
            if (!biomes.contains(b) && !biomes.contains(bare)) {
                return false;
            }
        }
        if (!seasons.isEmpty() && (ctx.season() == null || !seasons.contains(ctx.season().toLowerCase(Locale.ROOT)))) {
            return false;
        }
        if (!regions.isEmpty() && regions.stream().noneMatch(r -> ctx.regions().stream().anyMatch(x -> x.equalsIgnoreCase(r)))) {
            return false;
        }
        if (permission != null && (ctx.player() == null || !ctx.player().hasPermission(permission))) {
            return false;
        }
        if (minLevel > 0 && (ctx.player() == null || ctx.player().getLevel() < minLevel)) {
            return false;
        }
        if (time != null) {
            boolean day = ctx.dayTime() < 12300 || ctx.dayTime() > 23850;
            if (time.equals("day") != day) {
                return false;
            }
        }
        return ctx.partySize() >= minParty;
    }
}
