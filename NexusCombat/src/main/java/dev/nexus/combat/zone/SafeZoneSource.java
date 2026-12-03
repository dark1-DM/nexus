package dev.nexus.combat.zone;

import org.bukkit.Location;

/** Something that knows safe zones (config areas, WorldGuard regions). Main thread only. */
public interface SafeZoneSource {

    /** Name of the source, for /combat zones and logs. */
    String name();

    /** The safe zone at this location, or null when it isn't safe. */
    String zoneAt(Location location);
}
