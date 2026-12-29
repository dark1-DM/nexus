package dev.nexus.permissions.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.PermissionsManager;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.User;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The permissions editor: a list of groups, and an editor for one group or one player that lists its nodes and has
 * buttons to add permissions, parents, prefix and suffix. Layouts are in menus.yml. Every change goes through the
 * same {@link PermissionsManager} calls as the commands, so it is saved, synced and logged the same way.
 */
public final class PermsMenus {

    private PermsMenus() {
    }

    public static void openGroups(NexusPermissions plugin, Player player, int page) {
        GroupsMenu menu = new GroupsMenu(plugin);
        menu.setPage(page);
        menu.open(player);
    }

    public static void openGroup(NexusPermissions plugin, Player player, String group) {
        new HolderMenu(plugin, group, null, null).open(player);
    }

    public static void openUser(NexusPermissions plugin, Player player, User user) {
        new HolderMenu(plugin, null, user.uuid(), user).open(player);
    }

    /** Tells the player how a change went: editor.saved on success, the result's message otherwise. */
    static void report(NexusPermissions plugin, Player player, Result result) {
        if (!player.isOnline()) {
            return;
        }
        if (result == Result.OK) {
            plugin.messages().send(player, "editor.saved");
        } else {
            plugin.messages().send(player, "result." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
    }

    /** Runs {@code then} on the main thread once {@code future} is done, after reporting its result. */
    static void after(NexusPermissions plugin, Player player, CompletableFuture<Result> future, Runnable then) {
        future.whenComplete((r, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
            report(plugin, player, e != null ? Result.FAILED : r);
            if (then != null && player.isOnline()) {
                then.run();
            }
        }));
    }

    // ------------------------------------------------------------------ groups list

    static final class GroupsMenu extends PaginatedMenu {

        private final NexusPermissions plugin;
        private final MenuTemplate template;

        GroupsMenu(NexusPermissions plugin) {
            this(plugin, MenuTemplate.from(plugin.menus().getSection("groups")));
        }

        private GroupsMenu(NexusPermissions plugin, MenuTemplate template) {
            super(plugin, template.title(Placeholders.create()), template.rows());
            this.plugin = plugin;
            this.template = template;
            template.configure(this);
        }

        @Override
        protected List<Integer> contentSlots() {
            return template.slots('.');
        }

        @Override
        protected List<MenuItem> entries() {
            PermissionsManager m = plugin.manager();
            List<MenuItem> out = new ArrayList<>();
            m.groups().values().stream()
                    .sorted(Comparator.comparingInt(Group::weight).reversed().thenComparing(Group::name))
                    .forEach(g -> {
                        Placeholders ph = groupPlaceholders(plugin, g);
                        var stack = template.item(g.name().equals(m.settings().defaultGroup()) ? "default-group-item" : "group-item", ph);
                        out.add(MenuItem.of(stack, click -> new HolderMenu(plugin, g.name(), null, null).parent(this).open(click.player())));
                    });
            return out;
        }

        @Override
        protected MenuItem emptyItem() {
            return MenuItem.display(template.item("empty-item", Placeholders.create()));
        }

        @Override
        protected void renderFrame() {
            PermissionsManager m = plugin.manager();
            Map<String, Consumer<MenuClick>> actions = new HashMap<>();
            actions.put("create-group", this::create);
            actions.put("find-player", this::findPlayer);
            template.apply(this, Placeholders.of("groups", m.groups().size(), "tracks", m.tracks().size())
                    .add("server", m.settings().server()), actions);
        }

        private void create(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.create-group", this, text -> {
                String[] parts = text.strip().split("\\s+");
                int weight = 0;
                if (parts.length > 1) {
                    try {
                        weight = Integer.parseInt(parts[1]);
                    } catch (NumberFormatException e) {
                        plugin.messages().send(p, "editor.bad-value");
                        return true;
                    }
                }
                String name = parts[0].toLowerCase(Locale.ROOT);
                if (!RoleSupport.mayWeigh(plugin, p, null, weight)) {
                    return false;
                }
                after(plugin, p, plugin.manager().createGroup(name, weight), () -> {
                    if (plugin.manager().group(name).isPresent()) {
                        plugin.nexus().audit().record(p, plugin, "perms.group.create", name, "weight " + (parts.length > 1 ? parts[1] : "0"));
                        new HolderMenu(plugin, name, null, null).parent(this).open(p);
                    } else {
                        open(p);
                    }
                });
                return false;
            });
        }

        private void findPlayer(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.find-player", this, text -> {
                String who = text.strip();
                plugin.manager().resolve(who)
                        .thenCompose(id -> id.isEmpty() ? CompletableFuture.completedFuture(Optional.<User>empty())
                                : plugin.manager().lookup(id.get()))
                        .whenComplete((u, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                            if (!p.isOnline()) {
                                return;
                            }
                            if (e != null || u == null || u.isEmpty()) {
                                plugin.messages().send(p, e != null ? "error.failed" : "error.unknown-player", Placeholders.of("player", who));
                                open(p);
                                return;
                            }
                            new HolderMenu(plugin, null, u.get().uuid(), u.get()).parent(this).open(p);
                        }));
                return false;
            });
        }
    }

    static Placeholders groupPlaceholders(NexusPermissions plugin, Group g) {
        PermissionsManager m = plugin.manager();
        String world = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
        var calc = m.calculateGroup(g.name(), world);
        List<String> parents = g.nodes().stream().filter(PermNode::isGroup).map(PermNode::groupName).distinct().toList();
        long perms = g.nodes().stream().filter(PermNode::isPermission).count();
        return Placeholders.create().add("group", g.name()).parsed("display", g.display()).add("weight", g.weight())
                .parsed("chat_prefix", calc.prefix() == null ? "" : calc.prefix())
                .parsed("chat_suffix", calc.suffix() == null ? "" : calc.suffix())
                .add("parents", parents.isEmpty() ? "-" : String.join(", ", parents))
                .add("permissions", perms).add("nodes", g.nodes().size());
    }

    // ------------------------------------------------------------------ one group or player

    /** Editor for a group ({@code group} set) or a player ({@code uuid} set). */
    static final class HolderMenu extends PaginatedMenu {

        private final NexusPermissions plugin;
        private final MenuTemplate template;
        private final String group;
        private final UUID uuid;
        private User user;

        HolderMenu(NexusPermissions plugin, String group, UUID uuid, User user) {
            this(plugin, MenuTemplate.from(plugin.menus().getSection(group != null ? "group" : "user")), group, uuid, user);
        }

        private HolderMenu(NexusPermissions plugin, MenuTemplate template, String group, UUID uuid, User user) {
            super(plugin, template.title(Placeholders.of("group", group == null ? "" : group,
                    "player", user == null ? "" : user.name())), template.rows());
            this.plugin = plugin;
            this.template = template;
            this.group = group;
            this.uuid = uuid;
            this.user = user;
            template.configure(this);
        }

        private boolean isGroup() {
            return group != null;
        }

        private List<PermNode> nodes() {
            if (isGroup()) {
                return plugin.manager().group(group).map(Group::nodes).orElse(List.of());
            }
            Optional<User> live = plugin.manager().user(uuid);
            live.ifPresent(u -> user = u);
            return user == null ? List.of() : user.nodes();
        }

        @Override
        protected List<Integer> contentSlots() {
            return template.slots('.');
        }

        @Override
        protected List<MenuItem> entries() {
            List<MenuItem> out = new ArrayList<>();
            long now = System.currentTimeMillis();
            List<PermNode> sorted = new ArrayList<>(nodes());
            sorted.sort(Comparator.comparing((PermNode n) -> n.isGroup() ? 0 : n.isPrefix() || n.isSuffix() ? 1 : n.isMeta() ? 2 : 3)
                    .thenComparing(PermNode::key));
            for (PermNode n : sorted) {
                String kind = n.isGroup() ? "parent" : n.isPrefix() ? "prefix" : n.isSuffix() ? "suffix"
                        : n.isMeta() || n.isDisplayName() ? "meta" : n.value() ? "permission-true" : "permission-false";
                Placeholders ph = Placeholders.create().add("node", n.key()).add("value", n.value())
                        .add("context", n.contextText().isEmpty() ? plugin.messages().file().getString("word.global", "global") : n.contextText())
                        .add("expires", n.isTemporary() ? plugin.nexus().time().formatMillis(Math.max(0, n.expiry() - now))
                                : plugin.messages().file().getString("word.never", "never"))
                        .add("group", n.isGroup() ? n.groupName() : "")
                        .parsed("text", n.isPrefix() || n.isSuffix() ? n.chatText() : "")
                        .add("meta_key", n.isMeta() ? n.metaKey() : "")
                        .add("meta_value", n.isMeta() ? n.metaValue() : "");
                out.add(MenuItem.of(template.item(kind + "-item", ph), MenuItem.clicksIf(!n.isGroup() && n.isPermission(), click -> clickNode(click, n), ClickType.RIGHT)));
            }
            return out;
        }

        @Override
        protected MenuItem emptyItem() {
            return MenuItem.display(template.item("empty-item", Placeholders.create()));
        }

        @Override
        protected void renderFrame() {
            Map<String, Consumer<MenuClick>> actions = new HashMap<>();
            actions.put("add-permission", this::addPermission);
            actions.put("add-parent", this::addParent);
            actions.put("set-prefix", c -> setChat(c, true));
            actions.put("set-suffix", c -> setChat(c, false));
            Placeholders ph;
            if (isGroup()) {
                Optional<Group> g = plugin.manager().group(group);
                if (g.isEmpty()) {
                    return;
                }
                ph = groupPlaceholders(plugin, g.get());
                actions.put("set-weight", this::setWeight);
                actions.put("set-display", this::setDisplay);
                actions.put("delete-group", this::deleteGroup);
            } else {
                nodes();
                if (user == null) {
                    return;
                }
                Player online = Bukkit.getPlayer(uuid);
                String world = online != null ? online.getWorld().getName()
                        : Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().getFirst().getName();
                var calc = plugin.manager().calculate(user, world);
                ph = Placeholders.create().add("player", user.name()).add("uuid", user.uuid())
                        .add("primary", calc.primaryGroup() == null ? "-" : calc.primaryGroup())
                        .add("groups", calc.groups().isEmpty() ? "-" : String.join(", ", calc.groups()))
                        .parsed("chat_prefix", calc.prefix() == null ? "" : calc.prefix())
                        .parsed("chat_suffix", calc.suffix() == null ? "" : calc.suffix())
                        .add("online", plugin.messages().file().getString(online != null ? "word.on" : "word.off", ""));
            }
            template.apply(this, ph, actions);
            if (!isGroup()) {
                for (int slot : template.slots('i')) {
                    var item = itemAt(slot);
                    if (item != null && item.item() != null && item.item().getType() == Material.PLAYER_HEAD) {
                        set(slot, ItemBuilder.from(item.item()).skullOwner(Bukkit.getOfflinePlayer(uuid)).build(), item.action());
                    }
                }
            }
        }

        private CompletableFuture<Result> setNode(PermNode node) {
            return isGroup() ? plugin.manager().setGroupNode(group, node) : plugin.manager().setUserNode(uuid, node);
        }

        private CompletableFuture<Result> unsetNode(PermNode node) {
            return isGroup() ? plugin.manager().unsetGroupNode(group, node) : plugin.manager().unsetUserNode(uuid, node);
        }

        private String target() {
            return isGroup() ? "group " + group : "user " + (user == null ? uuid : user.name());
        }

        /** Re-reads an offline player's nodes after a change, then redraws. */
        private void reopen(Player p) {
            if (isGroup() || plugin.manager().user(uuid).isPresent()) {
                open(p);
                return;
            }
            plugin.manager().lookup(uuid).whenComplete((u, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (u != null) {
                    u.ifPresent(v -> user = v);
                }
                if (p.isOnline()) {
                    open(p);
                }
            }));
        }

        private void change(Player p, CompletableFuture<Result> future, String action, String detail) {
            future.whenComplete((r, e) -> {
                if (e == null && r == Result.OK) {
                    plugin.nexus().audit().record(p, plugin, "perms." + action, target(), detail);
                }
            });
            after(plugin, p, future, () -> reopen(p));
        }

        private void clickNode(MenuClick click, PermNode n) {
            Player p = click.player();
            if (click.isRight() || n.isGroup() || !n.isPermission()) {
                ConfirmMenu.builder(plugin)
                        .question(plugin.messages().file().getString("confirm.remove-node", "Remove <node>?"))
                        .placeholders(Placeholders.of("node", n.key()))
                        .parent(this)
                        .onConfirm(pl -> {
                            if (RoleSupport.mayChange(plugin, pl, n, true)) {
                                change(pl, unsetNode(n), "node.unset", n.key() + " " + n.contextText());
                            }
                        })
                        .open(p);
                return;
            }
            // Left click on a permission flips it between true and false.
            if (!n.value() && !RoleSupport.mayChange(plugin, p, n.withValue(true), false)) {
                return;
            }
            change(p, setNode(n.withValue(!n.value())), "node.set", n.key() + "=" + !n.value() + " " + n.contextText());
        }

        private void addPermission(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.add-permission", this, text -> {
                String[] parts = text.strip().split("\\s+");
                String key = parts[0].toLowerCase(Locale.ROOT);
                boolean value = parts.length < 2 || !parts[1].equalsIgnoreCase("false");
                PermNode node = PermNode.of(key, value);
                if (!node.isPermission() || key.isEmpty()) {
                    plugin.messages().send(p, "error.use-parent-or-meta");
                    return true;
                }
                if (!RoleSupport.mayChange(plugin, p, node, false)) {
                    return false;
                }
                change(p, setNode(node), "node.set", key + "=" + value);
                return false;
            });
        }

        private void addParent(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.add-parent", this, text -> {
                String parent = text.strip().toLowerCase(Locale.ROOT);
                if (plugin.manager().group(parent).isEmpty()) {
                    report(plugin, p, Result.NO_GROUP);
                    return true;
                }
                if (!RoleSupport.mayHandOut(plugin, p, parent)) {
                    return false;
                }
                change(p, setNode(PermNode.parent(parent)), "parent.add", parent);
                return false;
            });
        }

        private void setChat(MenuClick click, boolean prefix) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, prefix ? "prompt.prefix" : "prompt.suffix", this, text -> {
                String clearWord = plugin.messages().file().getString("clear-word", "clear");
                String value = text.equalsIgnoreCase(clearWord) ? "" : text;
                String type = prefix ? "prefix." : "suffix.";
                int priority = isGroup() ? plugin.manager().group(group).map(Group::weight).orElse(0) : 100;
                CompletableFuture<Result> cleared = isGroup()
                        ? plugin.manager().clearGroupNodes(group, type, PermNode.GLOBAL, PermNode.GLOBAL)
                        : plugin.manager().clearUserNodes(uuid, type, PermNode.GLOBAL, PermNode.GLOBAL);
                CompletableFuture<Result> done = value.isEmpty() ? cleared : cleared.thenCompose(r ->
                        setNode(prefix ? PermNode.prefix(priority, value) : PermNode.suffix(priority, value)));
                change(p, done, prefix ? "meta.prefix" : "meta.suffix", value);
                return false;
            });
        }

        private void setWeight(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.weight", this, text -> {
                int weight;
                try {
                    weight = Integer.parseInt(text.strip());
                } catch (NumberFormatException e) {
                    plugin.messages().send(p, "editor.bad-value");
                    return true;
                }
                if (!RoleSupport.mayWeigh(plugin, p, group, weight)) {
                    return false;
                }
                change(p, plugin.manager().setWeight(group, weight), "group.weight", String.valueOf(weight));
                return false;
            });
        }

        private void setDisplay(MenuClick click) {
            Player p = click.player();
            ChatPrompt.ask(plugin, plugin.messages(), p, "prompt.display-name", this, text -> {
                String clearWord = plugin.messages().file().getString("clear-word", "clear");
                String value = text.equalsIgnoreCase(clearWord) ? null : text;
                change(p, plugin.manager().setDisplayName(group, value), "group.display", value == null ? "-" : value);
                return false;
            });
        }

        private void deleteGroup(MenuClick click) {
            if (group.equals(plugin.manager().settings().defaultGroup())) {
                report(plugin, click.player(), Result.IN_USE);
                return;
            }
            if (!RoleSupport.mayDrop(plugin, click.player(), group)) {
                return;
            }
            ConfirmMenu.builder(plugin)
                    .question(plugin.messages().file().getString("confirm.delete-group", "Delete the group <group>?"))
                    .placeholders(Placeholders.of("group", group))
                    .parent(this)
                    .onConfirm(pl -> {
                        CompletableFuture<Result> f = plugin.manager().deleteGroup(group);
                        f.whenComplete((r, e) -> {
                            if (e == null && r == Result.OK) {
                                plugin.nexus().audit().record(pl, plugin, "perms.group.delete", group, "");
                            }
                        });
                        after(plugin, pl, f, () -> openGroups(plugin, pl, 0));
                    })
                    .open(click.player());
        }
    }
}
