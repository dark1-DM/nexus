package dev.nexus.worlds;

import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.nio.file.Path;
import java.util.Collection;

/** The few server operations the manager needs, so tests can swap in a fake and real servers use {@link BukkitWorldAccess}. */
public interface WorldAccess {
    /** Creates or loads a world. Main thread only. */
    World load(WorldCreator creator);

    /** Unloads a world, saving it first when asked. Main thread only. */
    boolean unload(World world, boolean save);

    World get(String name);

    Collection<World> all();

    /** The folder a world called {@code name} lives in, loaded or not. */
    Path folder(String name);

    /** The folder that holds the extra worlds. */
    Path root();
}
