package dev.nexus.core.placeholder;

import dev.nexus.core.api.NexusAPI;
import org.bukkit.OfflinePlayer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands placeholders in free text for plugins that draw text outside the chat (holograms, scoreboards, NPC names).
 * {@code %nexus_...%} is answered by the Nexus registry directly, so it works without PlaceholderAPI; everything else
 * goes to PlaceholderAPI when it is installed.
 *
 * @since API 10
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class TextPlaceholders {

    private static final Pattern NEXUS = Pattern.compile("%nexus_([A-Za-z0-9_]+)%");

    private TextPlaceholders() {
    }

    public static String apply(NexusAPI nexus, OfflinePlayer player, String text) {
        if (text == null || text.indexOf('%') < 0) {
            return text;
        }
        String out = text;
        if (out.contains("%nexus_")) {
            Matcher m = NEXUS.matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String value = nexus.placeholders().resolve(player, m.group(1));
                m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? m.group() : value));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out.indexOf('%') < 0 ? out : nexus.integrations().applyPlaceholders(player, out);
    }
}
