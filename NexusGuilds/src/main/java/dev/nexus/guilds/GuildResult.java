package dev.nexus.guilds;

/** Outcome of a guild action; {@link #messageKey()} is the key in messages.yml shown to the player. */
public enum GuildResult {
    OK("guild.ok"),
    ALREADY_IN_GUILD("error.already-in-guild"),
    TARGET_IN_GUILD("error.target-in-guild"),
    NOT_IN_GUILD("error.not-in-guild"),
    NO_PERMISSION("error.no-rank"),
    INVALID_NAME("error.invalid-name"),
    INVALID_TAG("error.invalid-tag"),
    NAME_TAKEN("error.name-taken"),
    GUILD_FULL("error.guild-full"),
    NO_INVITE("error.no-invite"),
    ALREADY_INVITED("error.already-invited"),
    SELF("error.self"),
    NOT_MEMBER("error.not-member"),
    NOT_FOUND("error.guild-not-found"),
    NOT_OPEN("error.not-open"),
    LEADER_CANNOT_LEAVE("error.leader-cannot-leave"),
    TARGET_TOO_HIGH("error.target-too-high"),
    ALREADY_RANK("error.already-rank"),
    NO_ECONOMY("error.no-economy"),
    CANNOT_AFFORD("error.cannot-afford"),
    BANK_DISABLED("error.bank-disabled"),
    BANK_EMPTY("error.bank-insufficient"),
    BANK_FULL("error.bank-full"),
    INVALID_AMOUNT("error.invalid-amount"),
    MAX_LEVEL("error.max-level"),
    NO_HOME("error.no-home"),
    HOME_WORLD_MISSING("error.home-world-missing"),
    TEXT_TOO_LONG("error.text-too-long"),
    DISABLED("error.disabled"),
    FAILED("error.failed");

    private final String messageKey;

    GuildResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == OK;
    }
}
