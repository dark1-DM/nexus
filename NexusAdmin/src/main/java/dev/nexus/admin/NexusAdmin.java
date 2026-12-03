package dev.nexus.admin;

import dev.nexus.admin.menu.AdminPanel;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/**
 * NexusAdmin: the /nexus admin dashboard. Players and their statistics, every Nexus plugin's admin tools, plugin and
 * integration status, database status, reloads, debug tools and the admin log. All actions are permission checked;
 * sensitive ones are written to the admin log.
 */
public class NexusAdmin extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private AdminStats stats;

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 4)) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        stats = new AdminStats(this);
        registerCommands();
        nexus.placeholders().register("admin", (player, params) -> {
            String v = stats.get(params);
            return v.equals("-") && !stats.all().containsKey(params) ? null : v;
        });
        nexus.modules().register(this, "admin", this::reload);
        // After every plugin has started, so their statistics can be hooked.
        getServer().getScheduler().runTask(this, () -> {
            stats.hookSources();
            stats.start();
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus == null) {
            return;
        }
        if (stats != null) {
            stats.stop();
        }
        NexusCommand core = nexus.coreCommand();
        if (core != null) {
            core.removeSub("admin");
        }
        nexus.placeholders().unregister("admin");
        nexus.modules().unregister(this);
        nexus.commands().unregisterAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        nexus.commands().unregisterAll(this);
        NexusCommand core = nexus.coreCommand();
        if (core != null) {
            core.removeSub("admin");
        }
        registerCommands();
        stats.hookSources();
        stats.start();
    }

    private void registerCommands() {
        NexusCommand core = nexus.coreCommand();
        if (core != null) {
            core.addSub(SubCommand.of("admin").aliases("dashboard").permission("nexusadmin.use")
                    .executes(ctx -> execute(ctx.sender(), ctx.args()))
                    .completes((s, a) -> complete(s, a)));
        }
        NexusCommand cmd = nexus.commands().create(this, config, "nadmin", "nadmin", List.of("nexusadmin"),
                "nexusadmin.use", messages);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> execute(ctx.sender(), new String[0]));
        cmd.addSub(SubCommand.of("open").aliases("menu", "gui").minArgs(1)
                .executes(ctx -> execute(ctx.sender(), ctx.args()))
                .completes((s, a) -> a.length == 1 ? sections(s) : List.of()));
        cmd.addSub(SubCommand.of("player").aliases("p").permission("nexusadmin.players").playerOnly().minArgs(1)
                .executes(ctx -> openPlayer(ctx.player(), ctx.arg(0), null))
                .completes((s, a) -> a.length == 1 ? PlayerArgs.online(this, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("debug").aliases("report").permission("nexusadmin.debug")
                .executes(ctx -> DebugReport.write(this, ctx.isPlayer() ? ctx.player() : null)));
        cmd.addSub(SubCommand.of("reload").permission("nexusadmin.reload").executes(ctx -> {
            reload();
            nexus.audit().record(ctx.sender(), this, "admin.reload", getName(), "");
            messages.send(ctx.sender(), "reloaded");
        }));
        nexus.commands().register(cmd);
    }

    /** /nexus admin [section|player <name>]. */
    private void execute(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            nexus.coreMessages().send(sender, "general.player-only");
            return;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("player")) {
            if (AdminActions.check(this, player, "nexusadmin.players")) {
                openPlayer(player, args[1], null);
            }
            return;
        }
        String section = args.length >= 1 ? args[0].toLowerCase() : "dashboard";
        if (section.equals("players")) {
            if (AdminActions.check(this, player, "nexusadmin.players")) {
                new dev.nexus.admin.menu.PlayersMenu(this).open(player);
            }
            return;
        }
        if (section.equals("player") || !AdminPanel.exists(this, section)) {
            section = "dashboard";
        }
        AdminPanel panel = new AdminPanel(this, section, null);
        if (!section.equals("dashboard")) {
            panel.parent(new AdminPanel(this, "dashboard", null));
        }
        panel.open(player);
    }

    private List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<>(sections(sender));
            out.add("player");
            out.add("players");
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("player")) {
            return PlayerArgs.online(this, args[1]);
        }
        return List.of();
    }

    private List<String> sections(CommandSender sender) {
        List<String> out = new ArrayList<>();
        for (String id : menus.getKeys("menus")) {
            String perm = menus.getString("menus." + id + ".permission", "");
            if (!id.equals("player") && (perm.isEmpty() || nexus.permissions().has(sender, perm))) {
                out.add(id);
            }
        }
        return out;
    }

    /** Opens a player's page: online players right away, others from the Nexus player records (looked up async). */
    public void openPlayer(Player viewer, String name, Menu back) {
        Consumer<OfflinePlayer> open = target -> {
            AdminPanel panel = new AdminPanel(this, "player", target);
            if (back != null) {
                panel.parent(back);
            }
            panel.open(viewer);
        };
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            open.accept(online);
            return;
        }
        nexus.players().lookup(name).thenAccept(record -> getServer().getScheduler().runTask(this, () -> {
            if (!viewer.isOnline()) {
                return;
            }
            if (record.isEmpty()) {
                messages.send(viewer, "player-unknown", Placeholders.of("player", name));
                if (back != null) {
                    back.open(viewer);
                }
                return;
            }
            open.accept(Bukkit.getOfflinePlayer(record.get().uuid()));
        }));
    }

    /** True when a plugin with this name is installed and enabled. */
    public static boolean running(String pluginName) {
        Plugin p = Bukkit.getPluginManager().getPlugin(pluginName);
        return p != null && p.isEnabled();
    }

    /** Every installed Nexus plugin (enabled or not), NexusCore first. */
    public static List<Plugin> nexusPlugins() {
        List<Plugin> out = new ArrayList<>(Arrays.stream(Bukkit.getPluginManager().getPlugins())
                .filter(p -> p.getName().startsWith("Nexus")).toList());
        out.sort(Comparator.comparing((Plugin p) -> !p.getName().equals("NexusCore")).thenComparing(Plugin::getName));
        return out;
    }

    /** MiniMessage or legacy-coloured text as plain text. */
    public static String plain(String s) {
        String noLegacy = s.replaceAll("[§&][0-9a-fk-orA-FK-ORxX]", "");
        try {
            return MiniMessage.miniMessage().stripTags(noLegacy);
        } catch (RuntimeException e) {
            return noLegacy;
        }
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public AdminStats stats() {
        return stats;
    }
}
