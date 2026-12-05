package dev.nexus.kits.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.TimeFormatter;
import dev.nexus.kits.Kit;
import dev.nexus.kits.KitCatalog;
import dev.nexus.kits.KitResult;
import dev.nexus.kits.KitService;
import dev.nexus.kits.NexusKits;
import dev.nexus.kits.menu.KitPreviewMenu;
import dev.nexus.kits.menu.KitsMenu;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/** Registers /kit (menu, claim by name, preview, admin sub-commands). Name and aliases come from config.yml. */
public final class KitCommands {

    private KitCommands() {
    }

    public static void registerAll(NexusKits plugin) {
        plugin.nexus().commands().register(kit(plugin));
    }

    static NexusCommand kit(NexusKits plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "kit", "kit",
                List.of("kits", "nkit"), "nexuskits.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new KitsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> new KitsMenu(plugin, ctx.player()).open(ctx.player())));
        cmd.addSub(SubCommand.of("claim").aliases("get").playerOnly().minArgs(1)
                .executes(ctx -> claim(plugin, ctx.player(), ctx.arg(0)))
                .completes(kitNames(plugin, true)));
        cmd.addSub(SubCommand.of("preview").aliases("view").playerOnly().minArgs(1).executes(ctx -> {
            Kit kit = plugin.catalog().get(ctx.arg(0));
            if (kit == null || !visible(plugin, ctx.player(), kit)) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", ctx.arg(0)));
                return;
            }
            new KitPreviewMenu(plugin, ctx.player(), kit).open(ctx.player());
        }).completes(kitNames(plugin, true)));
        cmd.addSub(SubCommand.of("list").executes(ctx -> list(plugin, ctx.sender())));
        cmd.addSub(SubCommand.of("give").permission("nexuskits.admin.give").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            Kit kit = plugin.catalog().get(ctx.arg(1));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (kit == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", ctx.arg(1)));
                return;
            }
            plugin.kits().give(target, kit);
            plugin.nexus().audit().record(ctx.sender(), plugin, "kit-give", target.getName(), kit.id());
            plugin.messages().send(ctx.sender(), "admin.given", plugin.kits().placeholders(kit).add("player", target.getName()));
            plugin.messages().send(target, "kit.received", plugin.kits().placeholders(kit));
        }).completes((sender, args) -> args.length == 1 ? online(plugin)
                : args.length == 2 ? plugin.catalog().all().stream().map(Kit::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("create").aliases("save").permission("nexuskits.admin.edit").playerOnly().minArgs(1)
                .executes(ctx -> saveFromInventory(plugin, ctx.player(), ctx.arg(0), true))
                .completes(kitNames(plugin, false)));
        cmd.addSub(SubCommand.of("setitems").permission("nexuskits.admin.edit").playerOnly().minArgs(1)
                .executes(ctx -> saveFromInventory(plugin, ctx.player(), ctx.arg(0), false))
                .completes(kitNames(plugin, false)));
        cmd.addSub(SubCommand.of("editor").permission("nexuskits.admin.edit").playerOnly()
                .executes(ctx -> new dev.nexus.kits.editor.KitEditorMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("edit").permission("nexuskits.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            Kit kit = plugin.catalog().get(ctx.arg(0));
            if (kit == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", ctx.arg(0)));
                return;
            }
            new dev.nexus.kits.editor.KitEditMenu(plugin, kit.id()).parent(new dev.nexus.kits.editor.KitEditorMenu(plugin))
                    .open(ctx.player());
        }).completes(kitNames(plugin, false)));
        cmd.addSub(SubCommand.of("setcooldown").permission("nexuskits.admin.edit").minArgs(2).executes(ctx -> {
            Kit kit = plugin.catalog().get(ctx.arg(0));
            if (kit == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", ctx.arg(0)));
                return;
            }
            long seconds = ctx.arg(1).equals("0") ? 0 : TimeFormatter.parseSeconds(ctx.arg(1));
            if (seconds < 0) {
                plugin.messages().send(ctx.sender(), "admin.bad-time", Placeholders.of("value", ctx.arg(1)));
                return;
            }
            plugin.catalog().setCooldown(kit.id(), seconds);
            plugin.nexus().audit().record(ctx.sender(), plugin, "kit-setcooldown", kit.id(), ctx.arg(1));
            plugin.messages().send(ctx.sender(), "admin.cooldown-set", plugin.kits().placeholders(plugin.catalog().get(kit.id())));
        }).completes((sender, args) -> args.length == 1 ? plugin.catalog().all().stream().map(Kit::id).toList()
                : args.length == 2 ? List.of("0", "30m", "1h", "1d", "7d") : List.of()));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexuskits.admin.edit").minArgs(1).executes(ctx -> {
            String id = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (!plugin.catalog().delete(id)) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", id));
                return;
            }
            dev.nexus.menus.NexusMenus.closeMenusOf(plugin);
            plugin.nexus().audit().record(ctx.sender(), plugin, "kit-delete", id, "");
            plugin.messages().send(ctx.sender(), "admin.deleted", Placeholders.of("kit", id));
        }).completes(kitNames(plugin, false)));
        cmd.addSub(SubCommand.of("reset").permission("nexuskits.admin.reset").minArgs(1).executes(ctx -> {
            String kitId = ctx.size() >= 2 ? ctx.arg(1).toLowerCase(Locale.ROOT) : null;
            if (kitId != null && plugin.catalog().get(kitId) == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-kit", Placeholders.of("kit", kitId));
                return;
            }
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> plugin.kits().reset(uuid, kitId)
                    .thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                        plugin.nexus().audit().record(ctx.sender(), plugin, "kit-reset", name, kitId == null ? "all" : kitId);
                            plugin.messages().send(ctx.sender(), "admin.reset", Placeholders.of("player", name,
                                    "kit", kitId == null ? plugin.messages().file().getString("format.all-kits", "all kits") : kitId));
                    })));
        }).completes((sender, args) -> args.length == 1 ? online(plugin)
                : args.length == 2 ? plugin.catalog().all().stream().map(Kit::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("import").permission("nexuskits.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("essentials")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            new dev.nexus.kits.importer.EssentialsKitsImporter(plugin)
                    .start(ctx.sender(), ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite"));
        }).completes((sender, args) -> args.length == 1 ? List.of("essentials") : args.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexuskits.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().all().size()));
        }));
        // "/kit <name>" claims the kit.
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            claim(plugin, ctx.player(), ctx.arg(0));
        }, kitNames(plugin, true));
        return cmd;
    }

    static void claim(NexusKits plugin, Player player, String id) {
        Kit kit = plugin.catalog().get(id);
        if (kit == null || !visible(plugin, player, kit)) {
            plugin.messages().send(player, "error.unknown-kit", Placeholders.of("kit", id));
            plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.error", "error"));
            return;
        }
        claim(plugin, player, kit);
    }

    /** Claims and reports. */
    public static KitResult claim(NexusKits plugin, Player player, Kit kit) {
        KitService kits = plugin.kits();
        KitResult r = kits.claim(player, kit);
        Placeholders ph = kits.placeholders(kit)
                .add("remaining", plugin.nexus().time().formatMillis(kits.remaining(player, kit)));
        plugin.messages().send(player, r.messageKey(), ph);
        if (r == KitResult.CLAIMED && kit.cost() > 0 && !plugin.nexus().permissions().has(player, KitService.BYPASS_COST)) {
            plugin.messages().send(player, "kit.paid", ph);
        }
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString(
                r == KitResult.CLAIMED ? "sounds.claim" : "sounds.error", r == KitResult.CLAIMED ? "success" : "error"));
        return r;
    }

    /** Locked kits are hidden from names/completion when {@code menu.show-locked-kits} is false. */
    static boolean visible(NexusKits plugin, Player player, Kit kit) {
        return plugin.settingsFile().getBoolean("menu.show-locked-kits", true) || plugin.kits().hasPermission(player, kit);
    }

    static void list(NexusKits plugin, CommandSender sender) {
        plugin.messages().send(sender, "command.list-header", Placeholders.of("count", plugin.catalog().all().size()));
        for (Kit kit : plugin.catalog().all()) {
            Placeholders ph = plugin.kits().placeholders(kit);
            String key = "command.list-entry";
            if (sender instanceof Player p) {
                KitService.Status st = plugin.kits().status(p, kit);
                if (st == KitService.Status.LOCKED && !visible(plugin, p, kit)) {
                    continue;
                }
                ph.add("status", plugin.messages().file().getString("status." + st.name().toLowerCase(Locale.ROOT), st.name()));
            } else {
                ph.add("status", kit.permission());
            }
            plugin.messages().send(sender, key, ph);
        }
    }

    static void saveFromInventory(NexusKits plugin, Player p, String rawId, boolean create) {
        String id = rawId.toLowerCase(Locale.ROOT);
        if (!KitCatalog.ID.matcher(id).matches()) {
            plugin.messages().send(p, "admin.bad-id", Placeholders.of("kit", rawId));
            return;
        }
        if (!create && plugin.catalog().get(id) == null) {
            plugin.messages().send(p, "error.unknown-kit", Placeholders.of("kit", id));
            return;
        }
        if (create && plugin.catalog().get(id) != null) {
            plugin.messages().send(p, "admin.exists", Placeholders.of("kit", id));
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && !s.getType().isAir()) {
                items.add(s.clone());
            }
        }
        if (items.isEmpty()) {
            plugin.messages().send(p, "admin.empty-inventory");
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        plugin.catalog().saveItems(id, items, hand.getType().isAir() ? Material.CHEST : hand.getType());
        dev.nexus.menus.NexusMenus.closeMenusOf(plugin);
        plugin.messages().send(p, create ? "admin.created" : "admin.items-set",
                Placeholders.of("kit", id, "count", items.size()));
    }

    static void withPlayer(NexusKits plugin, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(found -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (found.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            } else {
                action.accept(found.get().uuid(), found.get().name());
            }
        }));
    }

    private static List<String> online(NexusKits plugin) {
        List<String> out = new ArrayList<>();
        plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }

    private static BiFunction<CommandSender, String[], List<String>> kitNames(NexusKits plugin, boolean onlyVisible) {
        return (sender, args) -> {
            if (args.length != 1) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (Kit k : plugin.catalog().all()) {
                if (!onlyVisible || !(sender instanceof Player p) || visible(plugin, p, k)) {
                    out.add(k.id());
                }
            }
            return out;
        };
    }
}
