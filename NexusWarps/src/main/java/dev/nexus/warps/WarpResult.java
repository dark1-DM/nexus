package dev.nexus.warps;

/** Outcome of a warp change; each maps to a message key in messages.yml. */
public enum WarpResult {
    CREATED("warp.created"),
    MOVED("warp.moved"),
    DELETED("warp.deleted"),
    RENAMED("warp.renamed"),
    ICON_CHANGED("warp.icon-changed"),
    DESCRIPTION_CHANGED("warp.description-changed"),
    MADE_PUBLIC("warp.made-public"),
    MADE_PRIVATE("warp.made-private"),
    PERMISSION_CHANGED("warp.permission-changed"),
    CATEGORY_CHANGED("warp.category-changed"),
    COST_CHANGED("warp.cost-changed"),
    INVALID_NAME("error.invalid-name"),
    ALREADY_EXISTS("error.already-exists"),
    NOT_FOUND("error.not-found"),
    NOT_ALLOWED("error.not-allowed"),
    LIMIT_REACHED("error.limit-reached"),
    WORLD_DISABLED("error.world-disabled"),
    PLAYER_WARPS_DISABLED("error.player-warps-disabled"),
    DESCRIPTION_TOO_LONG("error.description-too-long"),
    NOT_ENOUGH_MONEY("error.not-enough-money"),
    NOT_A_SERVER_WARP("error.not-a-server-warp"),
    UNKNOWN_CATEGORY("error.unknown-category"),
    COST_TOO_HIGH("error.cost-too-high"),
    INVALID_COST("error.invalid-cost");

    private final String messageKey;

    WarpResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return ordinal() <= COST_CHANGED.ordinal();
    }
}
