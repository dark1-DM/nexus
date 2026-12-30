package dev.nexus.guilds;

import java.util.Locale;

/**
 * Things a guild member can try to do. The lowest rank allowed for each is set in config.yml under
 * {@code ranks.<action>}; the leader can always do everything.
 */
public enum GuildAction {
    INVITE(GuildRank.OFFICER),
    KICK(GuildRank.OFFICER),
    PROMOTE(GuildRank.LEADER),
    SET_HOME(GuildRank.OFFICER),
    HOME(GuildRank.MEMBER),
    MOTD(GuildRank.OFFICER),
    DESCRIPTION(GuildRank.OFFICER),
    BANK_DEPOSIT(GuildRank.MEMBER),
    BANK_WITHDRAW(GuildRank.OFFICER),
    UPGRADE(GuildRank.LEADER),
    SETTINGS(GuildRank.LEADER),
    RENAME(GuildRank.LEADER),
    VAULT_PUT(GuildRank.MEMBER),
    VAULT_TAKE(GuildRank.OFFICER);

    private final GuildRank defaultRank;

    GuildAction(GuildRank defaultRank) {
        this.defaultRank = defaultRank;
    }

    public GuildRank defaultRank() {
        return defaultRank;
    }

    /** Key used in config.yml (for example {@code set-home}). */
    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
