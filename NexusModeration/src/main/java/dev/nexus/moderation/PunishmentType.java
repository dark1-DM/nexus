package dev.nexus.moderation;

/** What was done to a player. Bans and mutes stay active until they expire or are lifted; warnings count toward escalation. */
public enum PunishmentType {
    BAN, MUTE, WARN, KICK;

    public boolean lasting() {
        return this == BAN || this == MUTE;
    }
}
