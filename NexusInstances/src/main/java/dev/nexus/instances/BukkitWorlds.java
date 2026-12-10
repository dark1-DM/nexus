package dev.nexus.instances;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.util.Collection;

/** {@link Worlds} on the real Bukkit server. Must be called on the main thread. */
public final class BukkitWorlds implements Worlds {
    @Override
    public World load(WorldCreator creator) {
        return Bukkit.createWorld(creator);
    }

    @Override
    public boolean unload(World world, boolean save) {
        return Bukkit.unloadWorld(world, save);
    }

    @Override
    public World get(String name) {
        return Bukkit.getWorld(name);
    }

    @Override
    public Collection<World> all() {
        return Bukkit.getWorlds();
    }
}
