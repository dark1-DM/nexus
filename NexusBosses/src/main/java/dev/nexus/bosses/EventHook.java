package dev.nexus.bosses;

import dev.nexus.events.BossSpawner;
import dev.nexus.events.EventStartedEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Brings a boss when the NexusEvents event named in its {@code event} key starts, and spawns the bosses of boss
 * invasions. Only registered when NexusEvents is running.
 */
final class EventHook implements Listener, BossSpawner {

    private final BossService service;

    EventHook(BossService service) {
        this.service = service;
    }

    @Override
    public java.util.UUID spawn(String bossId, Location at, String instance) {
        var result = service.spawn(bossId, at, instance, 1.0, 1.0);
        return result.entity() == null ? null : result.entity().getUniqueId();
    }

    @Override
    public void remove(String bossId, String instance) {
        service.cancel(bossId.toLowerCase(java.util.Locale.ROOT) + "@" + instance, 0);
    }

    @EventHandler
    public void onStart(EventStartedEvent event) {
        for (BossDefinition d : service.definitions().values()) {
            if (d.event().isBlank() || !d.event().equalsIgnoreCase(event.id())) {
                continue;
            }
            var st = service.state(d.id());
            String worldName = st.isPresent() && !st.get().world().isBlank() ? st.get().world() : d.spawn().world();
            World w = Bukkit.getWorld(worldName);
            if (w == null) {
                continue;
            }
            Location at = st.isPresent() && !st.get().world().isBlank() ? new Location(w, st.get().x(), st.get().y(), st.get().z())
                    : new Location(w, d.spawn().x(), d.spawn().y(), d.spawn().z());
            service.spawn(d.id(), at);
        }
    }
}
