package dev.nexus.discord;

import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Keeps the Discord roles of linked players in line with their in-game permissions (Stage 5). In config.yml
 * {@code account-linking.role-sync}, each Discord role id is tied to a permission node: players who have the node get
 * the role, and with {@code remove-when-missing} players who don't lose it. {@code linked-role} goes to everyone with a
 * linked account. Runs when a player joins, every {@code interval-seconds}, and on {@code /ndiscord sync}.
 */
public final class RoleSync {

    /** What one sync did. */
    public record Result(int added, int removed, int failed, boolean skipped) {
        static final Result SKIPPED = new Result(0, 0, 0, true);
    }

    private final NexusDiscord plugin;
    private final Map<UUID, Long> lastSync = new ConcurrentHashMap<>();
    private BukkitTask task;

    public RoleSync(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.settingsFile().getBoolean("account-linking.role-sync.enabled", false);
    }

    public void start() {
        stop();
        if (!enabled()) {
            return;
        }
        long period = Math.max(30, plugin.settingsFile().getInt("account-linking.role-sync.interval-seconds", 300)) * 20L;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::syncAll, period, period);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    public void forget(UUID uuid) {
        lastSync.remove(uuid);
    }

    public void syncAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            sync(p);
        }
    }

    /** The Discord role id -> in-game permission node pairs of the config. */
    public Map<String, String> mapping() {
        Map<String, String> out = new LinkedHashMap<>();
        var section = plugin.settingsFile().getSection("account-linking.role-sync.roles");
        if (section != null) {
            for (String roleId : section.getKeys(false)) {
                String node = section.getString(roleId, "");
                if (!node.isBlank()) {
                    out.put(roleId, node);
                }
            }
        }
        return out;
    }

    /**
     * Syncs one online player. Call on the main thread (permissions are read here); the Discord calls run in the
     * background. Completes with what was changed.
     */
    public CompletableFuture<Result> sync(Player player) {
        AccountLinks links = plugin.links();
        if (!enabled() || links == null || links.roles() == null) {
            return CompletableFuture.completedFuture(Result.SKIPPED);
        }
        UUID uuid = player.getUniqueId();
        // Permissions are read on the main thread; the desired state is a plain map afterwards.
        Map<String, Boolean> wanted = new LinkedHashMap<>();
        mapping().forEach((roleId, node) -> wanted.put(roleId, player.hasPermission(node)));
        String linkedRole = plugin.settingsFile().getString("account-linking.role-sync.linked-role", "");
        boolean removeMissing = plugin.settingsFile().getBoolean("account-linking.role-sync.remove-when-missing", true);
        String name = player.getName();
        DiscordRoles roles = links.roles();
        return CompletableFuture.supplyAsync(() -> {
            String discordId = links.linkedId(uuid);
            if (discordId == null) {
                return Result.SKIPPED;
            }
            Set<String> current = roles.roles(discordId);
            if (current == null) {
                return Result.SKIPPED;
            }
            int added = 0;
            int removed = 0;
            int failed = 0;
            List<String> changes = new ArrayList<>();
            Map<String, Boolean> all = new LinkedHashMap<>(wanted);
            if (!linkedRole.isBlank()) {
                all.put(linkedRole, true);
            }
            for (Map.Entry<String, Boolean> e : all.entrySet()) {
                boolean has = current.contains(e.getKey());
                if (e.getValue() && !has) {
                    if (roles.add(discordId, e.getKey())) {
                        added++;
                        changes.add("+" + e.getKey());
                    } else {
                        failed++;
                    }
                } else if (!e.getValue() && has && removeMissing) {
                    if (roles.remove(discordId, e.getKey())) {
                        removed++;
                        changes.add("-" + e.getKey());
                    } else {
                        failed++;
                    }
                }
            }
            lastSync.put(uuid, System.currentTimeMillis());
            if (failed > 0) {
                plugin.getLogger().warning("Could not change " + failed + " Discord role(s) of " + name
                        + " (does the bot have Manage Roles and sit above them?)");
            }
            if (!changes.isEmpty()) {
                plugin.getLogger().log(Level.INFO, "Discord roles of " + name + ": " + String.join(" ", changes));
            }
            return new Result(added, removed, failed, false);
        }).exceptionally(e -> {
            plugin.getLogger().log(Level.WARNING, "Discord role sync of " + name + " failed", e);
            return Result.SKIPPED;
        });
    }

    public long lastSync(UUID uuid) {
        return lastSync.getOrDefault(uuid, 0L);
    }
}
