package dev.nexus.exploration;

import dev.nexus.structures.Placement;
import dev.nexus.structures.Poi;
import dev.nexus.structures.StructureService;
import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.util.List;
import java.util.Optional;

/** The part of NexusStructures that Exploration uses; only created when that plugin is running. */
public final class StructuresHook {

    private final StructureService structures;

    public StructuresHook() {
        this.structures = Bukkit.getServicesManager().load(StructureService.class);
    }

    public boolean available() {
        return structures != null;
    }

    public List<Poi> poiNear(Location at, double radius) {
        return structures.poiNear(at, radius, true);
    }

    public List<Placement> placements() {
        return structures.placements();
    }

    public Optional<Placement> placement(long id) {
        return structures.placement(id);
    }

    public String templateName(String templateId) {
        var l = structures.templates().get(templateId);
        return l == null ? null : l.meta().name();
    }

    /** Where a relic bound to this placement sits: the named point of interest, or the middle of the footprint. */
    public Optional<int[]> spot(Placement p, String poiId) {
        for (Poi poi : structures.allPois()) {
            if (poi.placementId() == p.id() && !poiId.isBlank() && poi.id().equals(poiId)) {
                return Optional.of(new int[]{(int) Math.floor(poi.x()), (int) Math.floor(poi.y()), (int) Math.floor(poi.z())});
            }
        }
        if (!poiId.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new int[]{p.x() + p.width() / 2, p.y() + 1, p.z() + p.depth() / 2});
    }
}
