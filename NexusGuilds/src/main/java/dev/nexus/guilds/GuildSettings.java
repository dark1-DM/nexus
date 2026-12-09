package dev.nexus.guilds;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Values from config.yml, read once per reload. */
public record GuildSettings(Pattern namePattern, Pattern tagPattern, int maxDescriptionLength, int maxMotdLength,
                            double createCost, double renameCost, double setTagCost, int inviteExpireSeconds,
                            boolean friendlyFireToggle, boolean defaultFriendlyFire, boolean allowOpenGuilds,
                            boolean bankEnabled, double maxBankBalance, List<Double> quickAmounts,
                            Map<Integer, Level> levels, Map<GuildAction, GuildRank> ranks,
                            int teleportDelay, int teleportCooldown, boolean chatEnabled, int logSize,
                            int minNameLength, List<String> blockedNames, int topSize) {

    /** One guild level: how many members fit and what reaching it costs. */
    public record Level(int level, int maxMembers, double cost) {
    }

    public static GuildSettings from(ConfigFile config) {
        Pattern name = compile(config.getString("guild.name-pattern", "[A-Za-z0-9_-]{3,16}"), "[A-Za-z0-9_-]{3,16}");
        Pattern tag = compile(config.getString("guild.tag-pattern", "[A-Za-z0-9]{2,5}"), "[A-Za-z0-9]{2,5}");
        Map<Integer, Level> levels = new TreeMap<>();
        ConfigurationSection section = config.getSection("levels");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    int lvl = Integer.parseInt(key);
                    ConfigurationSection l = section.getConfigurationSection(key);
                    if (l != null && lvl >= 1) {
                        levels.put(lvl, new Level(lvl, Math.max(2, l.getInt("max-members", 10)), Math.max(0, l.getDouble("cost", 0))));
                    }
                } catch (NumberFormatException ignored) {
                    // not a level number
                }
            }
        }
        if (levels.isEmpty()) {
            levels.put(1, new Level(1, 10, 0));
        }
        Map<GuildAction, GuildRank> ranks = new EnumMap<>(GuildAction.class);
        for (GuildAction action : GuildAction.values()) {
            ranks.put(action, GuildRank.parse(config.getString("ranks." + action.key(), action.defaultRank().id()), action.defaultRank()));
        }
        List<Double> quick = new ArrayList<>();
        for (Object o : config.raw().getList("bank.quick-amounts", List.of(100, 1000, 10000))) {
            if (o instanceof Number n && n.doubleValue() > 0) {
                quick.add(n.doubleValue());
            }
        }
        return new GuildSettings(name, tag, Math.max(10, config.getInt("guild.max-description-length", 64)),
                Math.max(10, config.getInt("guild.max-motd-length", 80)),
                Math.max(0, config.getDouble("costs.create", 0)), Math.max(0, config.getDouble("costs.rename", 0)),
                Math.max(0, config.getDouble("costs.set-tag", 0)), Math.max(5, config.getInt("guild.invite-expire-seconds", 120)),
                config.getBoolean("guild.allow-friendly-fire-toggle", true), config.getBoolean("guild.default-friendly-fire", false),
                config.getBoolean("guild.allow-open-guilds", true), config.getBoolean("bank.enabled", true),
                Math.max(0, config.getDouble("bank.max-balance", 0)), quick, levels, ranks,
                config.getInt("home.delay-seconds", -1), Math.max(0, config.getInt("home.cooldown-seconds", 10)),
                config.getBoolean("chat.enabled", true), Math.max(5, config.getInt("log.size", 15)),
                Math.max(1, config.getInt("guild.min-name-length", 3)),
                config.getStringList("guild.blocked-names").stream().map(s -> s.toLowerCase(java.util.Locale.ROOT)).toList(),
                Math.max(5, config.getInt("top.size", 50)));
    }

    private static Pattern compile(String regex, String fallback) {
        try {
            return Pattern.compile(regex);
        } catch (java.util.regex.PatternSyntaxException e) {
            return Pattern.compile(fallback);
        }
    }

    public Level level(int level) {
        Level l = levels.get(level);
        return l != null ? l : levels.get(levels.keySet().stream().max(Integer::compare).orElse(1));
    }

    public Level nextLevel(int level) {
        return levels.get(level + 1);
    }

    public GuildRank minimum(GuildAction action) {
        return ranks.getOrDefault(action, action.defaultRank());
    }
}
