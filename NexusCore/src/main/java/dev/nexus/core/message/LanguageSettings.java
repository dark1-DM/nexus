package dev.nexus.core.message;

import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * Which language messages are shown in. Shared by every {@link MessageBundle}.
 * <p>
 * {@code language} (config.yml) picks the server language. Translations are optional YAML files next to a plugin's
 * messages file: {@code plugins/<Plugin>/lang/messages_de.yml}. They only need the keys that differ; missing keys
 * fall back to messages.yml. With {@code per-player-language: true} each player sees the language of their game
 * client when a translation for it exists ({@code de_de} first, then {@code de}).
 */
public final class LanguageSettings {

    private volatile String serverLanguage = "en";
    private volatile boolean perPlayer;

    public void configure(String language, boolean perPlayer) {
        this.serverLanguage = normalize(language == null || language.isBlank() ? "en" : language);
        this.perPlayer = perPlayer;
    }

    public String serverLanguage() {
        return serverLanguage;
    }

    public boolean perPlayer() {
        return perPlayer;
    }

    /** Language codes to try for a viewer, most specific first (e.g. "de_de", "de"); never null. */
    public String[] candidates(Player viewer) {
        String lang = serverLanguage;
        if (perPlayer && viewer != null) {
            Locale locale = viewer.locale();
            if (locale != null && !locale.getLanguage().isEmpty()) {
                String full = normalize(locale.toString());
                String base = normalize(locale.getLanguage());
                return full.equals(base) ? new String[]{base, lang} : new String[]{full, base, lang};
            }
        }
        int us = lang.indexOf('_');
        return us > 0 ? new String[]{lang, lang.substring(0, us)} : new String[]{lang};
    }

    static String normalize(String code) {
        return code.toLowerCase(Locale.ROOT).replace('-', '_').strip();
    }
}
