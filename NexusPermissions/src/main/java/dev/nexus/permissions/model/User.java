package dev.nexus.permissions.model;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** A player's own permission data. Immutable: a change makes a new instance. */
public record User(UUID uuid, String name, String primaryGroup, List<PermNode> nodes) {

    public User {
        primaryGroup = primaryGroup == null || primaryGroup.isBlank() ? null : primaryGroup.toLowerCase(Locale.ROOT);
        nodes = List.copyOf(nodes);
    }

    public User withNodes(List<PermNode> nodes) {
        return new User(uuid, name, primaryGroup, nodes);
    }

    public User withName(String name) {
        return new User(uuid, name, primaryGroup, nodes);
    }

    public User withPrimaryGroup(String primaryGroup) {
        return new User(uuid, name, primaryGroup, nodes);
    }
}
