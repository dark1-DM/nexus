package dev.nexus.combat.zone;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.util.Area;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Safe zones from config.yml ({@code safe-zones.zones}) plus external sources such as WorldGuard. A broken external
 * source is switched off after its first error (logged once) so a bad WorldGuard version can't spam the console.
 */
public final class SafeZones {

    private final Map<String, Area> areas = new LinkedHashMap<>();
    private final List<SafeZoneSource> sources = new ArrayList<>();
    private final Logger log;

    public SafeZones(Logger log) {
        this.log = log;
    }

    public void load(ConfigFile config) {
        areas.clear();
        ConfigurationSection zones = config.getSection("safe-zones.zones");
        if (zones == null) {
            return;
        }
        for (String name : zones.getKeys(false)) {
            Area a = Area.parse(zones.getConfigurationSection(name), 16, log, "safe-zones.zones." + name);
            if (a != null) {
                areas.put(name, a);
            }
        }
    }

    public void clearSources() {
        sources.clear();
    }

    public void addSource(SafeZoneSource source) {
        sources.add(source);
    }

    public List<SafeZoneSource> sources() {
        return List.copyOf(sources);
    }

    public Map<String, Area> areas() {
        return Map.copyOf(areas);
    }

    /** The safe zone's name at this location, or null. */
    public String zoneAt(Location location) {
        if (location == null) {
            return null;
        }
        for (Map.Entry<String, Area> e : areas.entrySet()) {
            if (e.getValue().contains(location)) {
                return e.getKey();
            }
        }
        for (SafeZoneSource s : List.copyOf(sources)) {
            try {
                String zone = s.zoneAt(location);
                if (zone != null) {
                    return zone;
                }
            } catch (RuntimeException | LinkageError e) {
                sources.remove(s);
                log.warning(s.name() + " safe zones switched off after an error: " + e);
            }
        }
        return null;
    }

    public boolean isSafe(Location location) {
        return zoneAt(location) != null;
    }
}
