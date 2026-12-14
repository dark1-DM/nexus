package dev.nexus.classes;

import java.util.HashMap;
import java.util.Map;

/** What the server knows about one player's classes. Lives in memory while they are online. */
public final class PlayerClass {

    public static final class Progress {
        public int level = 1;
        public double xp;
        public double total;
        public long casts;
        public String spec = "";
        public final String[] loadout = new String[5];
    }

    public String current;
    public long chosenAt;
    public int selectedSlot;
    public final Map<String, Progress> progress = new HashMap<>();

    public Progress current() {
        return current == null ? null : progress.get(current);
    }
}
