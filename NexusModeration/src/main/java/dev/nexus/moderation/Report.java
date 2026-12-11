package dev.nexus.moderation;

import java.util.UUID;

/** A player report. {@code resolvedAt} 0 means still open. */
public record Report(long id, UUID reporter, String reporterName, UUID target, String targetName, String reason,
                     long createdAt, long resolvedAt, String resolvedBy) {
    public boolean open() {
        return resolvedAt == 0;
    }
}
