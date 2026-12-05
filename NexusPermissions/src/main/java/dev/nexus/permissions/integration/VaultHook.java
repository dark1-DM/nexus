package dev.nexus.permissions.integration;

import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager;
import dev.nexus.permissions.model.Calculator;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.User;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Vault's Permission and Chat services backed by NexusPermissions, so plugins that use Vault (shops, chat formatters,
 * rank-up plugins) read and change NexusPermissions data.
 * <p>
 * Online players are answered from memory. Vault's API has no asynchronous calls, so a question about an offline
 * player loads that player from the database on the calling thread (at most 2 seconds). Changes made through Vault are
 * written in the background and return true at once, like other permission plugins do.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class VaultHook {

    private final NexusPermissions plugin;
    private VaultPermission permission;
    private VaultChat chat;

    public VaultHook(NexusPermissions plugin) {
        this.plugin = plugin;
    }

    public void register() {
        permission = new VaultPermission();
        chat = new VaultChat(permission);
        Bukkit.getServicesManager().register(Permission.class, permission, plugin, ServicePriority.Highest);
        Bukkit.getServicesManager().register(Chat.class, chat, plugin, ServicePriority.Highest);
        plugin.getLogger().info("Registered with Vault as the permission and chat provider.");
    }

    public void unregister() {
        if (permission != null) {
            Bukkit.getServicesManager().unregister(Permission.class, permission);
        }
        if (chat != null) {
            Bukkit.getServicesManager().unregister(Chat.class, chat);
        }
    }

    private PermissionsManager m() {
        return plugin.manager();
    }

    private static String world(String world) {
        if (world != null && !world.isBlank()) {
            return world;
        }
        return Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
    }

    @SuppressWarnings("deprecation")
    private Optional<User> user(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return user(online.getUniqueId());
        }
        return user(Bukkit.getOfflinePlayer(name).getUniqueId());
    }

    private Optional<User> user(UUID uuid) {
        Optional<User> cached = m().user(uuid);
        if (cached.isPresent()) {
            return cached;
        }
        try {
            return m().lookup(uuid).get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            plugin.getLogger().warning("Vault asked about offline player " + uuid + " but the database didn't answer: " + e);
            return Optional.empty();
        }
    }

    private Calculator.Result result(User user, String world) {
        Player online = Bukkit.getPlayer(user.uuid());
        if (online != null && (world == null || online.getWorld().getName().equalsIgnoreCase(world))) {
            Optional<Calculator.Result> r = m().result(user.uuid());
            if (r.isPresent()) {
                return r.get();
            }
        }
        return m().calculate(user, world(world));
    }

    private PermNode inWorld(PermNode node, String world) {
        return world == null || world.isBlank() ? node : node.withContext(PermNode.GLOBAL, world);
    }

    private final class VaultPermission extends Permission {

        VaultPermission() {
            this.plugin = VaultHook.this.plugin;
        }

        @Override
        public String getName() {
            return "NexusPermissions";
        }

        @Override
        public boolean isEnabled() {
            return VaultHook.this.plugin.isEnabled();
        }

        @Override
        public boolean hasSuperPermsCompat() {
            return true;
        }

        @Override
        public boolean hasGroupSupport() {
            return true;
        }

        @Override
        public boolean playerHas(String world, String player, String permission) {
            return user(player).map(u -> has(u, world, permission)).orElse(false);
        }

        @Override
        public boolean playerHas(String world, OfflinePlayer player, String permission) {
            return user(player.getUniqueId()).map(u -> has(u, world, permission)).orElse(false);
        }

        @Override
        public boolean playerHas(Player player, String permission) {
            return player.hasPermission(permission);
        }

        private boolean has(User u, String world, String permission) {
            Player online = Bukkit.getPlayer(u.uuid());
            if (online != null && (world == null || online.getWorld().getName().equalsIgnoreCase(world))) {
                return online.hasPermission(permission);
            }
            Boolean v = result(u, world).value(permission);
            return v != null && v;
        }

        @Override
        public boolean playerAdd(String world, String player, String permission) {
            return user(player).map(u -> { m().setUserNode(u.uuid(), inWorld(PermNode.of(permission, true), world)); return true; }).orElse(false);
        }

        @Override
        public boolean playerAdd(String world, OfflinePlayer player, String permission) {
            return user(player.getUniqueId()).map(u -> { m().setUserNode(u.uuid(), inWorld(PermNode.of(permission, true), world)); return true; }).orElse(false);
        }

        @Override
        public boolean playerRemove(String world, String player, String permission) {
            return user(player).map(u -> { m().unsetUserNode(u.uuid(), inWorld(PermNode.of(permission, true), world)); return true; }).orElse(false);
        }

        @Override
        public boolean playerRemove(String world, OfflinePlayer player, String permission) {
            return user(player.getUniqueId()).map(u -> { m().unsetUserNode(u.uuid(), inWorld(PermNode.of(permission, true), world)); return true; }).orElse(false);
        }

        @Override
        public boolean groupHas(String world, String group, String permission) {
            if (m().group(group).isEmpty()) {
                return false;
            }
            Boolean v = m().calculateGroup(group.toLowerCase(Locale.ROOT), world(world)).value(permission);
            return v != null && v;
        }

        @Override
        public boolean groupAdd(String world, String group, String permission) {
            if (m().group(group).isEmpty()) {
                return false;
            }
            m().setGroupNode(group, inWorld(PermNode.of(permission, true), world));
            return true;
        }

        @Override
        public boolean groupRemove(String world, String group, String permission) {
            if (m().group(group).isEmpty()) {
                return false;
            }
            m().unsetGroupNode(group, inWorld(PermNode.of(permission, true), world));
            return true;
        }

        @Override
        public boolean playerInGroup(String world, String player, String group) {
            return user(player).map(u -> result(u, world).groups().contains(group.toLowerCase(Locale.ROOT))).orElse(false);
        }

        @Override
        public boolean playerInGroup(String world, OfflinePlayer player, String group) {
            return user(player.getUniqueId()).map(u -> result(u, world).groups().contains(group.toLowerCase(Locale.ROOT))).orElse(false);
        }

        @Override
        public boolean playerAddGroup(String world, String player, String group) {
            return user(player).map(u -> addGroup(u, world, group)).orElse(false);
        }

        @Override
        public boolean playerAddGroup(String world, OfflinePlayer player, String group) {
            return user(player.getUniqueId()).map(u -> addGroup(u, world, group)).orElse(false);
        }

        private boolean addGroup(User u, String world, String group) {
            if (m().group(group).isEmpty()) {
                return false;
            }
            m().setUserNode(u.uuid(), inWorld(PermNode.parent(group), world));
            return true;
        }

        @Override
        public boolean playerRemoveGroup(String world, String player, String group) {
            return user(player).map(u -> { m().unsetUserNode(u.uuid(), inWorld(PermNode.parent(group), world)); return true; }).orElse(false);
        }

        @Override
        public boolean playerRemoveGroup(String world, OfflinePlayer player, String group) {
            return user(player.getUniqueId()).map(u -> { m().unsetUserNode(u.uuid(), inWorld(PermNode.parent(group), world)); return true; }).orElse(false);
        }

        @Override
        public String[] getPlayerGroups(String world, String player) {
            return user(player).map(u -> result(u, world).groups().toArray(String[]::new)).orElse(new String[0]);
        }

        @Override
        public String[] getPlayerGroups(String world, OfflinePlayer player) {
            return user(player.getUniqueId()).map(u -> result(u, world).groups().toArray(String[]::new)).orElse(new String[0]);
        }

        @Override
        public String getPrimaryGroup(String world, String player) {
            return user(player).map(u -> result(u, world).primaryGroup()).orElse(null);
        }

        @Override
        public String getPrimaryGroup(String world, OfflinePlayer player) {
            return user(player.getUniqueId()).map(u -> result(u, world).primaryGroup()).orElse(null);
        }

        @Override
        public String[] getGroups() {
            return m().groups().keySet().toArray(String[]::new);
        }
    }

    private final class VaultChat extends Chat {

        VaultChat(Permission perms) {
            super(perms);
        }

        @Override
        public String getName() {
            return "NexusPermissions";
        }

        @Override
        public boolean isEnabled() {
            return plugin.isEnabled();
        }

        private String chat(String world, String player, boolean prefix) {
            return user(player).map(u -> {
                Calculator.Result r = result(u, world);
                String v = prefix ? r.prefix() : r.suffix();
                return v == null ? "" : v;
            }).orElse("");
        }

        @Override
        public String getPlayerPrefix(String world, String player) {
            return chat(world, player, true);
        }

        @Override
        public String getPlayerPrefix(String world, OfflinePlayer player) {
            return user(player.getUniqueId()).map(u -> nullToEmpty(result(u, world).prefix())).orElse("");
        }

        @Override
        public String getPlayerSuffix(String world, String player) {
            return chat(world, player, false);
        }

        @Override
        public String getPlayerSuffix(String world, OfflinePlayer player) {
            return user(player.getUniqueId()).map(u -> nullToEmpty(result(u, world).suffix())).orElse("");
        }

        @Override
        public void setPlayerPrefix(String world, String player, String prefix) {
            user(player).ifPresent(u -> setChat(u, world, prefix, true));
        }

        @Override
        public void setPlayerSuffix(String world, String player, String suffix) {
            user(player).ifPresent(u -> setChat(u, world, suffix, false));
        }

        private void setChat(User u, String world, String text, boolean prefix) {
            String type = prefix ? "prefix." : "suffix.";
            String w = world == null ? PermNode.GLOBAL : world;
            m().clearUserNodes(u.uuid(), type, PermNode.GLOBAL, w).thenRun(() -> {
                if (text != null && !text.isEmpty()) {
                    m().setUserNode(u.uuid(), inWorld(prefix ? PermNode.prefix(100, text) : PermNode.suffix(100, text), world));
                }
            });
        }

        @Override
        public String getGroupPrefix(String world, String group) {
            return m().group(group).map(g -> nullToEmpty(m().calculateGroup(g.name(), world(world)).prefix())).orElse("");
        }

        @Override
        public String getGroupSuffix(String world, String group) {
            return m().group(group).map(g -> nullToEmpty(m().calculateGroup(g.name(), world(world)).suffix())).orElse("");
        }

        @Override
        public void setGroupPrefix(String world, String group, String prefix) {
            setGroupChat(world, group, prefix, true);
        }

        @Override
        public void setGroupSuffix(String world, String group, String suffix) {
            setGroupChat(world, group, suffix, false);
        }

        private void setGroupChat(String world, String group, String text, boolean prefix) {
            Optional<Group> g = m().group(group);
            if (g.isEmpty()) {
                return;
            }
            String w = world == null ? PermNode.GLOBAL : world;
            m().clearGroupNodes(g.get().name(), prefix ? "prefix." : "suffix.", PermNode.GLOBAL, w).thenRun(() -> {
                if (text != null && !text.isEmpty()) {
                    m().setGroupNode(g.get().name(), inWorld(prefix ? PermNode.prefix(g.get().weight(), text)
                            : PermNode.suffix(g.get().weight(), text), world));
                }
            });
        }

        // ---- info (meta) values ----

        private String playerMeta(String world, String player, String node) {
            return user(player).map(u -> result(u, world).meta().get(node.toLowerCase(Locale.ROOT))).orElse(null);
        }

        private String groupMeta(String world, String group, String node) {
            return m().group(group).map(g -> m().calculateGroup(g.name(), world(world)).meta().get(node.toLowerCase(Locale.ROOT))).orElse(null);
        }

        private void setPlayerMeta(String world, String player, String node, Object value) {
            user(player).ifPresent(u -> {
                String key = node.toLowerCase(Locale.ROOT);
                String w = world == null ? PermNode.GLOBAL : world;
                m().clearUserNodes(u.uuid(), "meta." + key + ".", PermNode.GLOBAL, w)
                        .thenRun(() -> m().setUserNode(u.uuid(), inWorld(PermNode.meta(key, String.valueOf(value)), world)));
            });
        }

        private void setGroupMeta(String world, String group, String node, Object value) {
            m().group(group).ifPresent(g -> {
                String key = node.toLowerCase(Locale.ROOT);
                String w = world == null ? PermNode.GLOBAL : world;
                m().clearGroupNodes(g.name(), "meta." + key + ".", PermNode.GLOBAL, w)
                        .thenRun(() -> m().setGroupNode(g.name(), inWorld(PermNode.meta(key, String.valueOf(value)), world)));
            });
        }

        @Override
        public int getPlayerInfoInteger(String world, String player, String node, int def) {
            return parseInt(playerMeta(world, player, node), def);
        }

        @Override
        public void setPlayerInfoInteger(String world, String player, String node, int value) {
            setPlayerMeta(world, player, node, value);
        }

        @Override
        public int getGroupInfoInteger(String world, String group, String node, int def) {
            return parseInt(groupMeta(world, group, node), def);
        }

        @Override
        public void setGroupInfoInteger(String world, String group, String node, int value) {
            setGroupMeta(world, group, node, value);
        }

        @Override
        public double getPlayerInfoDouble(String world, String player, String node, double def) {
            return parseDouble(playerMeta(world, player, node), def);
        }

        @Override
        public void setPlayerInfoDouble(String world, String player, String node, double value) {
            setPlayerMeta(world, player, node, value);
        }

        @Override
        public double getGroupInfoDouble(String world, String group, String node, double def) {
            return parseDouble(groupMeta(world, group, node), def);
        }

        @Override
        public void setGroupInfoDouble(String world, String group, String node, double value) {
            setGroupMeta(world, group, node, value);
        }

        @Override
        public boolean getPlayerInfoBoolean(String world, String player, String node, boolean def) {
            String v = playerMeta(world, player, node);
            return v == null ? def : Boolean.parseBoolean(v);
        }

        @Override
        public void setPlayerInfoBoolean(String world, String player, String node, boolean value) {
            setPlayerMeta(world, player, node, value);
        }

        @Override
        public boolean getGroupInfoBoolean(String world, String group, String node, boolean def) {
            String v = groupMeta(world, group, node);
            return v == null ? def : Boolean.parseBoolean(v);
        }

        @Override
        public void setGroupInfoBoolean(String world, String group, String node, boolean value) {
            setGroupMeta(world, group, node, value);
        }

        @Override
        public String getPlayerInfoString(String world, String player, String node, String def) {
            String v = playerMeta(world, player, node);
            return v == null ? def : v;
        }

        @Override
        public void setPlayerInfoString(String world, String player, String node, String value) {
            setPlayerMeta(world, player, node, value);
        }

        @Override
        public String getGroupInfoString(String world, String group, String node, String def) {
            String v = groupMeta(world, group, node);
            return v == null ? def : v;
        }

        @Override
        public void setGroupInfoString(String world, String group, String node, String value) {
            setGroupMeta(world, group, node, value);
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static int parseInt(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double parseDouble(String s, double def) {
        try {
            return s == null ? def : Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
