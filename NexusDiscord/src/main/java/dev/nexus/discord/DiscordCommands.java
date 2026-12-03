package dev.nexus.discord;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * The commands people type in Discord (!status, !players, !profile, !me). Only the decisions live here; the DiscordSRV
 * bridge feeds messages in and sends the replies, so this works (and is tested) without Discord.
 */
public final class DiscordCommands {

    /** A parsed command that passed the channel and role checks. */
    public record Parsed(String command, String[] args, boolean needsLink) {
    }

    /** The result of {@link #check}: a command to run, a reply to send right away, or nothing (not a command). */
    public record Check(Parsed parsed, String reply) {
        static final Check IGNORE = new Check(null, null);
    }

    private final NexusDiscord plugin;

    public DiscordCommands(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    private ConfigFile config() {
        return plugin.settingsFile();
    }

    public String prefix() {
        return config().getString("discord-commands.prefix", "!");
    }

    /**
     * Checks a Discord message. {@code channelKeys} are the channel's id and DiscordSRV game channel name;
     * {@code roles} the author's role names and ids. Safe on any thread.
     */
    public Check check(String content, Set<String> channelKeys, Set<String> roles) {
        if (!config().getBoolean("discord-commands.enabled", true) || content == null) {
            return Check.IGNORE;
        }
        String prefix = prefix();
        String text = content.trim();
        if (prefix.isEmpty() || !text.startsWith(prefix) || text.length() == prefix.length()) {
            return Check.IGNORE;
        }
        String[] parts = text.substring(prefix.length()).trim().split("\\s+");
        String command = parts[0].toLowerCase(Locale.ROOT);
        String base = "discord-commands.commands." + command;
        if (config().getSection(base) == null || !config().getBoolean(base + ".enabled", true)) {
            return Check.IGNORE;
        }
        List<String> channels = config().getStringList("discord-commands.channels");
        if (!channels.isEmpty() && channels.stream().noneMatch(c -> containsIgnoreCase(channelKeys, c))) {
            return Check.IGNORE;
        }
        List<String> needed = config().getStringList(base + ".roles");
        if (!needed.isEmpty() && needed.stream().noneMatch(r -> containsIgnoreCase(roles, r))) {
            return new Check(null, plugin.formats().reply("no-role",
                    new Formats.Values().put("prefix", prefix).put("command", command)));
        }
        String[] args = new String[parts.length - 1];
        System.arraycopy(parts, 1, args, 0, args.length);
        boolean link = config().getBoolean(base + ".require-linked", false) || command.equals("me");
        return new Check(new Parsed(command, args, link), null);
    }

    private static boolean containsIgnoreCase(Set<String> set, String value) {
        String v = value == null ? "" : value.trim();
        return set.stream().anyMatch(s -> s != null && s.equalsIgnoreCase(v));
    }

    /**
     * The reply to a checked command. {@code linked} is the author's linked Minecraft account (null when not linked).
     * Call on the main thread (it reads placeholders and the player list).
     */
    public String reply(Parsed parsed, UUID linked) {
        String prefix = prefix();
        if (parsed.needsLink() && linked == null) {
            return plugin.formats().reply("not-linked", new Formats.Values().put("prefix", prefix));
        }
        Formats.Values v = plugin.discord().base().put("prefix", prefix);
        switch (parsed.command()) {
            case "status" -> {
                return plugin.formats().reply("status", v.raw("tps", ServerInfo.tps())
                        .raw("uptime", plugin.nexus().time().formatMillis(ServerInfo.uptimeMillis())));
            }
            case "players" -> {
                if (ServerInfo.visibleCount() == 0) {
                    return plugin.formats().reply("players-none", v);
                }
                return plugin.formats().reply("players",
                        v.raw("players", ServerInfo.players(config().getInt("status.max-names", 20))));
            }
            case "profile", "me" -> {
                OfflinePlayer target;
                if (parsed.command().equals("me")) {
                    target = Bukkit.getOfflinePlayer(linked);
                } else if (parsed.args().length == 0) {
                    if (linked == null) {
                        return plugin.formats().reply("profile-usage", v);
                    }
                    target = Bukkit.getOfflinePlayer(linked);
                } else {
                    String name = parsed.args()[0];
                    target = Bukkit.getPlayerExact(name);
                    if (target == null) {
                        target = Bukkit.getOfflinePlayerIfCached(name);
                    }
                    if (target == null || (!target.isOnline() && !target.hasPlayedBefore())) {
                        return plugin.formats().reply("profile-unknown", v.put("player", name));
                    }
                }
                return profile(target, v);
            }
            default -> {
                return null;
            }
        }
    }

    private String profile(OfflinePlayer target, Formats.Values v) {
        v.put("player", target.getName() == null ? target.getUniqueId().toString() : target.getName());
        for (String key : config().getKeys("discord-commands.profile")) {
            String id = config().getString("discord-commands.profile." + key, "");
            String value = null;
            try {
                value = id.isBlank() ? null : plugin.nexus().placeholders().resolve(target, id);
            } catch (RuntimeException ignored) {
                // a plugin that can't answer for this player shows "-"
            }
            v.put(key, value == null || value.isBlank() ? "-" : stripTags(value));
        }
        return plugin.formats().reply("profile", v);
    }

    /** Placeholder values may carry MiniMessage colours; Discord shows plain text. */
    static String stripTags(String s) {
        return net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().stripTags(s).replaceAll("§[0-9a-fk-orx]", "");
    }
}
