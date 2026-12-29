package dev.nexus.admin;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.admin.menu.AdminPanel;
import dev.nexus.admin.menu.DatabaseMenu;
import dev.nexus.admin.menu.IntegrationsMenu;
import dev.nexus.admin.menu.SectionsMenu;
import dev.nexus.admin.menu.InventoryView;
import dev.nexus.admin.menu.LogMenu;
import dev.nexus.admin.menu.PlayersMenu;
import dev.nexus.admin.menu.PluginsMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import net.kyori.adventure.text.Component;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * What the dashboard buttons do. Commands run as the admin, so the other plugin's permissions and admin log apply;
 * NexusAdmin's own actions check their permission again on click and are written to the admin log.
 */
public final class AdminActions {

    /** Answers to prompts become command arguments: one word, no spaces or command syntax. */
    static final Pattern SAFE_INPUT = Pattern.compile("[A-Za-z0-9_.\\-*]{1,64}");

    private AdminActions() {
    }

    /** The handler for a button action, or null for the actions the menu framework handles itself (close, back, ...). */
    public static Consumer<MenuClick> handler(NexusAdmin plugin, AdminPanel panel, String action, ConfigurationSection def) {
        String lower = action.toLowerCase(Locale.ROOT);
        if (lower.startsWith("open:")) {
            String menu = action.substring(5).trim();
            return click -> {
                if (!AdminPanel.exists(plugin, menu)) {
                    plugin.getLogger().warning("menus.yml: there is no menu '" + menu + "' (button in " + panel.id() + ")");
                    return;
                }
                new AdminPanel(plugin, menu, panel.target()).parent(panel).open(click.player());
            };
        }
        if (lower.startsWith("run:")) {
            String command = action.substring(4).trim();
            List<String> prompts = def.getStringList("prompts");
            boolean confirm = def.getBoolean("confirm", false);
            return click -> run(plugin, panel, click.player(), command, prompts, confirm);
        }
        if (lower.startsWith("log:")) {
            String filter = action.substring(4).trim();
            return click -> open(plugin, click.player(), "nexusadmin.log", new LogMenu(plugin, filter, true), panel);
        }
        return switch (lower) {
            case "players" -> click -> open(plugin, click.player(), "nexusadmin.players", new PlayersMenu(plugin), panel);
            case "search" -> click -> search(plugin, click.player(), click.menu());
            case "plugins" -> click -> open(plugin, click.player(), "nexusadmin.plugins", new PluginsMenu(plugin), panel);
            case "integrations" -> click -> open(plugin, click.player(), "nexusadmin.integrations",
                    new IntegrationsMenu(plugin), panel);
            case "sections" -> click -> open(plugin, click.player(), "nexusadmin.use", new SectionsMenu(plugin), panel);
            case "database" -> click -> open(plugin, click.player(), "nexusadmin.database", new DatabaseMenu(plugin), panel);
            case "log" -> MenuItem.clicks(click -> {
                if (click.isRight()) {
                    prompt(plugin, click.player(), "log-filter", panel, text -> open(plugin, click.player(), "nexusadmin.log",
                            new LogMenu(plugin, text.equals("-") ? "" : text, false), panel));
                } else {
                    open(plugin, click.player(), "nexusadmin.log", new LogMenu(plugin, "", false), panel);
                }
            }, ClickType.RIGHT);
            case "reload-all" -> click -> reloadAll(plugin, click.player(), panel);
            case "toggle-debug" -> click -> {
                if (check(plugin, click.player(), "nexusadmin.debug")) {
                    boolean now = !plugin.nexus().logger().isDebug();
                    plugin.nexus().logger().setDebug(now);
                    plugin.nexus().audit().record(click.player(), plugin, "admin.debug", "", now ? "on" : "off");
                    plugin.nexus().coreMessages().send(click.player(), now ? "command.debug.enabled" : "command.debug.disabled");
                    panel.refresh();
                }
            };
            case "debug-report" -> click -> {
                if (check(plugin, click.player(), "nexusadmin.debug")) {
                    DebugReport.write(plugin, click.player());
                }
            };
            case "refresh-stats" -> click -> {
                plugin.stats().refresh();
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (click.menu().viewer() != null) {
                        click.menu().refresh();
                    }
                }, 10L);
            };
            case "teleport" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.teleport", t -> {
                click.player().teleport(t.getLocation());
                plugin.nexus().audit().record(click.player(), plugin, "admin.teleport", t.getName(), "");
                plugin.messages().send(click.player(), "teleported", Placeholders.of("player", t.getName()));
            });
            case "bring" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.bring", t -> {
                t.teleport(click.player().getLocation());
                plugin.nexus().audit().record(click.player(), plugin, "admin.bring", t.getName(), "");
                plugin.messages().send(click.player(), "brought", Placeholders.of("player", t.getName()));
            });
            case "heal" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.heal", t -> {
                var max = t.getAttribute(Attribute.MAX_HEALTH);
                t.setHealth(max == null ? 20.0 : max.getValue());
                t.setFoodLevel(20);
                t.setSaturation(20f);
                t.setFireTicks(0);
                plugin.nexus().audit().record(click.player(), plugin, "admin.heal", t.getName(), "");
                plugin.messages().send(click.player(), "healed", Placeholders.of("player", t.getName()));
                panel.refresh();
            });
            case "inventory" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.inventory", t ->
                    InventoryView.inventory(plugin, click.player(), t, panel));
            case "enderchest" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.enderchest", t ->
                    InventoryView.enderChest(plugin, click.player(), t, panel));
            case "kick" -> click -> withTarget(plugin, panel, click.player(), "nexusadmin.player.kick", t ->
                    prompt(plugin, click.player(), "kick-reason", panel, true, reason -> confirm(plugin, click.player(), panel,
                            plugin.messages().file().getString("confirm.kick", "Kick <player>?"),
                            Placeholders.of("player", t.getName()), p -> {
                                String why = reason.equals("-")
                                        ? plugin.messages().file().getString("kick-reason-default", "Kicked by an administrator.")
                                        : reason;
                                if (t.isOnline()) {
                                    t.kick(Component.text(why));
                                    plugin.nexus().audit().record(p, plugin, "admin.kick", t.getName(), why);
                                    plugin.messages().send(p, "kicked", Placeholders.of("player", t.getName()));
                                }
                                panel.open(p);
                            })));
            default -> null;
        };
    }

    private static void open(NexusAdmin plugin, Player player, String permission, Menu menu, Menu parent) {
        if (check(plugin, player, permission)) {
            menu.parent(parent).open(player);
        }
    }

    public static boolean check(NexusAdmin plugin, Player player, String permission) {
        if (plugin.nexus().permissions().has(player, permission)) {
            return true;
        }
        plugin.nexus().coreMessages().send(player, "general.no-permission");
        plugin.nexus().sounds().play(player, "error");
        return false;
    }

    private static void withTarget(NexusAdmin plugin, AdminPanel panel, Player viewer, String permission, Consumer<Player> action) {
        if (!check(plugin, viewer, permission)) {
            return;
        }
        Player t = panel.onlineTarget(viewer);
        if (t != null) {
            action.accept(t);
        }
    }

    /** Runs a button's command as the admin: asks the prompts, then confirms if asked, then runs it. */
    static void run(NexusAdmin plugin, AdminPanel panel, Player player, String template, List<String> prompts, boolean confirm) {
        ask(plugin, player, panel, prompts, 0, new ArrayList<>(), answers -> {
            String command = fill(template, panel.target() == null ? null : AdminPanel.name(panel.target()), answers);
            if (command == null) {
                plugin.messages().send(player, "bad-input", Placeholders.of("input", String.join(" ", answers)));
                panel.open(player);
                return;
            }
            Consumer<Player> go = p -> {
                plugin.nexus().audit().record(p, plugin, "admin.command", panel.target() == null ? ""
                        : AdminPanel.name(panel.target()), "/" + command);
                dev.nexus.menus.PanelTrail.mark(p, panel);
                p.closeInventory();
                p.performCommand(command);
            };
            if (confirm) {
                confirm(plugin, player, panel, plugin.messages().file().getString("confirm.command", "Run /<command>?"),
                        Placeholders.of("command", command), go);
            } else {
                go.accept(player);
            }
        });
    }

    /**
     * Fills {target} and {1} {2} ... into a command. Returns null when an answer isn't one safe word (so nobody can
     * slip extra arguments or a second command into it).
     */
    public static String fill(String template, String target, List<String> answers) {
        String out = template;
        if (target != null) {
            out = out.replace("{target}", target);
        }
        for (int i = 0; i < answers.size(); i++) {
            String a = answers.get(i).trim();
            if (!SAFE_INPUT.matcher(a).matches()) {
                return null;
            }
            out = out.replace("{" + (i + 1) + "}", a);
        }
        return out.startsWith("/") ? out.substring(1) : out;
    }

    private static void ask(NexusAdmin plugin, Player player, Menu back, List<String> prompts, int index,
                            List<String> answers, Consumer<List<String>> done) {
        if (index >= prompts.size()) {
            done.accept(answers);
            return;
        }
        prompt(plugin, player, prompts.get(index), back, text -> {
            answers.add(text);
            ask(plugin, player, back, prompts, index + 1, answers, done);
        });
    }

    static void prompt(NexusAdmin plugin, Player player, String key, Menu back, Consumer<String> onText) {
        prompt(plugin, player, key, back, false, onText);
    }

    /** Asks in chat (messages.yml prompt.<key>); reopens {@code back} when cancelled. {@code freeText}: spaces allowed. */
    static void prompt(NexusAdmin plugin, Player player, String key, Menu back, boolean freeText, Consumer<String> onText) {
        player.closeInventory();
        String text = plugin.messages().file().getString("prompt." + key, "Type a value, or cancel.")
                .replace("<prefix>", plugin.messages().file().getString("prefix", ""));
        plugin.nexus().chatInput().request(player, text).thenAccept((Optional<String> answer) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    if (answer.isEmpty() || answer.get().isBlank()) {
                        back.open(player);
                        return;
                    }
                    String value = answer.get().trim();
                    onText.accept(freeText ? value : value.split("\\s+")[0]);
                }));
    }

    static void confirm(NexusAdmin plugin, Player player, Menu back, String question, Placeholders ph, Consumer<Player> yes) {
        ConfirmMenu.builder(plugin).question(question).placeholders(ph).parent(back).onConfirm(yes).open(player);
    }

    private static void reloadAll(NexusAdmin plugin, Player player, Menu panel) {
        if (!check(plugin, player, "nexusadmin.reload")) {
            return;
        }
        confirm(plugin, player, panel, plugin.messages().file().getString("confirm.reload-all", "Reload every Nexus plugin?"),
                Placeholders.create(), p -> {
                    long start = System.nanoTime();
                    List<String> failed = plugin.nexus().reloadAll();
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    plugin.nexus().audit().record(p, plugin, "admin.reload", "all", failed.isEmpty() ? "ok"
                            : "failed: " + String.join(", ", failed));
                    if (failed.isEmpty()) {
                        plugin.nexus().coreMessages().send(p, "command.reload.success", Placeholders.of("ms", ms));
                    } else {
                        plugin.nexus().coreMessages().send(p, "command.reload.partial",
                                Placeholders.of("ms", ms, "failed", String.join(", ", failed)));
                    }
                    new AdminPanel(plugin, "dashboard", null).open(p);
                });
    }

    /** Finds a player by name (online, then from the Nexus player records) and opens their page. */
    public static void searchFrom(NexusAdmin plugin, Player player, Menu back) {
        search(plugin, player, back);
    }

    static void search(NexusAdmin plugin, Player player, Menu back) {
        prompt(plugin, player, "search", back, name -> plugin.openPlayer(player, name, back));
    }
}
