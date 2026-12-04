package dev.nexus.core.permission;

import dev.nexus.core.integration.IntegrationService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Permission helpers shared by Nexus plugins.
 * <ul>
 *     <li>Node overrides: server owners can rename any Nexus permission in NexusCore's config.</li>
 *     <li>Numeric limits: {@code nexushomes.limit.5} style nodes, or a LuckPerms meta value.</li>
 * </ul>
 * Works with any permissions plugin; LuckPerms meta is used in addition when available.
 */
public final class PermissionService {

    /** Returned by {@link #getLimit} when the player has unlimited access. */
    public static final int UNLIMITED = Integer.MAX_VALUE;

    private final IntegrationService integrations;
    private final Map<String, String> overrides = new ConcurrentHashMap<>();
    private volatile java.util.function.BiFunction<Player, String, String> metaSource;

    public PermissionService(IntegrationService integrations) {
        this.integrations = integrations;
    }

    /**
     * Sets where meta values for {@link #getLimit} come from first (NexusPermissions sets this); LuckPerms meta is
     * still used when this returns null. Pass null to remove.
     * @since 2.0
     */
    public void setMetaSource(java.util.function.BiFunction<Player, String, String> source) {
        this.metaSource = source;
    }

    /** A meta value of a player from NexusPermissions or LuckPerms, or null. @since 2.0 */
    public String meta(Player player, String key) {
        var source = metaSource;
        String value = source == null ? null : source.apply(player, key);
        return value != null ? value : integrations.luckPermsMeta(player, key);
    }

    public void setOverrides(Map<String, String> map) {
        overrides.clear();
        map.forEach((k, v) -> {
            if (k != null && v != null && !v.isBlank()) {
                overrides.put(k.toLowerCase(Locale.ROOT), v);
            }
        });
    }

    /** Returns the node to check for {@code node}, after applying configured overrides. */
    public String resolve(String node) {
        return overrides.getOrDefault(node.toLowerCase(Locale.ROOT), node);
    }

    public boolean has(CommandSender sender, String node) {
        return sender.hasPermission(resolve(node));
    }

    /**
     * Finds the highest numeric limit a player has.
     * <p>
     * Checks, in order: the LuckPerms meta key {@code metaKey} (if not null), then permission nodes
     * {@code prefix + N} (e.g. {@code nexushomes.limit.3}) and {@code prefix + "unlimited"}.
     *
     * @param prefix       permission prefix including the trailing dot, e.g. {@code nexushomes.limit.}
     * @param metaKey      optional LuckPerms meta key, e.g. {@code nexushomes-limit}
     * @param defaultLimit value when nothing matches
     * @return the limit, or {@link #UNLIMITED}
     */
    public int getLimit(Player player, String prefix, String metaKey, int defaultLimit) {
        String resolvedPrefix = resolve(prefix);
        if (player.hasPermission(resolvedPrefix + "unlimited")) {
            return UNLIMITED;
        }
        int best = -1;
        if (metaKey != null) {
            String meta = meta(player, metaKey);
            if (meta != null) {
                if (meta.equalsIgnoreCase("unlimited") || meta.equals("-1")) {
                    return UNLIMITED;
                }
                try {
                    best = Math.max(best, Integer.parseInt(meta.trim()));
                } catch (NumberFormatException ignored) {
                    // not numeric; fall through to permission nodes
                }
            }
        }
        String lowerPrefix = resolvedPrefix.toLowerCase(Locale.ROOT);
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) {
                continue;
            }
            String perm = info.getPermission().toLowerCase(Locale.ROOT);
            if (!perm.startsWith(lowerPrefix)) {
                continue;
            }
            String suffix = perm.substring(lowerPrefix.length());
            try {
                best = Math.max(best, Integer.parseInt(suffix));
            } catch (NumberFormatException ignored) {
                // e.g. a wildcard or unrelated node
            }
        }
        return best < 0 ? defaultLimit : best;
    }

    /** Convenience check for "current count is below the player's limit". */
    public boolean withinLimit(Player player, String prefix, String metaKey, int defaultLimit, int currentCount) {
        int limit = getLimit(player, prefix, metaKey, defaultLimit);
        return limit == UNLIMITED || currentCount < limit;
    }
}
