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
}
