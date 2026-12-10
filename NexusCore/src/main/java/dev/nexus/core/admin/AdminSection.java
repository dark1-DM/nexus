package dev.nexus.core.admin;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

/**
 * A tile another plugin adds to the NexusAdmin hub. {@code open} runs on the main thread when an admin clicks it.
 *
 * @since API 10
 */
public record AdminSection(String id, String owner, String title, String description, Material icon,
                           String permission, Consumer<Player> open) {
    public AdminSection {
        if (id == null || !id.matches("[a-z0-9][a-z0-9-]{0,47}")) {
            throw new IllegalArgumentException("section id must be lower-case letters, digits and dashes: " + id);
        }
    }
}
