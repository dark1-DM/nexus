package dev.nexus.guilds;

import java.util.Locale;

/** Ranks inside a guild, lowest to highest. */
public enum GuildRank {
    MEMBER, OFFICER, LEADER;

    public boolean atLeast(GuildRank other) {
        return ordinal() >= other.ordinal();
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static GuildRank parse(String text, GuildRank def) {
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
