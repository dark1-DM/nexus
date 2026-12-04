package dev.nexus.permissions.model;

import java.util.List;
import java.util.Locale;

/** A permission group. Immutable: a change makes a new instance. Higher {@code weight} wins conflicts. */
public record Group(String name, int weight, String displayName, List<PermNode> nodes) {

    public Group {
        name = name.toLowerCase(Locale.ROOT);
        displayName = displayName == null || displayName.isBlank() ? null : displayName;
        nodes = List.copyOf(nodes);
    }

    public String display() {
        return displayName != null ? displayName : name;
    }

    public Group withNodes(List<PermNode> nodes) {
        return new Group(name, weight, displayName, nodes);
    }

    public Group withWeight(int weight) {
        return new Group(name, weight, displayName, nodes);
    }

    public Group withDisplayName(String displayName) {
        return new Group(name, weight, displayName, nodes);
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_-]{1,36}");
    }
}
