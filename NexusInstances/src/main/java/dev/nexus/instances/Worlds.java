package dev.nexus.instances;

import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.util.Collection;

/** The few world operations the manager needs, so tests can swap in a fake and real servers use {@link BukkitWorlds}. */
public interface Worlds {
    World load(WorldCreator creator);

    boolean unload(World world, boolean save);

    World get(String name);

    Collection<World> all();

    /**
     * The folder in which a world called {@code name} is stored. Paper 26 keeps extra worlds in
     * {@code <level>/dimensions/minecraft/<name>}, older servers directly in the world container, so the real layout is asked for.
     */
    default java.nio.file.Path root(java.nio.file.Path container) {
        return container;
    }
}
