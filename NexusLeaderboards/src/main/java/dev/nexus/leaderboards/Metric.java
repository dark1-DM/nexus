package dev.nexus.leaderboards;

import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * A ranking. {@code source} returns the best {@code limit} entries, best first. It may run on any thread; sources that
 * need the main thread must hop there themselves and complete the future when done.
 */
public record Metric(String id, Plugin owner, String name, Material icon, Format format, Source source) {

    @FunctionalInterface
    public interface Source {
        CompletableFuture<List<Entry>> load(int limit);
    }

    public Metric {
        if (!id.matches("[a-z0-9]{1,24}")) {
            throw new IllegalArgumentException("Metric ids are 1-24 lowercase letters or digits (no underscore): " + id);
        }
    }
}
