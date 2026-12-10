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

    @Override
    public java.nio.file.Path root(java.nio.file.Path container) {
        try {
            var worlds = Bukkit.getWorlds();
            if (!worlds.isEmpty()) {
                java.nio.file.Path folder = worlds.getFirst().getWorldFolder().toPath().toAbsolutePath().normalize();
                // Paper 26: the overworld itself is <level>/dimensions/minecraft/overworld, and extra worlds sit next to it
                java.nio.file.Path parent = folder.getParent();
                if (parent != null && parent.getFileName() != null && parent.getFileName().toString().equals("minecraft")
                        && parent.getParent() != null && parent.getParent().getFileName().toString().equals("dimensions")) {
                    return parent;
                }
                java.nio.file.Path dims = folder.resolve("dimensions").resolve("minecraft");
                if (java.nio.file.Files.isDirectory(dims)) {
                    return dims;
                }
            }
        } catch (RuntimeException e) {
            // a server without world folders (the test server): use the container
        }
        return container;
    }
}
