package dev.nexus.quests;

/** Outcome of claiming, accepting or abandoning a quest. */
public enum QuestResult {
    CLAIMED("quest.claimed"),
    ACCEPTED("quest.accepted"),
    ABANDONED("quest.abandoned"),
    NOT_COMPLETED("error.not-completed"),
    ALREADY_CLAIMED("error.already-claimed"),
    ALREADY_ACTIVE("error.already-active"),
    NO_SPACE("error.no-space"),
    NOT_ACTIVE("error.not-active"),
    LOCKED("error.locked"),
    COOLDOWN("error.cooldown"),
    AT_NPC("error.at-npc"),
    NOT_LOADED("error.not-loaded");

    private final String messageKey;

    QuestResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }
}
