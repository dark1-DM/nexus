package dev.nexus.moderation;

import java.util.UUID;

/** One row of the punishment log. {@code expiresAt} 0 means permanent; {@code liftedAt} 0 means not lifted. */
public record Punishment(long id, PunishmentType type, UUID target, String targetName, UUID staff, String staffName,
                         String reason, long createdAt, long expiresAt, long liftedAt, String liftedBy) {

    public boolean active(long now) {
        return type.lasting() && liftedAt == 0 && (expiresAt == 0 || expiresAt > now);
    }

    public boolean permanent() {
        return expiresAt == 0;
    }
}
