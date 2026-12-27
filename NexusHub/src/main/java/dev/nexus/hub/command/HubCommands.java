package dev.nexus.hub.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.NexusHub;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.hub.menu.EntryMenu;
import dev.nexus.hub.menu.HubMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** Registers /menu (the main menu) and /guide (how things work). Names and aliases are set in config.yml. */
public final class HubCommands {

    private static final List<String> SECTIONS = List.of("what", "how", "tips", "needs");

    private HubCommands() {
    }

    public static void registerAll(NexusHub plugin) {
        NexusAPI nexus = plugin.nexus();
        nexus.commands().register(menu(plugin));
        nexus.commands().register(guide(plugin));
    }

    /** The configured name of /menu, for texts that point players to it. */
    public static String menuLabel(NexusHub plugin) {
        return plugin.settingsFile().getString("commands.menu.name", "menu");
    }

    // ---------------------------------------------------------------- /menu

    static NexusCommand menu(NexusHub plugin) {
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "menu", "menu",
                List.of("nexusmenu", "main"), "nexushub.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new HubMenu(plugin).open(ctx.player());
            } else {
                list(plugin, ctx.sender(), null);
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> list(plugin, ctx.sender(), ctx.isPlayer() ? ctx.player() : null)));
        cmd.addSub(SubCommand.of("search").minArgs(1).executes(ctx -> search(plugin, ctx)));
        cmd.addSub(SubCommand.of("item").playerOnly().executes(ctx -> toggleItem(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("npc").permission("nexushub.admin.npc").playerOnly()
                .executes(ctx -> createNpc(plugin, ctx)));
        cmd.addSub(SubCommand.of("reload").permission("nexushub.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000,
                    "count", plugin.catalog().entries().size()));
        }));
        return cmd;
    }

    private static void toggleItem(NexusHub plugin, Player player) {
        var item = plugin.hotbarItem();
        if (!item.enabled()) {
            plugin.messages().send(player, "menu-item.disabled");
            return;
        }
        boolean hidden = item.toggle(player);
        boolean placed = item.update(player);
        plugin.messages().send(player, hidden ? "menu-item.hidden" : placed ? "menu-item.shown" : "menu-item.no-room",
                Placeholders.of("label", menuLabel(plugin)));
    }

    /** /menu search <text>: the matching plugins as a menu for players, as chat lines for the console. */
    private static void search(NexusHub plugin, CommandContext ctx) {
        String query = String.join(" ", ctx.args());
        if (ctx.isPlayer()) {
            dev.nexus.hub.menu.ListMenu.searching(plugin, query).parent(new HubMenu(plugin)).open(ctx.player());
            return;
        }
        MessageBundle msg = plugin.messages();
        List<GuideEntry> hits = plugin.catalog().entries().stream()
                .filter(e -> dev.nexus.hub.catalog.HubCatalog.installed(plugin.getServer().getPluginManager(), e))
                .filter(e -> e.matches(query, plugin.catalog().category(e.category()).map(dev.nexus.hub.catalog.Category::name).orElse(""))).toList();
        Placeholders ph = Placeholders.of("query", query, "count", hits.size());
        msg.send(ctx.sender(), hits.isEmpty() ? "search.none" : "search.header", ph);
        for (GuideEntry e : hits) {
            msg.send(ctx.sender(), "command.list-entry", Placeholders.create().add("name", e.name())
                    .add("command", e.command().isBlank() ? "-" : e.command()).add("summary", e.summary()));
        }
    }

    private static void list(NexusHub plugin, CommandSender sender, Player player) {
        if (player == null) {
            // Console: everything that is installed, no permission filter.
            List<GuideEntry> all = plugin.catalog().entries().stream()
                    .filter(e -> dev.nexus.hub.catalog.HubCatalog.installed(plugin.getServer().getPluginManager(), e)).toList();
            send(plugin, sender, all);
            return;
        }
        send(plugin, sender, plugin.visible(player, null));
    }

    private static void send(NexusHub plugin, CommandSender sender, List<GuideEntry> entries) {
        MessageBundle msg = plugin.messages();
        msg.send(sender, "command.list-header", Placeholders.of("count", entries.size()));
        if (entries.isEmpty()) {
            msg.send(sender, "command.list-empty");
        }
        for (GuideEntry e : entries) {
            msg.send(sender, "command.list-entry", Placeholders.create().add("name", e.name())
                    .add("command", e.command().isBlank() ? "-" : e.command()).add("summary", e.summary()));
        }
    }

    /**
     * Makes an NPC with NexusNPC's own commands, run as the admin so NexusNPC's permissions apply: create it where
     * the admin stands, give it a name, let it look at players and make a click run /menu.
     */
    private static void createNpc(NexusHub plugin, CommandContext ctx) {
        Player admin = ctx.player();
        MessageBundle msg = plugin.messages();
        String npcCommand = plugin.settingsFile().getString("npc.command", "nexusnpc");
        String id = plugin.settingsFile().getString("npc.id", "menu");
        if (!plugin.getServer().getPluginManager().isPluginEnabled("NexusNPC")
                || plugin.getServer().getCommandMap().getCommand(npcCommand) == null) {
            msg.send(admin, "npc.missing");
            return;
        }
        String label = menuLabel(plugin);
        String name = plugin.messages().text("npc.name", "Server guide", admin);
        List<String> steps = List.of(
                npcCommand + " create " + id + " player",
                npcCommand + " name " + id + " " + name,
                npcCommand + " look " + id + " true",
                npcCommand + " addaction " + id + " [player] " + label);
        for (String step : steps) {
            if (!admin.performCommand(step)) {
                msg.send(admin, "npc.failed", Placeholders.of("command", step));
                return;
            }
        }
        msg.send(admin, "npc.created", Placeholders.of("id", id, "label", label));
    }

    // ---------------------------------------------------------------- /guide

    static NexusCommand guide(NexusHub plugin) {
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "guide", "guide",
                List.of("howto", "tutorial"), "nexushub.guide", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> show(plugin, ctx, plugin.catalog().gettingStarted(), false));
        cmd.addSub(SubCommand.of("chat").minArgs(1).executes(ctx -> byId(plugin, ctx, ctx.arg(0), true))
                .completes((sender, args) -> args.length == 1 ? ids(plugin, sender) : List.of()));
        cmd.addSub(SubCommand.of("list").executes(ctx -> list(plugin, ctx.sender(), ctx.isPlayer() ? ctx.player() : null)));
        cmd.fallback(ctx -> byId(plugin, ctx, ctx.arg(0), false),
                (sender, args) -> args.length == 1 ? ids(plugin, sender) : List.of());
        return cmd;
    }

    private static List<String> ids(NexusHub plugin, CommandSender sender) {
        if (sender instanceof Player p) {
            return plugin.visible(p, null).stream().map(GuideEntry::id).toList();
        }
        return plugin.catalog().entries().stream().map(GuideEntry::id).toList();
    }

    private static void byId(NexusHub plugin, CommandContext ctx, String id, boolean chat) {
        var entry = plugin.catalog().entry(id.toLowerCase(Locale.ROOT));
        boolean allowed = entry.isPresent() && (!ctx.isPlayer()
                || dev.nexus.hub.catalog.HubCatalog.visibleTo(plugin.getServer().getPluginManager(), ctx.player(), entry.get()));
        if (!allowed) {
            // Same answer for "does not exist" and "not yours", so the guide does not reveal what is installed.
            plugin.messages().send(ctx.sender(), "guide.not-found",
                    Placeholders.of("id", id, "label", ctx.label()));
            return;
        }
        show(plugin, ctx, entry.get(), chat);
    }

    private static void show(NexusHub plugin, CommandContext ctx, GuideEntry entry, boolean chat) {
        if (ctx.isPlayer() && !chat) {
            new EntryMenu(plugin, entry).open(ctx.player());
            return;
        }
        printGuide(plugin, ctx.sender(), entry);
    }

    static void printGuide(NexusHub plugin, CommandSender sender, GuideEntry entry) {
        MessageBundle msg = plugin.messages();
        Player viewer = sender instanceof Player p ? p : null;
        msg.send(sender, "guide.header", Placeholders.of("name", entry.name(), "summary", entry.summary()));
        for (String section : SECTIONS) {
            List<String> lines = switch (section) {
                case "what" -> entry.what();
                case "how" -> entry.how();
                case "tips" -> entry.tips();
                default -> entry.needs();
            };
            if (lines.isEmpty()) {
                continue;
            }
            msg.send(sender, "guide.section", Placeholders.of("title",
                    msg.text("guide.section-titles." + section, section, viewer)));
            for (String line : lines) {
                msg.send(sender, "guide.line", Placeholders.of("line", line));
            }
        }
        if (entry.hasCommand()) {
            msg.send(sender, "guide.command", Placeholders.of("command", entry.command()));
        }
    }
}
