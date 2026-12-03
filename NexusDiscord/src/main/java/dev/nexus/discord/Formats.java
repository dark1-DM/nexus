package dev.nexus.discord;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns the formats in formats.yml into {@link DiscordMessage}s, filling in {placeholders}. */
public final class Formats {

    /**
     * Placeholder values. {@link #put} is for text players can influence: it is escaped where Discord renders
     * markdown (content, descriptions, field values) and mentions are always defused. {@link #raw} is used as it is.
     */
    public static final class Values {
        private final Map<String, String> map = new LinkedHashMap<>();
        private final java.util.Set<String> untrusted = new java.util.HashSet<>();

        public Values put(String key, Object value) {
            map.put(key, String.valueOf(value == null ? "" : value));
            untrusted.add(key);
            return this;
        }

        public Values raw(String key, Object value) {
            map.put(key, String.valueOf(value == null ? "" : value));
            untrusted.remove(key);
            return this;
        }

        /** The value as given (not escaped). */
        public String get(String key) {
            return map.get(key);
        }

        String value(String key, boolean markdown) {
            String v = map.get(key);
            if (v == null || !untrusted.contains(key)) {
                return v;
            }
            return markdown ? escape(v) : defuse(v);
        }
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z0-9_]+)}");

    private final ConfigFile file;

    public Formats(ConfigFile file) {
        this.file = file;
    }

    public String serverName() {
        return file.getString("server-name", "Minecraft");
    }

    /** Stops @everyone / @here / user mentions without escaping anything else (for places without markdown). */
    public static String defuse(String s) {
        return s.replace("@", "@\u200B");
    }

    /** Escapes Discord markdown and stops @everyone / @here / user mentions from players' text. */
    public static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("\\*_~`|>#[]()-".indexOf(c) >= 0) {
                out.append('\\');
            }
            out.append(c);
            if (c == '@') {
                out.append('​'); // zero-width space: shows as @, can't ping
            }
        }
        return out.toString();
    }

    static String fill(String template, Values values) {
        return fill(template, values, true);
    }

    /** {@code markdown}: the text is shown with Discord markdown (content, descriptions, field values). */
    static String fill(String template, Values values, boolean markdown) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.value(m.group(1), markdown);
            m.appendReplacement(sb, Matcher.quoteReplacement(v != null ? v : m.group()));
        }
        m.appendTail(sb);
        return sb.toString().replace("\\n", "\n");
    }

    /** A reply text from {@code replies.<key>}. */
    public String reply(String key, Values values) {
        return cut(fill(file.getString("replies." + key, ""), values), 2000);
    }

    /** The message for a format, or null when the format sends nothing. */
    public DiscordMessage render(String format, Values values) {
        ConfigurationSection s = file.getSection("formats." + format);
        if (s == null) {
            return null;
        }
        String content = cut(fill(s.getString("content", ""), values), 2000);
        DiscordMessage.Embed embed = null;
        ConfigurationSection e = s.getConfigurationSection("embed");
        if (e != null) {
            List<DiscordMessage.Field> fields = new ArrayList<>();
            for (Map<?, ?> f : e.getMapList("fields")) {
                String name = cut(fill(String.valueOf(f.containsKey("name") ? f.get("name") : ""), values, false), 256);
                String value = cut(fill(String.valueOf(f.containsKey("value") ? f.get("value") : ""), values), 1024);
                if (!name.isBlank() && !value.isBlank() && fields.size() < 25) {
                    fields.add(new DiscordMessage.Field(name, value, Boolean.TRUE.equals(f.get("inline"))));
                }
            }
            embed = new DiscordMessage.Embed(
                    cut(fill(e.getString("title", ""), values, false), 256),
                    cut(fill(e.getString("description", ""), values), 4096),
                    url(fill(e.getString("url", ""), values, false)),
                    color(e.getString("color", "")),
                    cut(fill(e.getString("author.name", ""), values, false), 256),
                    url(fill(e.getString("author.icon", ""), values, false)),
                    url(fill(e.getString("author.url", ""), values, false)),
                    url(fill(e.getString("thumbnail", ""), values, false)),
                    url(fill(e.getString("image", ""), values, false)),
                    List.copyOf(fields),
                    cut(fill(e.getString("footer.text", ""), values, false), 2048),
                    url(fill(e.getString("footer.icon", ""), values, false)),
                    e.getBoolean("timestamp", false) ? Instant.now() : null);
            if (embed.isEmpty()) {
                embed = null;
            }
        }
        DiscordMessage msg = new DiscordMessage(content, embed, null, null);
        return msg.isEmpty() ? null : msg;
    }

    private static String url(String s) {
        String t = s.trim();
        return t.startsWith("https://") || t.startsWith("http://") ? t : "";
    }

    static int color(String hex) {
        String h = hex == null ? "" : hex.trim().replace("#", "");
        return h.matches("[0-9a-fA-F]{6}") ? Integer.parseInt(h, 16) : -1;
    }

    static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
