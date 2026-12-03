package dev.nexus.homes;

/** Outcome of a home change; each maps to a message key in messages.yml. */
public enum HomeResult {
    CREATED("home.set"),
    MOVED("home.moved"),
    DELETED("home.deleted"),
    RENAMED("home.renamed"),
    ICON_CHANGED("home.icon-changed"),
    INVALID_NAME("error.invalid-name"),
    ALREADY_EXISTS("error.already-exists"),
    NOT_FOUND("error.not-found"),
    LIMIT_REACHED("error.limit-reached"),
    WORLD_DISABLED("error.world-disabled"),
    WORLD_LIMIT_REACHED("error.world-limit-reached"),
    NOT_LOADED("error.not-loaded");

    private final String messageKey;

    HomeResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == CREATED || this == MOVED || this == DELETED || this == RENAMED || this == ICON_CHANGED;
    }
}
