package dev.nexus.warps;

import java.util.Locale;

/** Which warps the warps menu and /warps list show. */
public enum WarpFilter {
    ALL, SERVER, PLAYER, MINE;

    public WarpFilter next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static WarpFilter parse(String s, WarpFilter def) {
        if (s == null) {
            return def;
        }
        for (WarpFilter f : values()) {
            if (f.id().equalsIgnoreCase(s)) {
                return f;
            }
        }
        return def;
    }
}
