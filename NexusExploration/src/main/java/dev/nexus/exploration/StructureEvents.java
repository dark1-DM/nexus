package dev.nexus.exploration;

import dev.nexus.structures.event.StructurePlacedEvent;
import dev.nexus.structures.event.StructureUndoneEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/** Registered only when NexusStructures is running: relics wait for a structure of their template and go when it goes. */
public final class StructureEvents implements Listener {

    private final ExplorationService service;

    public StructureEvents(ExplorationService service) {
        this.service = service;
    }

    @EventHandler
    public void onPlaced(StructurePlacedEvent event) {
        if (!event.regenerated()) {
            service.bindRelics();
        }
    }

    @EventHandler
    public void onUndone(StructureUndoneEvent event) {
        service.placementRemoved(event.placement().id());
    }
}
