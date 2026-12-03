package dev.nexus.claims;

import java.util.Locale;

/** Per-claim settings. Defaults come from config.yml (flags.defaults). */
public enum ClaimFlag {
    /** Players can hurt each other inside the claim. */
    PVP,
    /** Explosions (creepers, TNT, beds in the nether...) break blocks in the claim. */
    EXPLOSIONS,
    /** Fire spreads and burns blocks in the claim. */
    FIRE_SPREAD,
    /** Hostile mobs spawn naturally in the claim. */
    MOB_SPAWNING,
    /** Endermen, withers, ravagers and other mobs change blocks in the claim. */
    MOB_GRIEFING,
    /** Everyone can use doors, buttons, levers and pressure plates. */
    PUBLIC_ACCESS,
    /** Everyone can open containers. */
    PUBLIC_CONTAINERS;

    public String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static ClaimFlag parse(String s) {
        if (s == null) {
            return null;
        }
        for (ClaimFlag f : values()) {
            if (f.id().equalsIgnoreCase(s.trim()) || f.name().equalsIgnoreCase(s.trim())) {
                return f;
            }
        }
        return null;
    }
}
