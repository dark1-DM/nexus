package dev.nexus.chat;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Values from config.yml. */
public record ChatSettings(List<ChatChannel> channels, String defaultChannel, String whisperTo, String whisperFrom, String spyFormat,
                           boolean filterEnabled, List<String> bannedWords, String censor, boolean blockMessageOnWord, int capsPercent,
                           int capsMinLength, int repeatSeconds, boolean blockLinks, boolean mentions, boolean colors) {

    static final Pattern URL = Pattern.compile("(?i)\\b((https?://|www\\.)\\S+|[a-z0-9-]+\\.(com|net|org|gg|io|me|tv|xyz|ru|de|nl)\\b)");

    public static ChatSettings from(ConfigFile f) {
        List<ChatChannel> channels = new ArrayList<>();
        ConfigurationSection sec = f.getSection("channels");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection c = sec.getConfigurationSection(id);
                if (c == null) {
                    continue;
                }
                channels.add(new ChatChannel(id.toLowerCase(Locale.ROOT), c.getString("label", id), c.getString("format", "<gray><player><dark_gray>: <white><message>"),
                        c.getString("permission", ""), Math.max(0, c.getDouble("radius", 0)), c.getBoolean("network", false),
                        c.getBoolean("auto-join", true), c.getBoolean("staff", false), null));
            }
        }
        return new ChatSettings(List.copyOf(channels), f.getString("default-channel", "global").toLowerCase(Locale.ROOT),
                f.getString("whisper.to", "<dark_gray>[<gray>me <dark_gray>→ <white><target><dark_gray>] <white><message>"),
                f.getString("whisper.from", "<dark_gray>[<white><player> <dark_gray>→ <gray>me<dark_gray>] <white><message>"),
                f.getString("whisper.spy", "<dark_gray>[<red>spy<dark_gray>] <gray><player> → <target>: <message>"),
                f.getBoolean("filter.enabled", true), f.getStringList("filter.banned-words").stream().map(w -> w.toLowerCase(Locale.ROOT)).toList(),
                f.getString("filter.censor", "*"), f.getBoolean("filter.block-message", false), Math.max(0, f.getInt("filter.caps-percent", 70)),
                Math.max(1, f.getInt("filter.caps-min-length", 8)), Math.max(0, f.getInt("filter.repeat-seconds", 10)),
                f.getBoolean("filter.block-links", true), f.getBoolean("mentions.enabled", true), f.getBoolean("allow-color-codes", true));
    }
}
