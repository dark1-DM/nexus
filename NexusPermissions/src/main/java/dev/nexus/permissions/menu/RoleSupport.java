package dev.nexus.permissions.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.User;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Shared helpers of the roles panel: placeholders, icons, members and recording changes. */
public final class RoleSupport {

    private RoleSupport() {
    }

    /** Roles, strongest first. */
    static List<Group> sorted(NexusPermissions plugin) {
        return plugin.manager().groups().values().stream()
                .sorted(Comparator.comparingInt(Group::weight).reversed().thenComparing(Group::name)).toList();
    }

    /** The prefix set on the role itself (not inherited), or null. */
    static String ownPrefix(Group group) {
        return group.nodes().stream().filter(PermNode::isPrefix)
                .max(Comparator.comparingInt(PermNode::chatPriority)).map(PermNode::chatText).orElse(null);
    }

    static String plain(String miniMessage) {
        return miniMessage == null ? "" : TextFormatter.plain(TextFormatter.parse(miniMessage)).strip();
    }

    static Material icon(Group group) {
        return group.nodes().stream().filter(n -> n.isMeta() && n.metaKey().equals("icon")).findFirst()
                .map(n -> Material.matchMaterial(n.metaValue())).filter(m -> m != null && m.isItem() && !m.isAir())
                .orElse(Material.NAME_TAG);
    }

    static List<String> parents(Group group) {
        return group.nodes().stream().filter(PermNode::isGroup).map(PermNode::groupName).distinct().sorted().toList();
    }

    static boolean directMember(User user, String role) {
        return user.nodes().stream().anyMatch(n -> n.isGroup() && n.groupName().equalsIgnoreCase(role));
    }

    static List<Player> onlineMembers(NexusPermissions plugin, String role) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(p -> plugin.manager().user(p.getUniqueId()).map(u -> directMember(u, role)).orElse(false))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).map(p -> (Player) p).toList();
    }

    static Placeholders placeholders(NexusPermissions plugin, Group g) {
        List<String> parents = parents(g);
        String prefix = plain(ownPrefix(g));
        String none = plugin.messages().file().getString("word.none", "-");
        return Placeholders.create().add("role", g.name()).parsed("display", g.display()).add("weight", g.weight())
                .add("prefix", prefix.isEmpty() ? none : prefix)
                .add("parents", parents.isEmpty() ? none : String.join(", ", parents))
                .add("permissions", g.nodes().stream().filter(PermNode::isPermission).count())
                .add("members", onlineMembers(plugin, g.name()).size())
                .add("default", plugin.manager().settings().defaultGroup());
    }

    /**
     * Reports a change to the player, writes it to the admin log when it worked and runs {@code then} on the main
     * thread afterwards (also after a failure, so the menu comes back).
     */
    static void apply(NexusPermissions plugin, Player player, CompletableFuture<Result> future, String action, String target,
                      String detail, Runnable then) {
        future.whenComplete((r, e) -> {
            if (e == null && r == Result.OK) {
                plugin.nexus().audit().record(player, plugin, "perms." + action, target, detail);
            }
        });
        PermsMenus.after(plugin, player, future, then);
    }

    /** Tells the player why a node can't be allowed. */
    static void refuse(NexusPermissions plugin, org.bukkit.command.CommandSender to, String node, dev.nexus.permissions.roles.RoleGuard.Reason reason) {
        plugin.messages().send(to, reason == dev.nexus.permissions.roles.RoleGuard.Reason.SENSITIVE ? "roles.escalation-sensitive" : "roles.escalation-not-held",
                Placeholders.of("node", node));
    }

    /** Tells the player which nodes of a template they may not hand out. */
    static void refuseTemplate(NexusPermissions plugin, org.bukkit.command.CommandSender to, String template,
                               List<dev.nexus.permissions.roles.RoleGuard.Refusal> refused) {
        plugin.messages().send(to, "roles.escalation-template", Placeholders.create().parsed("template", template).add("nodes",
                String.join(", ", refused.stream().map(r -> r.node().key()).limit(8).toList()) + (refused.size() > 8 ? ", ..." : "")));
    }

    /**
     * True when the actor may hand out this role (give it to a player, or let another role inherit it): every permission it
     * allows, inherited ones included and in any world, must be one they could allow themselves. Tells them when not.
     */
    public static boolean mayHandOut(NexusPermissions plugin, org.bukkit.command.CommandSender actor, String role) {
        var guard = plugin.roleGuard();
        if (guard.unrestricted(actor)) {
            return true;
        }
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (String world : worldNames()) {
            plugin.manager().calculateGroup(role, world).permissions().forEach((key, value) -> {
                if (value) {
                    keys.add(key);
                }
            });
        }
        var refused = guard.refused(actor, keys.stream().map(k -> PermNode.of(k, true)).toList());
        if (refused.isEmpty()) {
            return true;
        }
        plugin.messages().send(actor, "roles.escalation-role", Placeholders.create().add("role", role).add("nodes",
                String.join(", ", refused.stream().map(r -> r.node().key()).sorted().limit(8).toList()) + (refused.size() > 8 ? ", ..." : "")));
        return false;
    }

    /**
     * True when the actor may take this role away from a player or a role, or delete it. Everything the role denies stops
     * applying then, and taking away a denial counts as allowing (see {@link #mayChange}): the actor needs every permission
     * the role denies, inherited denials included and in any world. Tells them when not.
     */
    public static boolean mayDrop(NexusPermissions plugin, org.bukkit.command.CommandSender actor, String role) {
        var guard = plugin.roleGuard();
        if (guard.unrestricted(actor)) {
            return true;
        }
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (String world : worldNames()) {
            plugin.manager().calculateGroup(role, world).permissions().forEach((key, value) -> {
                if (!value) {
                    keys.add(key);
                }
            });
        }
        var refused = guard.refused(actor, keys.stream().map(k -> PermNode.of(k, true)).toList());
        if (refused.isEmpty()) {
            return true;
        }
        plugin.messages().send(actor, "roles.escalation-drop", Placeholders.create().add("role", role).add("nodes",
                String.join(", ", refused.stream().map(r -> r.node().key()).sorted().limit(8).toList()) + (refused.size() > 8 ? ", ..." : "")));
        return false;
    }

    private static List<String> worldNames() {
        List<String> names = Bukkit.getWorlds().stream().map(w -> w.getName()).toList();
        return names.isEmpty() ? List.of("world") : names;
    }

    /**
     * Checks a permission change made through {@code /perms} or the editor. Setting an allow needs the permission,
     * setting a denial is always fine, and removing a denial counts as allowing (see {@link dev.nexus.permissions.roles.RoleGuard}).
     * Removing an allow is fine. Nodes that are not permissions (parents, prefixes, meta) pass; parents have their own check.
     * Tells the actor when the change is refused.
     */
    public static boolean mayChange(NexusPermissions plugin, org.bukkit.command.CommandSender actor, PermNode node, boolean removing) {
        if (node.isGroup()) {
            return !removing || mayDrop(plugin, actor, node.groupName());
        }
        if (!node.isPermission()) {
            return true;
        }
        var guard = plugin.roleGuard();
        if (removing) {
            if (node.value()) {
                return true;
            }
            if (guard.check(actor, PermNode.of(node.key(), true)) == null) {
                return true;
            }
            plugin.messages().send(actor, "roles.escalation-unset", Placeholders.of("node", node.key()));
            return false;
        }
        var reason = guard.check(actor, node);
        if (reason == null) {
            return true;
        }
        refuse(plugin, actor, node.key(), reason);
        return false;
    }

    /**
     * Checks a weight change. A weight decides which group wins when two disagree, so a group placed above the actor's own
     * strongest group could override denials set there. The actor may therefore only move groups whose weight, before and
     * after, does not exceed their own highest weight. {@code group} is null for a group that is being created.
     */
    public static boolean mayWeigh(NexusPermissions plugin, org.bukkit.command.CommandSender actor, String group, int weight) {
        var guard = plugin.roleGuard();
        if (guard.unrestricted(actor)) {
            return true;
        }
        int own = ownTopWeight(plugin, (Player) actor);
        int before = group == null ? Integer.MIN_VALUE : plugin.manager().group(group).map(Group::weight).orElse(Integer.MIN_VALUE);
        if (Math.max(before, weight) <= own) {
            return true;
        }
        plugin.messages().send(actor, "roles.escalation-weight", Placeholders.create().add("weight", weight).add("limit", own == Integer.MIN_VALUE ? 0 : own));
        return false;
    }

    private static int ownTopWeight(NexusPermissions plugin, Player player) {
        return plugin.manager().user(player.getUniqueId()).map(u -> plugin.manager().calculate(u, player.getWorld().getName()).groups())
                .orElse(List.of()).stream().map(g -> plugin.manager().group(g).map(Group::weight).orElse(Integer.MIN_VALUE))
                .max(Integer::compare).orElse(Integer.MIN_VALUE);
    }

    static UUID id(Player p) {
        return p.getUniqueId();
    }

    static String key(String text) {
        return text.strip().toLowerCase(Locale.ROOT);
    }
}
