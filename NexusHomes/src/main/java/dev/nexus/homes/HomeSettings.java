package dev.nexus.homes;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Values from NexusHomes' config.yml. */
public record HomeSettings(int defaultLimit, String defaultName, Pattern namePattern, Set<String> blockedNames,
                           boolean allowOverwrite, Set<String> disabledWorlds, Material defaultIcon,
                           int teleportDelay, int cooldownSeconds, boolean cancelOnMove, boolean cancelOnDamage,
                           boolean checkSafe, boolean quickTeleport, String homeWithoutName,
                           java.util.Map<String, Integer> worldLimits, Set<String> blockedFromWorlds,
                           dev.nexus.core.economy.SlotPurchases.Prices slotPrices, double teleportCost) {

    public static HomeSettings from(ConfigFile c, java.util.logging.Logger log) {
        Pattern pattern;
        try {
            pattern = Pattern.compile(c.getString("homes.name-pattern", "[A-Za-z0-9_-]{1,16}"));
        } catch (PatternSyntaxException e) {
            log.warning("Invalid homes.name-pattern, using [A-Za-z0-9_-]{1,16}");
            pattern = Pattern.compile("[A-Za-z0-9_-]{1,16}");
        }
        Set<String> blocked = new HashSet<>();
        for (String s : c.getStringList("homes.blocked-names")) {
            blocked.add(s.toLowerCase(Locale.ROOT));
        }
        Set<String> worlds = new HashSet<>();
        for (String s : c.getStringList("homes.disabled-worlds")) {
            worlds.add(s.toLowerCase(Locale.ROOT));
        }
        java.util.Map<String, Integer> worldLimits = new java.util.HashMap<>();
        org.bukkit.configuration.ConfigurationSection wl = c.getSection("homes.world-limits");
        if (wl != null) {
            for (String w : wl.getKeys(false)) {
                worldLimits.put(w.toLowerCase(Locale.ROOT), Math.max(0, wl.getInt(w)));
            }
        }
        Set<String> blockedFrom = new HashSet<>();
        for (String s : c.getStringList("teleport.blocked-from-worlds")) {
            blockedFrom.add(s.toLowerCase(Locale.ROOT));
        }
        Material icon = Material.matchMaterial(c.getString("homes.default-icon", "RED_BED"));
        return new HomeSettings(
                Math.max(0, c.getInt("homes.default-limit", 3)),
                c.getString("homes.default-name", "home"),
                pattern, blocked,
                c.getBoolean("homes.allow-overwrite", true),
                worlds,
                icon == null || !icon.isItem() ? Material.RED_BED : icon,
                c.getInt("teleport.delay-seconds", -1),
                Math.max(0, c.getInt("teleport.cooldown-seconds", 5)),
                c.getBoolean("teleport.cancel-on-move", true),
                c.getBoolean("teleport.cancel-on-damage", true),
                c.getBoolean("teleport.check-safe-destination", true),
                c.getBoolean("menu.quick-teleport", false),
                c.getString("commands-behaviour.home-without-name", "menu").toLowerCase(Locale.ROOT),
                java.util.Map.copyOf(worldLimits), Set.copyOf(blockedFrom),
                dev.nexus.core.economy.SlotPurchases.Prices.of(c.raw().getList("slots.prices", List.of())),
                Math.max(0, c.getDouble("teleport.cost", 0)));
    }

    public boolean isValidName(String name) {
        return name != null && namePattern.matcher(name).matches() && !blockedNames.contains(name.toLowerCase(Locale.ROOT));
    }

    public boolean isWorldDisabled(String world) {
        return disabledWorlds.contains(world.toLowerCase(Locale.ROOT));
    }

    /** Most homes a player may have in this world, or -1 when the world has no own limit. */
    public int worldLimit(String world) {
        Integer limit = worldLimits.get(world.toLowerCase(Locale.ROOT));
        return limit == null ? -1 : limit;
    }

    /** True when players standing in this world can't teleport home. */
    public boolean isBlockedFrom(String world) {
        return blockedFromWorlds.contains(world.toLowerCase(Locale.ROOT));
    }

    public List<String> describe() {
        return List.of("limit=" + defaultLimit, "cooldown=" + cooldownSeconds);
    }
}
