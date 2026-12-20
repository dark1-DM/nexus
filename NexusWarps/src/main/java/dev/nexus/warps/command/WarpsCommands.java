package dev.nexus.warps.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.Warp;
import dev.nexus.warps.WarpCategory;
import dev.nexus.warps.WarpFilter;
import dev.nexus.warps.WarpResult;
import dev.nexus.warps.WarpService;
import dev.nexus.warps.WarpSort;
import dev.nexus.warps.menu.WarpOptionsMenu;
import dev.nexus.warps.menu.WarpsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Registers /warps (main command, opens the GUI), /warp, /setwarp and /delwarp. Names and aliases are set in
 * config.yml under {@code commands.<id>}.
 */
public final class WarpsCommands {

    private WarpsCommands() {
    }

    public static void registerAll(NexusWarps plugin) {
        NexusAPI nexus = plugin.nexus();
        nexus.commands().register(warps(plugin));
        nexus.commands().register(warp(plugin));
        nexus.commands().register(setWarp(plugin));
        nexus.commands().register(delWarp(plugin));
    }

    static NexusCommand warps(NexusWarps plugin) {
        NexusAPI nexus = plugin.nexus();
        WarpService warps = plugin.warps();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "warps", "warps",
                List.of("nwarps", "pwarps"), "nexuswarps.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openMenu(plugin, ctx.player(), WarpFilter.ALL);
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> openMenu(plugin, ctx.player(), WarpFilter.parse(ctx.arg(0, "all"), WarpFilter.ALL)))
                .completes(filters()));
        cmd.addSub(SubCommand.of("buy").aliases("slot").permission("nexuswarps.command.buy").playerOnly()
                .executes(ctx -> warps.buySlot(ctx.player())));
        cmd.addSub(SubCommand.of("create").aliases("set").permission("nexuswarps.command.create").playerOnly().minArgs(1)
                .executes(ctx -> create(plugin, ctx.player(), ctx.arg(0), false)));
        cmd.addSub(SubCommand.of("server").aliases("setserver").permission("nexuswarps.admin.server").playerOnly().minArgs(1)
                .executes(ctx -> {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "warp-server-create", ctx.arg(0), "");
                    create(plugin, ctx.player(), ctx.arg(0), true);
                }));
        cmd.addSub(SubCommand.of("delete").aliases("del", "remove").permission("nexuswarps.command.delete").minArgs(1)
                .executes(ctx -> {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "warp-delete", ctx.arg(0), "");
                    warps.report(ctx.sender(), warps.delete(ctx.sender(), ctx.arg(0)),
                            warps.get(ctx.arg(0)).map(Warp::name).orElse(ctx.arg(0)), null);
                })
                .completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("rename").permission("nexuswarps.command.edit").minArgs(2)
                .executes(ctx -> warps.report(ctx.sender(), warps.rename(ctx.sender(), ctx.arg(0), ctx.arg(1)), ctx.arg(0), ctx.arg(1)))
                .completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("desc").aliases("description").permission("nexuswarps.command.edit").minArgs(2)
                .executes(ctx -> {
                    String text = ctx.joined(1);
                    String value = text.equalsIgnoreCase(msg.file().getString("clear-word", "clear")) ? "" : text;
                    warps.report(ctx.sender(), warps.setDescription(ctx.sender(), ctx.arg(0), value), ctx.arg(0), value);
                }).completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("icon").permission("nexuswarps.command.edit").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Player p = ctx.player();
                    Optional<Warp> warp = warps.visibleTo(p, ctx.arg(0));
                    if (warp.isEmpty() || !warps.canManage(p, warp.get())) {
                        warps.report(p, warp.isEmpty() ? WarpResult.NOT_FOUND : WarpResult.NOT_ALLOWED, ctx.arg(0), null);
                        return;
                    }
                    IconPickerMenu.create(plugin, plugin.menus().getSection("icon-picker"), warp.get().icon(),
                            Placeholders.of("warp", warp.get().name()), (clicker, material) -> {
                                warps.report(clicker, warps.setIcon(clicker, warp.get().name(), material),
                                        warp.get().name(), IconPickerMenu.pretty(material));
                                clicker.closeInventory();
                            }).open(p);
                }).completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("public").permission("nexuswarps.command.edit").minArgs(1)
                .executes(ctx -> warps.report(ctx.sender(), warps.setPublic(ctx.sender(), ctx.arg(0), true), ctx.arg(0), null))
                .completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("private").permission("nexuswarps.command.edit").minArgs(1)
                .executes(ctx -> warps.report(ctx.sender(), warps.setPublic(ctx.sender(), ctx.arg(0), false), ctx.arg(0), null))
                .completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("move").aliases("relocate").permission("nexuswarps.command.edit").playerOnly().minArgs(1)
                .executes(ctx -> warps.report(ctx.sender(), warps.relocate(ctx.sender(), ctx.arg(0), ctx.player().getLocation()),
                        ctx.arg(0), null))
                .completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("setperm").aliases("permission").permission("nexuswarps.admin.server").minArgs(2)
                .executes(ctx -> {
                    plugin.nexus().audit().record(ctx.sender(), plugin, "warp-setperm", ctx.arg(0), ctx.arg(1));
                    warps.report(ctx.sender(), warps.setPermission(ctx.sender(), ctx.arg(0), ctx.arg(1)),
                            ctx.arg(0), ctx.arg(1));
                })
                .completes((sender, args) -> {
                    if (args.length == 1) {
                        return warps.all().stream().filter(Warp::isServerWarp).map(Warp::name).toList();
                    }
                    return args.length == 2 ? List.of("none", "nexuswarps.warp." + args[0].toLowerCase()) : List.of();
                }));
        cmd.addSub(SubCommand.of("category").aliases("cat").permission("nexuswarps.command.edit").minArgs(2)
                .executes(ctx -> warps.report(ctx.sender(), warps.setCategory(ctx.sender(), ctx.arg(0), ctx.arg(1)),
                        ctx.arg(0), ctx.arg(1)))
                .completes((sender, args) -> args.length == 1 ? manageable(plugin).apply(sender, args)
                        : args.length == 2 ? warps.assignable(sender).stream().map(WarpCategory::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("price").aliases("setcost", "cost").permission("nexuswarps.command.edit").minArgs(2)
                .executes(ctx -> {
                    double cost;
                    try {
                        cost = ctx.arg(1).equalsIgnoreCase("free") ? 0 : Double.parseDouble(ctx.arg(1));
                    } catch (NumberFormatException e) {
                        cost = -1;
                    }
                    plugin.nexus().audit().record(ctx.sender(), plugin, "warp-price", ctx.arg(0), ctx.arg(1));
                    warps.report(ctx.sender(), warps.setCost(ctx.sender(), ctx.arg(0), cost), ctx.arg(0), ctx.arg(1));
                })
                .completes((sender, args) -> args.length == 1 ? manageable(plugin).apply(sender, args)
                        : args.length == 2 ? List.of("free", "10", "100") : List.of()));
        cmd.addSub(SubCommand.of("categories").playerOnly()
                .executes(ctx -> new dev.nexus.warps.menu.CategoriesMenu(plugin, ctx.player(), null).open(ctx.player())));
        cmd.addSub(SubCommand.of("edit").aliases("manage").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            Optional<Warp> warp = warps.visibleTo(p, ctx.arg(0));
            if (warp.isEmpty() || !warps.canManage(p, warp.get())) {
                warps.report(p, warp.isEmpty() ? WarpResult.NOT_FOUND : WarpResult.NOT_ALLOWED, ctx.arg(0), null);
                return;
            }
            new WarpOptionsMenu(plugin, warp.get().name()).open(p);
        }).completes(manageable(plugin)));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            Optional<Warp> warp = warps.visibleTo(ctx.sender(), ctx.arg(0));
            if (warp.isEmpty()) {
                warps.report(ctx.sender(), WarpResult.NOT_FOUND, ctx.arg(0), null);
                return;
            }
            msg.send(ctx.sender(), "command.info", warps.placeholders(warp.get()));
        }).completes(usable(plugin)));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            WarpFilter filter = WarpFilter.parse(ctx.arg(0, "all"), WarpFilter.ALL);
            List<Warp> list = warps.visible(ctx.sender(), filter, WarpSort.NAME);
            msg.send(ctx.sender(), "command.list-header", Placeholders.create().add("count", list.size())
                    .parsed("filter", msg.file().getString("filter." + filter.id(), filter.id())));
            if (list.isEmpty()) {
                msg.send(ctx.sender(), "command.list-empty");
            }
            for (Warp w : list) {
                msg.send(ctx.sender(), w.isServerWarp() ? "command.list-entry-server" : "command.list-entry-player",
                        warps.placeholders(w));
            }
        }).completes(filters()));
        cmd.addSub(SubCommand.of("tp").aliases("go", "teleport").playerOnly().minArgs(1)
                .executes(ctx -> teleport(plugin, ctx.player(), ctx.arg(0)))
                .completes(usable(plugin)));
        cmd.addSub(SubCommand.of("rate").permission("nexuswarps.command.rate").playerOnly().minArgs(1).executes(ctx -> {
            var warp = plugin.warps().get(ctx.arg(0)).filter(w -> plugin.warps().canUse(ctx.player(), w));
            if (warp.isEmpty()) {
                plugin.messages().send(ctx.sender(), "error.not-found", dev.nexus.core.message.Placeholders.of("warp", ctx.arg(0)));
                return;
            }
            if (ctx.size() < 2) {
                new dev.nexus.warps.menu.RateMenu(plugin, warp.get().name()).open(ctx.player());
                return;
            }
            var stars = ctx.intArg(1, 1, 5);
            if (stars.isPresent()) {
                dev.nexus.warps.menu.RateMenu.rate(plugin, ctx.player(), warp.get(), stars.getAsInt());
            }
        }).completes((sender, args) -> args.length == 1 ? usable(plugin).apply(sender, args)
                : args.length == 2 ? List.of("1", "2", "3", "4", "5") : List.of()));
        cmd.addSub(SubCommand.of("import").permission("nexuswarps.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("essentials")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            plugin.importer().start(ctx.sender(), ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite"));
        }).completes((sender, args) -> args.length == 1 ? List.of("essentials") : args.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexuswarps.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    static NexusCommand warp(NexusWarps plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "warp", "warp",
                List.of("w"), "nexuswarps.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!requirePlayer(plugin, ctx)) {
                return;
            }
            openMenu(plugin, ctx.player(), WarpFilter.parse(plugin.warps().settings().warpWithoutName(), WarpFilter.ALL));
        });
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                teleport(plugin, ctx.player(), ctx.arg(0));
            }
        }, usable(plugin));
        return cmd;
    }

    static NexusCommand setWarp(NexusWarps plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "setwarp", "setwarp",
                List.of("createwarp"), "nexuswarps.command.create", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "command.setwarp-usage", Placeholders.of("label", ctx.label())));
        cmd.fallback(ctx -> {
            if (!requirePlayer(plugin, ctx)) {
                return;
            }
            Player p = ctx.player();
            String mode = plugin.warps().settings().setwarpType();
            boolean admin = plugin.nexus().permissions().has(p, "nexuswarps.admin.server");
            boolean server = mode.equals("server") ? admin : mode.equals("auto") && admin;
            if (mode.equals("server") && !admin) {
                plugin.nexus().coreMessages().send(p, "general.no-permission");
                return;
            }
            create(plugin, p, ctx.arg(0), server);
        }, (sender, args) -> List.of());
        return cmd;
    }

    static NexusCommand delWarp(NexusWarps plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "delwarp", "delwarp",
                List.of("deletewarp", "remwarp"), "nexuswarps.command.delete", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "command.delwarp-usage", Placeholders.of("label", ctx.label())));
        cmd.fallback(ctx -> {
            WarpService warps = plugin.warps();
            String name = warps.get(ctx.arg(0)).map(Warp::name).orElse(ctx.arg(0));
            warps.report(ctx.sender(), warps.delete(ctx.sender(), ctx.arg(0)), name, null);
        }, manageable(plugin));
        return cmd;
    }

    // ---------------------------------------------------------------- helpers

    public static void openMenu(NexusWarps plugin, Player player, WarpFilter filter) {
        new WarpsMenu(plugin, player, filter).open(player);
    }

    static void create(NexusWarps plugin, Player player, String name, boolean server) {
        WarpResult result = plugin.warps().create(player, name, player.getLocation(), server);
        plugin.warps().report(player, result, name, null);
        if (result.success()) {
            dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m instanceof WarpsMenu);
        }
    }

    static void teleport(NexusWarps plugin, Player player, String name) {
        Optional<Warp> warp = plugin.warps().get(name);
        if (warp.isEmpty() || !plugin.warps().canUse(player, warp.get())) {
            plugin.warps().report(player, WarpResult.NOT_FOUND, name, null);
            return;
        }
        plugin.warps().teleport(player, warp.get());
    }

    private static boolean requirePlayer(NexusWarps plugin, CommandContext ctx) {
        if (ctx.isPlayer()) {
            return true;
        }
        plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
        return false;
    }

    private static BiFunction<CommandSender, String[], List<String>> filters() {
        return (sender, args) -> {
            List<String> out = new ArrayList<>();
            if (args.length == 1) {
                for (WarpFilter f : WarpFilter.values()) {
                    out.add(f.id());
                }
            }
            return out;
        };
    }

    private static BiFunction<CommandSender, String[], List<String>> usable(NexusWarps plugin) {
        return (sender, args) -> args.length == 1
                ? plugin.warps().all().stream().filter(w -> plugin.warps().canUse(sender, w)).map(Warp::name).toList()
                : List.of();
    }

    private static BiFunction<CommandSender, String[], List<String>> manageable(NexusWarps plugin) {
        return (sender, args) -> args.length == 1
                ? plugin.warps().all().stream().filter(w -> plugin.warps().canManage(sender, w)).map(Warp::name).toList()
                : List.of();
    }
}
