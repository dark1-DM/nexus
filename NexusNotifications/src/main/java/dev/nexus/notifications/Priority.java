package dev.nexus.notifications;

/** HIGH ignores do-not-disturb and the live rate limit; LOW never interrupts (inbox only while rate limited). */
public enum Priority {
    LOW, NORMAL, HIGH;

    public static Priority parse(String s, Priority fallback) {
        try {
            return valueOf(s.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
