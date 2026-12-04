package dev.nexus.combat.zone;

import dev.nexus.core.region.RegionInfo;
import dev.nexus.core.region.RegionService;
import org.bukkit.Location;

import java.util.List;

/** NexusWorld regions (through the Nexus region API): where a region denies pvp, it is a safe zone. */
public final class RegionZones implements SafeZoneSource {

    private final RegionService regions;

    public RegionZones(RegionService regions) {
        this.regions = regions;
    }

    @Override
    public String name() {
        return "NexusWorld";
    }

    @Override
    public String zoneAt(Location location) {
        if (!regions.denies(location, "pvp", null)) {
            return null;
        }
        List<RegionInfo> here = regions.regionsAt(location);
        return here.isEmpty() ? "region" : here.get(0).id();
    }
}
