package dev.nexus.core.integration;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.entity.Player;

/** LuckPerms access. Only loaded when LuckPerms is installed. */
final class LuckPermsHook {

    private LuckPermsHook() {
    }

    static String metaValue(Player player, String key) {
        LuckPerms api = LuckPermsProvider.get();
        User user = api.getUserManager().getUser(player.getUniqueId());
        if (user == null) {
            return null;
        }
        return user.getCachedData().getMetaData().getMetaValue(key);
    }

    /** Adds a permission node to the user (LuckPerms saves it in its own storage, off the main thread). */
    static void addPermission(java.util.UUID uuid, String node) {
        LuckPermsProvider.get().getUserManager().modifyUser(uuid, user -> user.data().add(Node.builder(node).build()));
    }

    static String primaryGroup(Player player) {
        LuckPerms api = LuckPermsProvider.get();
        User user = api.getUserManager().getUser(player.getUniqueId());
        return user == null ? null : user.getPrimaryGroup();
    }
}
