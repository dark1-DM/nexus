package dev.nexus.worlds;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;

/** MockBukkit worlds with a real folder under a temp directory, so backups and deletes have something to work on. */
final class FakeWorlds implements WorldAccess {

    private final Path root;
    boolean refuseUnload;

    FakeWorlds(Path root) {
        this.root = root;
    }

    @Override
    public World load(WorldCreator creator) {
        Path folder = root.resolve(creator.name());
        try {
            Files.createDirectories(folder.resolve("region"));
            if (!Files.exists(folder.resolve("level.dat"))) {
                Files.writeString(folder.resolve("level.dat"), "seed " + creator.seed());
                Files.writeString(folder.resolve("region").resolve("r.0.0.mca"), "chunks of " + creator.name());
            }
            Files.writeString(folder.resolve("session.lock"), "lock");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Bukkit.createWorld(creator);
    }

    @Override
    public boolean unload(World world, boolean save) {
        return !refuseUnload && Bukkit.unloadWorld(world, save);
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
        return root.resolve(name);
    }

    @Override
    public Path root() {
        return root;
    }
}
