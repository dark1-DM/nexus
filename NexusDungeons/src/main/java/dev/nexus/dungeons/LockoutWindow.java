package dev.nexus.dungeons;

/** Which lockout window a moment falls into. Days are UTC days; weeks start on Monday (UTC). */
public final class LockoutWindow {

    private static final long DAY = 86_400_000L;

    private LockoutWindow() {
    }

    public static String key(DungeonDefinition.LockoutType type, long millis) {
        long day = Math.floorDiv(millis, DAY);
        return switch (type) {
            case DAILY -> "d" + day;
            case WEEKLY -> "w" + Math.floorDiv(day + 3, 7); // 1 January 1970 was a Thursday
            case NONE -> "";
        };
    }

    /** When the window that contains {@code millis} ends. */
    public static long end(DungeonDefinition.LockoutType type, long millis) {
        long day = Math.floorDiv(millis, DAY);
        return switch (type) {
            case DAILY -> (day + 1) * DAY;
            case WEEKLY -> (Math.floorDiv(day + 3, 7) * 7 + 7 - 3) * DAY;
            case NONE -> millis;
        };
    }
}
