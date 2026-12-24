package dev.nexus.panels;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.panels.panel.EconomyPanel;
import dev.nexus.panels.panel.HealthPanel;
import dev.nexus.panels.panel.IndexPanel;
import dev.nexus.panels.panel.ModerationPanel;
import dev.nexus.panels.panel.MyDayPanel;
import dev.nexus.panels.panel.ProfilePanel;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/**
 * NexusPanels: overview panels that read what the other Nexus plugins already know, for players (profile, daily tasks)
 * and for staff (moderation, economy, server health). Every panel opens from its own command, from {@code /panels},
 * and the staff panels from the NexusAdmin dashboard.
 */
public class NexusPanels extends JavaPlugin {

    /** The panels, with the plugin each one needs (empty = none) and the permission to open it. */
    public enum Kind {
        PROFILE("profile", "NexusCore", "nexuspanels.profile"),
        MYDAY("myday", "NexusRewards", "nexuspanels.myday"),
        MODERATION("moderation", "NexusModeration", "nexuspanels.moderation"),
        ECONOMY("economy", "NexusEconomy", "nexuspanels.economy"),
        HEALTH("health", "NexusCore", "nexuspanels.health");

        public final String id;
        public final String needs;
        public final String permission;

        Kind(String id, String needs, String permission) {
            this.id = id;
            this.needs = needs;
            this.permission = permission;
        }

        public static Kind of(String id) {
            for (Kind k : values()) {
                if (k.id.equals(id.toLowerCase(Locale.ROOT))) {
                    return k;
                }
            }
            return null;
        }
    }

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 11)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        registerCommands();
        registerAdminSections();
        nexus.modules().register(this, "panels", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing || nexus == null) {
            return;
        }
        nexus.adminSections().unregisterAll(getName());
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
        nexus.adminSections().unregisterAll(getName());
        registerCommands();
        registerAdminSections();
    }

    // ---- opening ----

    /** True when the plugin a panel reads from is running. */
    public boolean available(Kind kind) {
        return kind.needs.equals("NexusCore") || getServer().getPluginManager().isPluginEnabled(kind.needs);
    }

    /** Opens a panel for the player. {@code parent} (may be null) is where its back button goes. Returns false when it could not open. */
    public boolean open(String id, Player player, Menu parent) {
        Kind kind = Kind.of(id);
        if (kind == null) {
            return false;
        }
        return open(kind, player, parent, player);
    }

    /** As {@link #open(String, Player, Menu)}, for the panels that can be about another player. */
    public boolean open(Kind kind, Player viewer, Menu parent, OfflinePlayer subject) {
        if (!viewer.hasPermission(kind.permission)) {
            messages.send(viewer, "no-permission");
            return false;
        }
        if (!available(kind)) {
            messages.send(viewer, "not-installed", Placeholders.of("plugin", kind.needs));
            return false;
        }
        Menu menu = create(kind, viewer, subject);
        if (parent != null) {
            menu.parent(parent);
        }
        return menu.open(viewer);
    }

    /** A new panel, not opened yet. {@code subject} is who the profile is about (ignored by the other panels). */
    public Menu create(Kind kind, Player viewer, OfflinePlayer subject) {
        return switch (kind) {
            case PROFILE -> new ProfilePanel(this, subject);
            case MYDAY -> new MyDayPanel(this);
            case MODERATION -> new ModerationPanel(this);
            case ECONOMY -> new EconomyPanel(this);
            case HEALTH -> new HealthPanel(this);
        };
    }

    // ---- commands and dashboard tiles ----

    private void registerCommands() {
        MessageBundle msg = messages;
        NexusCommand panels = nexus.commands().create(this, config, "panels", "panels", List.of(), "nexuspanels.profile", msg);
        if (panels != null) {
            panels.defaultAction(ctx -> {
                if (ctx.isPlayer()) {
                    new IndexPanel(this).open(ctx.player());
                } else {
                    ctx.reply("players-only");
                }
            });
            panels.addSub(SubCommand.of("reload").permission("nexuspanels.reload").executes(ctx -> {
                reload();
                ctx.reply("reloaded");
            }));
            nexus.commands().register(panels);
        }
        simple("profile", "mystats", List.of("profilehub", "stats"), Kind.PROFILE, true);
        simple("myday", "myday", List.of("today"), Kind.MYDAY, false);
        simple("moderation", "modpanel", List.of("staffpanel"), Kind.MODERATION, false);
        simple("economy", "econpanel", List.of("economypanel"), Kind.ECONOMY, false);
        simple("health", "healthpanel", List.of("serverhealth"), Kind.HEALTH, false);
    }

    private void simple(String key, String name, List<String> aliases, Kind kind, boolean takesPlayer) {
        NexusCommand cmd = nexus.commands().create(this, config, key, name, aliases, kind.permission, messages);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                ctx.reply("players-only");
                return;
            }
            open(kind, ctx.player(), null, ctx.player());
        });
        if (takesPlayer) {
            BiFunction<org.bukkit.command.CommandSender, String[], List<String>> names = (s, args) -> args.length == 1
                    ? Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList()
                    : List.of();
            cmd.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    ctx.reply("players-only");
                    return;
                }
                Player viewer = ctx.player();
                String wanted = ctx.arg(0);
                if (wanted.equalsIgnoreCase(viewer.getName())) {
                    open(kind, viewer, null, viewer);
                    return;
                }
                if (!viewer.hasPermission("nexuspanels.profile.others")) {
                    ctx.reply("no-permission");
                    return;
                }
                OfflinePlayer other = Bukkit.getPlayerExact(wanted);
                if (other == null) {
                    other = Bukkit.getOfflinePlayerIfCached(wanted);
                }
                if (other == null) {
                    messages.send(viewer, "unknown-player", Placeholders.of("player", wanted));
                    return;
                }
                open(kind, viewer, null, other);
            }, names);
        }
        nexus.commands().register(cmd);
    }

    /** Staff panels also show up as tiles in the NexusAdmin dashboard. */
    private void registerAdminSections() {
        tile(Kind.MODERATION, "moderation", Material.IRON_BARS, "Moderation", "Reports, history, warn, mute and ban");
        tile(Kind.ECONOMY, "economy-overview", Material.GOLD_BLOCK, "Economy overview", "Money in circulation, top balances, flow");
        tile(Kind.HEALTH, "server-health", Material.REPEATER, "Server health", "TPS, memory, players and plugin errors");
    }

    private void tile(Kind kind, String id, Material icon, String title, String description) {
        nexus.adminSections().register(new AdminSection(id, getName(), title, description, icon, kind.permission, p -> open(kind, p, null, p)));
    }

    // ---- shared access ----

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
}
