package dev.nexus.core.flag;

/**
 * A region/area flag a plugin wants other systems to know about, e.g. {@code nexus-pvp} or {@code instance-no-build}.
 *
 * @param id          lower-case id, letters, digits and dashes
 * @param owner       plugin that registered it
 * @param description shown in admin menus
 * @param defaultAllow value used when no region sets the flag
 * @since API 10
 */
public record FlagDefinition(String id, String owner, String description, boolean defaultAllow) {
    public FlagDefinition {
        if (id == null || !id.matches("[a-z0-9][a-z0-9-]{0,47}")) {
            throw new IllegalArgumentException("flag id must be lower-case letters, digits and dashes (max 48): " + id);
        }
    }
}
