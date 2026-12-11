package dev.nexus.profiles;

import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The optional plugins Profiles reads from. Their classes are only touched when the plugin is running. */
final class SocialHooks {

    record Achievements(int done, int total, String title, String badge) {
        static final Achievements NONE = new Achievements(-1, -1, "", "");
    }

    private final Plugin plugin;

    SocialHooks(Plugin plugin) {
        this.plugin = plugin;
    }

    private boolean on(String name) {
        return plugin.getServer().getPluginManager().isPluginEnabled(name);
    }

    CompletableFuture<Boolean> friends(UUID a, UUID b) {
        if (on("NexusFriends")) {
            var svc = plugin.getServer().getServicesManager().load(dev.nexus.friends.FriendService.class);
            if (svc != null) {
                return svc.store().areFriends(a, b);
            }
        }
        return CompletableFuture.completedFuture(false);
    }

    CompletableFuture<Integer> friendCount(UUID id) {
        if (on("NexusFriends")) {
            var svc = plugin.getServer().getServicesManager().load(dev.nexus.friends.FriendService.class);
            if (svc != null) {
                return svc.store().friends(id).thenApply(java.util.List::size);
            }
        }
        return CompletableFuture.completedFuture(-1);
    }

    boolean blocked(UUID owner, UUID other) {
        var list = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
        return list != null && list.blocked(owner, other);
    }

    boolean friendsInstalled() {
        return on("NexusFriends");
    }

    CompletableFuture<Achievements> achievements(UUID id) {
        if (on("NexusAchievements")) {
            var svc = plugin.getServer().getServicesManager().load(dev.nexus.achievements.AchievementService.class);
            if (svc != null) {
                return svc.summary(id).thenApply(s -> new Achievements(s.completed(), s.total(), s.title(), s.badge()));
            }
        }
        return CompletableFuture.completedFuture(Achievements.NONE);
    }
}
