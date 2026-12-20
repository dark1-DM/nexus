package dev.nexus.warps;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Values from NexusWarps' config.yml. */
public record WarpSettings(Pattern namePattern, Set<String> blockedNames, int defaultPlayerLimit, boolean playerWarpsEnabled,
                           boolean newWarpsPublic, double createCost, int maxDescriptionLength, Set<String> disabledWorlds,
                           Material defaultIcon, Material defaultServerIcon, boolean perWarpPermissions,
                           int teleportDelay, int cooldownSeconds, boolean cancelOnMove, boolean cancelOnDamage,
                           boolean checkSafe, boolean countOwnVisits, String setwarpType, String warpWithoutName,
                           Map<String, WarpCategory> categories, String defaultCategory, double teleportCost,
                           double maxVisitCost, Set<String> blockedFromWorlds,
                           dev.nexus.core.economy.SlotPurchases.Prices slotPrices) {

    public static WarpSettings from(ConfigFile c, Logger log) {
        Pattern pattern;
        try {
            pattern = Pattern.compile(c.getString("warps.name-pattern", "[A-Za-z0-9_-]{1,16}"));
        } catch (PatternSyntaxException e) {
            log.warning("Invalid warps.name-pattern, using [A-Za-z0-9_-]{1,16}");
            pattern = Pattern.compile("[A-Za-z0-9_-]{1,16}");
        }
        Set<String> blocked = new HashSet<>();
        c.getStringList("warps.blocked-names").forEach(s -> blocked.add(s.toLowerCase(Locale.ROOT)));
        Set<String> worlds = new HashSet<>();
        c.getStringList("player-warps.disabled-worlds").forEach(s -> worlds.add(s.toLowerCase(Locale.ROOT)));
        Set<String> blockedFrom = new HashSet<>();
        c.getStringList("teleport.blocked-from-worlds").forEach(s -> blockedFrom.add(s.toLowerCase(Locale.ROOT)));
        String defaultCategory = c.getString("default-category", "general").toLowerCase(Locale.ROOT);
        return new WarpSettings(pattern, blocked,
                Math.max(0, c.getInt("player-warps.default-limit", 1)),
                c.getBoolean("player-warps.enabled", true),
                c.getBoolean("player-warps.public-by-default", true),
                Math.max(0, c.getDouble("player-warps.create-cost", 0)),
                Math.max(0, c.getInt("warps.max-description-length", 64)),
                worlds,
                material(c.getString("player-warps.default-icon", "ENDER_PEARL"), Material.ENDER_PEARL),
                material(c.getString("server-warps.default-icon", "NETHER_STAR"), Material.NETHER_STAR),
                c.getBoolean("server-warps.per-warp-permissions", false),
                c.getInt("teleport.delay-seconds", -1),
                Math.max(0, c.getInt("teleport.cooldown-seconds", 5)),
                c.getBoolean("teleport.cancel-on-move", true),
                c.getBoolean("teleport.cancel-on-damage", true),
                c.getBoolean("teleport.check-safe-destination", true),
                c.getBoolean("player-warps.count-own-visits", false),
                c.getString("commands-behaviour.setwarp-creates", "auto").toLowerCase(Locale.ROOT),
                c.getString("commands-behaviour.warp-menu-filter", "all").toLowerCase(Locale.ROOT),
                WarpCategory.load(c.getSection("categories"), defaultCategory), defaultCategory,
                Math.max(0, c.getDouble("teleport.cost", 0)),
                Math.max(0, c.getDouble("player-warps.max-visit-cost", 1000)),
                blockedFrom,
                dev.nexus.core.economy.SlotPurchases.Prices.of(c.raw().getList("player-warps.slots.prices", List.of())));
    }

    private static Material material(String name, Material def) {
        Material m = Material.matchMaterial(name);
        return m == null || !m.isItem() ? def : m;
    }

    public boolean isValidName(String name) {
        return name != null && namePattern.matcher(name).matches() && !blockedNames.contains(name.toLowerCase(Locale.ROOT));
    }

    /** The warp's category, falling back to the default one when it is unset or no longer configured. */
    public WarpCategory categoryOf(Warp warp) {
        WarpCategory c = warp.category() == null ? null : categories.get(warp.category());
        return c != null ? c : categories.get(defaultCategory);
    }

    public boolean isBlockedFrom(String world) {
        return blockedFromWorlds.contains(world.toLowerCase(Locale.ROOT));
    }

    public boolean isWorldDisabled(String world) {
        return disabledWorlds.contains(world.toLowerCase(Locale.ROOT));
    }
}
