package dev.nexus.chat;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.function.Function;

/**
 * One chat channel. {@code radius} 0 means everyone on the server; with a radius only players in the same world within that many
 * blocks hear it. {@code members}, when set, decides the audience instead (used by plugins that register their own channel).
 */
public record ChatChannel(String id, String label, String format, String permission, double radius, boolean network, boolean auto,
                          boolean staff, Function<Player, Collection<? extends Player>> members) {

    public ChatChannel withMembers(Function<Player, Collection<? extends Player>> m) {
        return new ChatChannel(id, label, format, permission, radius, network, auto, staff, m);
    }
}
