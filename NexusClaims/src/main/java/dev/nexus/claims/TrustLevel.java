package dev.nexus.claims;

import java.util.Locale;

/**
 * What a trusted player may do in a claim. Each level includes the ones before it.
 * ACCESS: doors, buttons, levers, beds. CONTAINER: + chests, furnaces and other containers, animals.
 * BUILD: + break and place blocks. MANAGER: + trust and untrust players and change flags.
 */
public enum TrustLevel {
    ACCESS, CONTAINER, BUILD, MANAGER;

    public boolean includes(TrustLevel other) {
        return ordinal() >= other.ordinal();
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public TrustLevel next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public static TrustLevel parse(String s) {
        if (s == null) {
            return null;
        }
        for (TrustLevel l : values()) {
            if (l.id().equalsIgnoreCase(s.trim())) {
                return l;
            }
        }
        return null;
    }
}
