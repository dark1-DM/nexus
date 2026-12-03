package dev.nexus.core.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Command argument helpers shared by the Nexus plugins. */
public final class PlayerArgs {

    private PlayerArgs() {
    }

    /**
     * Finds a player by name, online first, then in NexusCore's player records (off the main thread). Runs
     * {@code action} on the main thread with the UUID and correct name, or tells the sender the player wasn't found.
     */
    public static void resolve(Plugin plugin, NexusAPI nexus, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        if (name == null || !name.matches("[A-Za-z0-9_.]{1,16}")) {
            nexus.coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", String.valueOf(name)));
            return;
        }
        nexus.players().lookup(name).whenComplete((found, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null || found == null || found.isEmpty()) {
                nexus.coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            } else {
                action.accept(found.get().uuid(), found.get().name());
            }
        }));
    }

    /** Names of online players starting with the typed text (for tab completion). */
    public static List<String> online(Plugin plugin, String typed) {
        String t = typed == null ? "" : typed.toLowerCase(java.util.Locale.ROOT);
        List<String> out = new ArrayList<>();
        plugin.getServer().getOnlinePlayers().forEach(p -> {
            if (p.getName().toLowerCase(java.util.Locale.ROOT).startsWith(t)) {
                out.add(p.getName());
            }
        });
        return out;
    }
}
