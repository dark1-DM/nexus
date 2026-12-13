package dev.nexus.leaderboards;

import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.NexusGuilds;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Guild levels. Only loaded when NexusGuilds is running. */
final class GuildMetric {

    private GuildMetric() {
    }

    static Metric create(Plugin plugin, NexusGuilds guilds) {
        return new Metric("guildlevel", plugin, "Guild level", Material.WHITE_BANNER, Format.NUMBER, limit -> {
            CompletableFuture<List<Entry>> done = new CompletableFuture<>();
            // the guild list lives in memory and is changed on the main thread, so read it there
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                try {
                    GuildService service = guilds.guilds();
                    List<Entry> out = service.guilds().stream()
                            .sorted(java.util.Comparator.comparingInt(Guild::level).reversed().thenComparing(Guild::size, java.util.Comparator.reverseOrder())
                                    .thenComparing(Guild::name, String.CASE_INSENSITIVE_ORDER))
                            .limit(limit).map(g -> new Entry(g.id(), g.name(), g.level())).toList();
                    done.complete(out);
                } catch (RuntimeException e) {
                    done.completeExceptionally(e);
                }
            });
            return done;
        });
    }
}
