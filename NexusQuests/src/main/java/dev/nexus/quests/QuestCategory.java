package dev.nexus.quests;

import java.util.Locale;

/**
 * The kind of quest. Daily and weekly quests are handed out each period; story quests are done once and usually form a
 * chain; repeatable quests can be done again after a cooldown; permanent quests are one-time side quests.
 */
public enum QuestCategory {
    DAILY, WEEKLY, STORY, REPEATABLE, PERMANENT;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Done once (their progress is kept forever). */
    public boolean once() {
        return this == STORY || this == PERMANENT;
    }

    public static QuestCategory parse(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        if (v.equalsIgnoreCase("side") || v.equalsIgnoreCase("one-time")) {
            return PERMANENT;
        }
        for (QuestCategory c : values()) {
            if (c.id().equalsIgnoreCase(v)) {
                return c;
            }
        }
        return null;
    }
}
