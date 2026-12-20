package dev.nexus.votes;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Values from config.yml. Reward sections stay in the config and are parsed when they are paid. */
public record VoteSettings(boolean listen, String host, int port, String token, int queueExpireDays, int maxAgeDays, int addressLimit, ZoneId zone,
                           boolean announce, List<Site> sites, List<Integer> streakMilestones, List<Integer> goals) {

    /** A place to vote. */
    public record Site(String name, String url, Material icon) {
    }

    public static VoteSettings from(ConfigFile f) {
        ZoneId zone;
        try {
            zone = ZoneId.of(f.getString("timezone", "UTC"));
        } catch (DateTimeException e) {
            zone = ZoneId.of("UTC");
        }
        List<Site> sites = new ArrayList<>();
        ConfigurationSection s = f.getSection("sites");
        if (s != null) {
            for (String key : s.getKeys(false)) {
                ConfigurationSection one = s.getConfigurationSection(key);
                if (one == null || one.getString("url", "").isBlank()) {
                    continue;
                }
                Material icon = Material.matchMaterial(one.getString("icon", "PAPER"));
                sites.add(new Site(one.getString("name", key), one.getString("url", ""), icon == null ? Material.PAPER : icon));
            }
        }
        return new VoteSettings(f.getBoolean("listener.enabled", true), f.getString("listener.host", "0.0.0.0"), f.getInt("listener.port", 8192),
                f.getString("listener.token", ""), Math.max(1, f.getInt("queue-expire-days", 30)), Math.max(1, f.getInt("listener.max-age-days", 7)),
                Math.max(0, f.getInt("same-address-limit", 3)), zone, f.getBoolean("announce", true), List.copyOf(sites), numbers(f.getSection("streak-rewards")),
                numbers(f.getSection("goals")));
    }

    private static List<Integer> numbers(ConfigurationSection s) {
        java.util.TreeSet<Integer> out = new java.util.TreeSet<>();
        if (s != null) {
            for (String k : s.getKeys(false)) {
                try {
                    int n = Integer.parseInt(k.trim());
                    if (n > 0) {
                        out.add(n);
                    }
                } catch (NumberFormatException ignored) {
                    // not a number, not a milestone
                }
            }
        }
        return List.copyOf(out);
    }
}
