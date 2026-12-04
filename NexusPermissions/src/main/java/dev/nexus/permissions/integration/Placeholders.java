package dev.nexus.permissions.integration;

import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Calculator;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Optional;

/**
 * PlaceholderAPI (and NexusCore) placeholders, prefix {@code %nexus_perms_...%}:
 * prefix, suffix, primary_group, primary_group_display, groups, meta_&lt;key&gt;, in_group_&lt;group&gt;,
 * has_&lt;permission&gt;, track_&lt;track&gt; (the player's group on that track).
 */
public final class Placeholders {

    private Placeholders() {
    }

    public static void register(NexusPermissions plugin) {
        plugin.nexus().placeholders().register("perms", (offline, params) -> {
            Player p = offline == null ? null : offline.getPlayer();
            if (p == null) {
                return null;
            }
            Optional<Calculator.Result> r = plugin.manager().result(p.getUniqueId());
            if (r.isEmpty()) {
                return "";
            }
            Calculator.Result res = r.get();
            String key = params.toLowerCase(Locale.ROOT);
            return switch (key) {
                case "prefix" -> res.prefix() == null ? "" : res.prefix();
                case "suffix" -> res.suffix() == null ? "" : res.suffix();
                case "primary_group" -> res.primaryGroup() == null ? "" : res.primaryGroup();
                case "primary_group_display" -> res.primaryGroup() == null ? ""
                        : plugin.manager().group(res.primaryGroup()).map(g -> g.display()).orElse(res.primaryGroup());
                case "groups" -> String.join(", ", res.groups());
                default -> {
                    if (key.startsWith("meta_")) {
                        String v = res.meta().get(key.substring(5));
                        yield v == null ? "" : v;
                    }
                    if (key.startsWith("in_group_")) {
                        yield String.valueOf(res.groups().contains(key.substring(9)));
                    }
                    if (key.startsWith("has_")) {
                        yield String.valueOf(p.hasPermission(key.substring(4)));
                    }
                    if (key.startsWith("track_")) {
                        yield plugin.manager().track(key.substring(6)).map(t -> {
                            String best = "";
                            for (String g : t.groups()) {
                                if (res.groups().contains(g)) {
                                    best = g;
                                }
                            }
                            return best;
                        }).orElse("");
                    }
                    yield null;
                }
            };
        });
    }
}
