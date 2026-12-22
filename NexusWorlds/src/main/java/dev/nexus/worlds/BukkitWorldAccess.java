package dev.nexus.worlds;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;

/** {@link WorldAccess} on the real Bukkit server. */
public final class BukkitWorldAccess implements WorldAccess {

    private final Path container;

    public BukkitWorldAccess(Path container) {
        this.container = container;
    }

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
    public Path folder(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) {
            return w.getWorldFolder().toPath().toAbsolutePath().normalize();
        }
        return root().resolve(name).normalize();
    }

    /**
     * Paper 26 keeps extra worlds in {@code <level>/dimensions/minecraft/<name>}, older servers directly in the world container,
     * so the layout of the first world decides.
     */
    @Override
    public Path root() {
        try {
            var worlds = Bukkit.getWorlds();
            if (!worlds.isEmpty()) {
                Path folder = worlds.getFirst().getWorldFolder().toPath().toAbsolutePath().normalize();
                Path parent = folder.getParent();
                if (parent != null && parent.getFileName() != null && parent.getFileName().toString().equals("minecraft")
                        && parent.getParent() != null && parent.getParent().getFileName().toString().equals("dimensions")) {
                    return parent;
                }
                Path dims = folder.resolve("dimensions").resolve("minecraft");
                if (Files.isDirectory(dims)) {
                    return dims;
                }
            }
        } catch (RuntimeException e) {
            // a server without world folders: use the container
        }
        return container.toAbsolutePath().normalize();
    }
}
