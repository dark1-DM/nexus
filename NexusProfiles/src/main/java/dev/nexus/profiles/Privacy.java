package dev.nexus.profiles;

import java.util.Locale;

/** Who may open a profile. */
public enum Privacy {
    PUBLIC, FRIENDS, PRIVATE;

    public static Privacy parse(String text, Privacy def) {
        if (text == null) {
            return def;
        }
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return def;
        }
    }
}
